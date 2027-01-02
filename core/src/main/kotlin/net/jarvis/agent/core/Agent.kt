package net.jarvis.agent.core

enum class MetaKind { SILENCE_JOURNAL, UNDO_LAST }

/** Одна фраза владельца в терминах ядра. */
sealed class Utterance {
    data class Command(val intent: Intent) : Utterance()
    data class Answer(val utteranceId: String, val phrase: String, val answer: ConfirmationAnswer) : Utterance()
    data class Silence(val utteranceId: String) : Utterance()
    data class NotUnderstood(val utteranceId: String, val phrase: String, val confidence: Double) : Utterance()
    /**
     * Уточнение. missing — чего не хватает, intent — шаблон начатой команды:
     * ядро дополняет его следующей короткой фразой, а не разбирает её заново.
     * Пустой intent — уточнение без шаблона: следующая фраза идёт как новая команда.
     */
    data class Clarify(
        val utteranceId: String,
        val phrase: String,
        val question: String,
        val missing: List<String> = emptyList(),
        val confidence: Double = 1.0,
        val intent: Intent? = null,
    ) : Utterance()
    /** Уверенность распознавания фразы тоже важна: гейт переспрашивает при низкой. */
    data class Meta(
        val utteranceId: String,
        val phrase: String,
        val kind: MetaKind,
        val confidence: Double = 1.0,
    ) : Utterance()

    /** Правка ожидающего действия: «Исправь: не Елена, а Ольга». */
    data class Correction(
        val utteranceId: String,
        val phrase: String,
        val from: String,
        val to: String,
        val confidence: Double = 1.0,
    ) : Utterance()
}

sealed class AgentReply {
    data class Done(
        val message: String,
        val level: Int,
        val undoAvailable: Boolean = false,
        val data: Map<String, String> = emptyMap(),
    ) : AgentReply()

    data class AskConfirmation(
        val prompt: String,
        val level: Int,
        val deadlineMillis: Long,
        val mode: ConfirmMode,
    ) : AgentReply()

    data class AskAgain(val message: String, val reason: AskReason) : AgentReply()
    data class Refused(val message: String, val reason: RefuseReason) : AgentReply()
    data class Cancelled(val message: String) : AgentReply()
    data class Failed(val message: String, val failure: String? = null) : AgentReply()
    data class Repeated(val message: String) : AgentReply()
    data class Nothing(val message: String) : AgentReply()
}

/** Снятое ожидание подтверждения и/или уточнения (кнопка микрофона, стоп голоса). */
data class DroppedWaiting(
    val confirmation: PendingConfirmation? = null,
    val clarification: PendingClarification? = null,
) {
    val isEmpty: Boolean get() = confirmation == null && clarification == null
}

/**
 * Путь фразы: гейт → подтверждение → исполнитель → проверка → журнал → ответ.
 * Ядро не знает ни про Android, ни про распознавание речи.
 */
class Agent(
    private val registry: ToolRegistry,
    private val journal: Journal,
    private val clock: Clock = SystemClock,
    private val gate: Gate = Gate(registry),
    private val ledger: UtteranceLedger = InMemoryUtteranceLedger(),
    private val undo: UndoStack = UndoStack(),
    private val nameNormalizer: NameNormalizer = LowercaseNameNormalizer,
    private val clarifications: ClarificationResolver? = null,
) {

    private var pending: PendingConfirmation? = null
    private var waiting: PendingClarification? = null
    private var silenceNext = false

    fun pendingConfirmation(): PendingConfirmation? = pending

    fun pendingClarification(): PendingClarification? = waiting

    /**
     * Синтез договорил вопрос подтверждения: окно отсчитывается с этого
     * момента, а не с показа на экране. Возвращает новый дедлайн или null,
     * если подтверждения уже нет (ответили, отменили или оно истекло).
     */
    fun confirmationPromptFinished(utteranceId: String): Long? {
        val current = pending ?: return null
        if (current.intent.utteranceId != utteranceId) return null
        val updated = PendingConfirmation(
            intent = current.intent,
            request = current.request,
            startedAtMillis = clock.nowMillis(),
            remaining = current.remaining,
            record = current.record,
            undo = current.undo,
        )
        pending = updated
        return updated.deadlineMillis
    }

    /**
     * Снять ожидание подтверждения и уточнения, ничего не выполняя.
     * Нужно кнопке микрофона и остановке голоса: окно не должно «висеть»
     * и сработать позже от чужой фразы или таймера.
     */
    fun dropWaiting(): DroppedWaiting {
        val dropped = DroppedWaiting(pending, waiting)
        pending = null
        waiting = null
        return dropped
    }

    /** Записать снятое ожидание в журнал (после dropWaiting). */
    suspend fun journalDropped(dropped: DroppedWaiting, reason: String) {
        dropped.confirmation?.let { p ->
            writeJournal(p.intent, p.request.level, "отменено: " + reason, "Ожидание снято.", p.record)
        }
        dropped.clarification?.let { c ->
            writeRawJournal(c.utteranceId, c.intent.phrase, "-", 1.0, 0, "уточнение: " + reason, "Ожидание снято.", true)
        }
    }

    /**
     * Ответ модели (LLM) тоже подчиняется флагу «не записывай это»: флаг
     * тратится на эту фразу, как и в обычном пути команды.
     */
    suspend fun recordModelReply(utteranceId: String, phrase: String, parse: String, message: String) {
        val record = consumeSilence()
        if (!record) return
        writeRawJournal(utteranceId, phrase, parse, 1.0, 0, "ответ модели", message, true)
    }

    /**
     * Окно уточнения закрылось по таймеру того, кто его держит (контроллер).
     * Возвращает null, если уточнения уже нет или оно относится к другой фразе:
     * ответ владельца пришёл раньше.
     */
    suspend fun expireClarification(utteranceId: String): AgentReply? {
        val state = waiting ?: return null
        if (state.utteranceId != utteranceId) return null
        waiting = null
        val message = "Уточнение не получил. Ничего не делаю."
        writeRawJournal(state.utteranceId, state.intent.phrase, "-", 1.0, 0, "уточнение: таймаут", message, true)
        return AgentReply.Cancelled(message)
    }

    /**
     * Окно подтверждения закрылось по таймеру того, кто его держит
     * (контроллер голоса). Возвращает null, если подтверждения уже нет
     * или оно относится к другой фразе: ответ владельца пришёл раньше.
     */
    suspend fun expire(utteranceId: String, device: DeviceState = DeviceState()): AgentReply? {
        val current = pending ?: return null
        if (current.intent.utteranceId != utteranceId) return null
        pending = null
        return resolveTimeout(current, device)
    }

    suspend fun handle(utterance: Utterance, device: DeviceState = DeviceState()): AgentReply {
        val now = clock.nowMillis()
        val current = pending
        if (current != null && current.isExpired(now)) {
            // Тишина до конца окна — это и есть сработавший таймер (Silence
            // приходит только от него). Любая другая фраза после просрочки
            // снимает подтверждение без выполнения: висящее действие не должно
            // сработать позже от чужой команды или ответа.
            if (utterance is Utterance.Silence) {
                pending = null
                return resolveTimeout(current, device)
            }
            pending = null
            writeJournal(
                current.intent,
                current.request.level,
                "отменено: время вышло",
                "Подтверждение снято без выполнения.",
                current.record,
            )
            if (utterance is Utterance.Answer) {
                return AgentReply.Cancelled("Подтверждение не получено, ничего не сделал.")
            }
        }
        val record = consumeSilence()
        val state = waiting
        if (state != null && state.isExpired(now)) {
            waiting = null
            val message = "Уточнение не получил. Ничего не делаю."
            writeRawJournal(state.utteranceId, state.intent.phrase, "-", 1.0, 0, "уточнение: таймаут", message, record)
            if (utterance is Utterance.Silence || utterance is Utterance.Answer || utterance is Utterance.NotUnderstood) {
                return AgentReply.Cancelled(message)
            }
        }
        return when (utterance) {
            is Utterance.Silence -> handleSilence()
            is Utterance.Answer -> {
                waiting = null
                handleAnswer(utterance, device, record)
            }
            is Utterance.NotUnderstood -> {
                val waitingNow = waiting
                if (waitingNow != null && pending == null) {
                    resolveClarification(waitingNow, utterance.phrase, utterance.confidence, device, record) {
                        handleNotUnderstood(utterance, record)
                    }
                } else {
                    handleNotUnderstood(utterance, record)
                }
            }
            is Utterance.Clarify -> handleClarify(utterance, record)
            is Utterance.Meta -> {
                waiting = null
                handleMeta(utterance, device, record)
            }
            is Utterance.Command -> {
                val waitingNow = waiting
                if (waitingNow != null && pending == null) {
                    resolveClarification(waitingNow, utterance.intent.phrase, utterance.intent.confidence, device, record) {
                        handleCommand(utterance.intent, device, record)
                    }
                } else {
                    handleCommand(utterance.intent, device, record)
                }
            }
            is Utterance.Correction -> {
                waiting = null
                handleCorrection(utterance, device, record)
            }
        }
    }

    /**
     * Короткая фраза пришла, пока ждём уточнение: дополняем шаблон и идём
     * обычным путём команды — реестр, гейт, подтверждение, исполнение.
     */
    private suspend fun resolveClarification(
        state: PendingClarification,
        phrase: String,
        confidence: Double,
        device: DeviceState,
        record: Boolean,
        fallback: suspend () -> AgentReply,
    ): AgentReply {
        val resolver = clarifications
        if (resolver == null) {
            waiting = null
            return fallback()
        }
        return when (val outcome = resolver.resolve(state, phrase, clock.nowMillis())) {
            is ClarificationOutcome.NewCommand -> {
                waiting = null
                fallback()
            }
            is ClarificationOutcome.Rejected -> {
                writeRawJournal(
                    state.utteranceId,
                    phrase,
                    "-",
                    confidence,
                    -1,
                    "уточнение: фраза не подошла",
                    outcome.question,
                    record,
                )
                AgentReply.AskAgain(outcome.question, AskReason.AMBIGUOUS)
            }
            is ClarificationOutcome.Filled -> {
                val filled = state.intent.copy(
                    args = outcome.args,
                    confidence = minOf(state.intent.confidence, confidence),
                    phrase = state.intent.phrase + " (уточнение: " + phrase + ")",
                )
                if (outcome.remaining.isNotEmpty()) {
                    waiting = PendingClarification(
                        intent = filled,
                        missing = outcome.remaining,
                        utteranceId = state.utteranceId,
                        question = outcome.question,
                        startedAtMillis = clock.nowMillis(),
                    )
                    writeRawJournal(
                        state.utteranceId,
                        phrase,
                        filled.render(),
                        filled.confidence,
                        -1,
                        "уточнение: ещё не хватает",
                        outcome.question,
                        record,
                    )
                    AgentReply.AskAgain(outcome.question, AskReason.AMBIGUOUS)
                } else {
                    waiting = null
                    writeRawJournal(
                        state.utteranceId,
                        phrase,
                        filled.render(),
                        filled.confidence,
                        -1,
                        "уточнение: дополнено",
                        filled.phrase,
                        record,
                    )
                    runSteps(listOf(filled) + filled.then, device, record)
                }
            }
        }
    }

    /** Возвращает, записывать ли эту фразу в журнал. */
    private fun consumeSilence(): Boolean {
        val record = !silenceNext
        silenceNext = false
        return record
    }

    private suspend fun resolveTimeout(p: PendingConfirmation, device: DeviceState): AgentReply {
        return if (p.request.mode == ConfirmMode.COUNTDOWN && p.undo == null) {
            writeJournal(p.intent, p.request.level, "подтверждение: отсчёт прошёл", p.request.prompt, p.record)
            runSteps(listOf(p.intent) + p.remaining, device, p.record, confirmed = p.intent)
        } else {
            writeJournal(p.intent, p.request.level, "отменено: тишина", "Подтверждение не получено.", p.record)
            AgentReply.Cancelled("Подтверждение не получено, ничего не сделал.")
        }
    }

    private fun handleSilence(): AgentReply {
        val p = pending ?: return AgentReply.Nothing("Жду фразу.")
        return AgentReply.AskConfirmation(p.request.prompt, p.request.level, p.deadlineMillis, p.request.mode)
    }

    private suspend fun handleAnswer(u: Utterance.Answer, device: DeviceState, record: Boolean): AgentReply {
        val p = pending
        if (p == null) {
            val message = if (u.answer == ConfirmationAnswer.YES) "Не жду подтверждения." else "Нечего отменять."
            writeRawJournal(u.utteranceId, u.phrase, "-", 1.0, 0, "ответ без подтверждения", message, record)
            return AgentReply.Nothing(message)
        }
        pending = null
        return when (u.answer) {
            ConfirmationAnswer.YES -> {
                writeJournal(p.intent, p.request.level, "подтверждено: да", p.request.prompt, p.record)
                runSteps(listOf(p.intent) + p.remaining, device, p.record, confirmed = p.intent, undoEntry = p.undo)
            }
            ConfirmationAnswer.NO -> {
                writeJournal(p.intent, p.request.level, "отменено: «нет»", "Отменено владельцем.", p.record)
                AgentReply.Cancelled("Отменил. Ничего не делаю.")
            }
        }
    }

    private suspend fun handleNotUnderstood(u: Utterance.NotUnderstood, record: Boolean): AgentReply {
        val p = pending
        if (p != null) {
            // Непонятная фраза отменяет ожидающее действие, а не оставляет
            // «висящее» подтверждение для следующей команды.
            pending = null
            writeJournal(p.intent, p.request.level, "отменено: непонятная фраза", "Подтверждение снято: фраза не распознана.", p.record)
        }
        val message = "Не понял. Повтори, пожалуйста."
        writeRawJournal(u.utteranceId, u.phrase, "-", u.confidence, -1, "не распознано", message, record)
        return AgentReply.AskAgain(message, AskReason.NOT_UNDERSTOOD)
    }

    private suspend fun handleClarify(u: Utterance.Clarify, record: Boolean): AgentReply {
        writeRawJournal(u.utteranceId, u.phrase, "-", u.confidence, -1, "переспрос: уточнение", u.question, record)
        val template = u.intent
        // Пока ждём подтверждение, уточнение не начинается: состояния независимы.
        waiting = if (template != null && u.missing.isNotEmpty() && pending == null && clarifications != null) {
            PendingClarification(
                intent = template,
                missing = u.missing,
                utteranceId = u.utteranceId,
                question = u.question,
                startedAtMillis = clock.nowMillis(),
            )
        } else {
            null
        }
        return AgentReply.AskAgain(u.question, AskReason.AMBIGUOUS)
    }

    private suspend fun handleCommand(intent: Intent, device: DeviceState, record: Boolean): AgentReply {
        val p = pending
        if (p != null) {
            pending = null
            writeJournal(p.intent, p.request.level, "отменено: пришла новая команда", "Подтверждение снято.", p.record)
        }
        return runSteps(listOf(intent) + intent.then, device, record)
    }

    private suspend fun handleMeta(u: Utterance.Meta, device: DeviceState, record: Boolean): AgentReply {
        return when (u.kind) {
            MetaKind.SILENCE_JOURNAL -> {
                silenceNext = true
                val message = "Хорошо. Следующую фразу не запишу в журнал."
                writeRawJournal(u.utteranceId, u.phrase, "meta: не записывать", 1.0, 1, "не записывать следующую фразу", message, record)
                AgentReply.Done(message, 1)
            }
            MetaKind.UNDO_LAST -> undoLast(u, device, record)
        }
    }

    /**
     * Правка ожидающего действия. Выполняется ровно то, что прочитано после
     * правки, и подтверждение запрашивается заново (ADR-011).
     */
    private suspend fun handleCorrection(
        u: Utterance.Correction,
        device: DeviceState,
        record: Boolean,
    ): AgentReply {
        val p = pending
        if (p == null) {
            val message = "Нечего исправлять: сначала скажи команду."
            writeRawJournal(u.utteranceId, u.phrase, "meta: исправить", u.confidence, 0, "исправление: нет ожидания", message, record)
            return AgentReply.Nothing(message)
        }
        val corrected = correct(p.intent, u.from, u.to)
        if (corrected == null) {
            val message = "В этой команде нет «" + u.from + "». Скажи её заново."
            writeRawJournal(u.utteranceId, u.phrase, "meta: исправить", u.confidence, 0, "исправление: не найдено", message, record)
            return AgentReply.AskAgain(message, AskReason.AMBIGUOUS)
        }
        pending = null
        // Блок 21 (H1): в logcat уходит только инструмент, без текста правки.
        JarvisLog.i("agent", "правка: " + p.intent.toolId)
        writeJournal(p.intent, p.request.level, "исправлено владельцем", "Было: " + p.request.prompt, p.record)
        return runSteps(listOf(corrected) + p.remaining, device, record, undoEntry = p.undo)
    }

    /** Заменяет текстовые аргументы, совпавшие с «откуда», и пересчитывает ключ имени. */
    private fun correct(intent: Intent, from: String, to: String): Intent? {
        if (from.isBlank() || to.isBlank()) return null
        val updated = LinkedHashMap<String, ArgValue>()
        var changed = false
        for ((key, value) in intent.args.values) {
            if (value is ArgValue.Text && matches(value.value, from)) {
                updated[key] = ArgValue.Text(to)
                changed = true
            } else {
                updated[key] = value
            }
        }
        // Имя в падеже («маме») само с «мама» не совпадает, но ключ имени уже канонический.
        val key = intent.args.values["nameKey"]
        if (key is ArgValue.Text && matches(key.value, from)) {
            val current = updated["name"]
            if (current is ArgValue.Text && !matches(current.value, from)) {
                updated["name"] = ArgValue.Text(to)
                changed = true
            }
        }
        if (!changed) return null
        val name = updated["name"]
        if (name is ArgValue.Text && updated.containsKey("nameKey")) {
            updated["nameKey"] = ArgValue.Text(nameNormalizer.canonical(name.value))
        }
        return intent.copy(
            args = Args(updated),
            phrase = intent.phrase + " (исправлено: " + to + ")",
        )
    }

    private fun matches(value: String, from: String): Boolean {
        if (value.equals(from, ignoreCase = true)) return true
        return nameNormalizer.canonical(value) == nameNormalizer.canonical(from)
    }

    /**
     * «Отмени последнее действие» идёт тем же путём, что и команда: гейт →
     * подтверждение → исполнитель → проверка → журнал (блок 21, B1). Запись
     * стека снимается только при попытке выполнения: отказ гейта (заблокированный
     * экран, офлайн), «нет» владельца и тишина её не тратят.
     */
    private suspend fun undoLast(u: Utterance.Meta, device: DeviceState, record: Boolean): AgentReply {
        val done = ledger.recall(u.utteranceId, UNDO_LEDGER_KEY)
        if (done != null) {
            val message = "Уже отменил: " + done.result.message
            writeRawJournal(u.utteranceId, u.phrase, "meta: отмена", 1.0, 1, "повтор: отмена не повторялась", message, record)
            return AgentReply.Repeated(message)
        }
        val waitingConfirmation = pending
        if (waitingConfirmation != null) {
            pending = null
            writeJournal(
                waitingConfirmation.intent,
                waitingConfirmation.request.level,
                "отменено: пришла новая команда",
                "Подтверждение снято.",
                waitingConfirmation.record,
            )
        }
        val entry = undo.peek()
        if (entry == null) {
            val message = "Нечего отменять."
            writeRawJournal(u.utteranceId, u.phrase, "meta: отмена", 1.0, 1, "отмена: стек пуст", message, record)
            return AgentReply.Nothing(message)
        }
        if (registry.byId(entry.inverse.toolId) == null) {
            undo.pop()
            val message = "Не могу отменить: инструмент " + entry.inverse.toolId + " не зарегистрирован."
            writeRawJournal(u.utteranceId, u.phrase, "meta: отмена", 1.0, 1, "отмена: нет инструмента", message, record)
            return AgentReply.Failed(message)
        }
        val inverse = Intent(
            toolId = entry.inverse.toolId,
            args = entry.inverse.args,
            confidence = u.confidence,
            utteranceId = u.utteranceId,
            phrase = u.phrase,
        )
        return runSteps(listOf(inverse), device, record, undoEntry = entry)
    }

    /**
     * Обратное действие после решения гейта. Запись стека снимается только
     * здесь, новая запись не кладётся: отмена отмены не предусмотрена.
     */
    private suspend fun runUndo(
        entry: UndoEntry,
        intent: Intent,
        tool: Tool,
        level: Int,
        record: Boolean,
    ): AgentReply {
        if (undo.peek() === entry) undo.pop()
        val result = try {
            tool.execute(intent.args, intent.utteranceId)
        } catch (e: Exception) {
            ToolResult(
                ok = false,
                message = e.message ?: e.javaClass.simpleName,
                failure = e.javaClass.simpleName,
            )
        }
        if (!result.ok) {
            val message = "Не получилось отменить: " + result.message
            writeJournal(intent, level, "отмена: ошибка", message, record)
            return AgentReply.Failed(message)
        }
        val verified = try {
            tool.verify(intent.args)
        } catch (e: Exception) {
            false
        }
        ledger.remember(intent.utteranceId, UNDO_LEDGER_KEY, LedgerRecord(result, verified))
        if (!verified) {
            val message = "Отменил, но проверить результат не удалось."
            writeJournal(intent, level, "отмена: проверка не прошла", message, record)
            return AgentReply.Failed(message)
        }
        val message = "Отменил: " + result.message
        writeJournal(intent, level, "отменено", message, record)
        return AgentReply.Done(message, level, undoAvailable = undo.size() > 0)
    }

    /**
     * Цепочка шагов. Шаг, который уже подтверждён владельцем, повторного
     * подтверждения не требует, но остальные проверки гейта для него сохраняются.
     */
    private suspend fun runSteps(
        steps: List<Intent>,
        device: DeviceState,
        record: Boolean,
        confirmed: Intent? = null,
        undoEntry: UndoEntry? = null,
    ): AgentReply {
        if (steps.isEmpty()) return AgentReply.Nothing("Нечего выполнять.")
        var last: AgentReply = AgentReply.Nothing("Нечего выполнять.")
        for (index in steps.indices) {
            val intent = steps[index]
            val decided = if (undoEntry != null) {
                gate.decideInverse(intent, device, undoEntry.level, undoEntry.phrase)
            } else {
                gate.decide(intent, device)
            }
            val decision = if (intent === confirmed && decided is GateDecision.Confirm) {
                GateDecision.Act(decided.tool, decided.request.level)
            } else {
                decided
            }
            when (decision) {
                is GateDecision.AskAgain -> {
                    if (undoEntry != null) {
                        if (decision.reason == AskReason.LOW_CONFIDENCE) {
                            // Фраза расслышана неуверенно: запись остаётся в стеке,
                            // ждём повтора. Уточнение не заводим — иначе обратное
                            // действие ушло бы в обход стека и гейта.
                            writeJournal(intent, -1, "отмена: " + decision.reason.name, decision.message, record)
                            return AgentReply.AskAgain(decision.message, decision.reason)
                        }
                        // Обратное действие не уточняется на лету: запись стека
                        // нельзя выполнить «другим» инструментом или аргументами.
                        if (this.undo.peek() === undoEntry) this.undo.pop()
                        val message = "Не получилось отменить: " + decision.message
                        writeJournal(intent, -1, "отмена: " + decision.reason.name, message, record)
                        return AgentReply.Failed(message)
                    }
                    writeJournal(intent, -1, "переспрос: " + decision.reason.name, decision.message, record)
                    if (pending == null && clarifications != null &&
                        (decision.optionIds.isNotEmpty() || decision.allowAll)
                    ) {
                        waiting = PendingClarification(
                            intent = intent,
                            missing = listOf("выбор"),
                            utteranceId = intent.utteranceId,
                            question = decision.message,
                            startedAtMillis = clock.nowMillis(),
                            options = decision.options,
                            optionIds = decision.optionIds,
                            allowAll = decision.allowAll,
                        )
                    }
                    return AgentReply.AskAgain(decision.message, decision.reason)
                }
                is GateDecision.Refuse -> {
                    writeJournal(intent, -1, "отказ: " + decision.reason.name, decision.message, record)
                    return AgentReply.Refused(decision.message, decision.reason)
                }
                is GateDecision.Confirm -> {
                    val remaining = steps.drop(index + 1)
                    val created = PendingConfirmation(intent, decision.request, clock.nowMillis(), remaining, record, undoEntry)
                    pending = created
                    writeJournal(intent, decision.request.level, "ожидаю подтверждение", decision.request.prompt, record)
                    return AgentReply.AskConfirmation(
                        decision.request.prompt,
                        decision.request.level,
                        created.deadlineMillis,
                        decision.request.mode,
                    )
                }
                is GateDecision.Act -> {
                    val reply = if (undoEntry != null) {
                        runUndo(undoEntry, intent, decision.tool, decision.level, record)
                    } else {
                        runTool(intent, decision.tool, decision.level, record)
                    }
                    if (reply !is AgentReply.Done) return reply
                    last = reply
                }
            }
        }
        return last
    }

    private suspend fun runTool(intent: Intent, tool: Tool, level: Int, record: Boolean): AgentReply {
        val existing = ledger.recall(intent.utteranceId, tool.spec.id)
        if (existing != null) {
            if (existing.verified) {
                val message = "Уже сделал: " + existing.result.message
                writeJournal(intent, level, "повтор: действие не повторялось", message, record)
                return AgentReply.Repeated(message)
            }
            val message = "Уже выполнял, но проверить результат не удалось."
            writeJournal(intent, level, "повтор: действие не повторялось", message, record)
            return AgentReply.Failed(message)
        }

        val result = try {
            tool.execute(intent.args, intent.utteranceId)
        } catch (e: Exception) {
            JarvisLog.e("agent", "исключение в " + intent.toolId, e)
            ToolResult(
                ok = false,
                message = "Не получилось выполнить: " + (e.message ?: e.javaClass.simpleName),
                failure = e.javaClass.simpleName,
            )
        }
        if (!result.ok) {
            val ask = result.clarification
            if (ask != null && pending == null && clarifications != null &&
                (ask.optionIds.isNotEmpty() || ask.allowAll)
            ) {
                // Инструмент не может продолжить без выбора владельца: запоминаем
                // ожидание, как уточнение-выбор из гейта, и переспрашиваем.
                waiting = PendingClarification(
                    intent = intent,
                    missing = listOf("выбор"),
                    utteranceId = intent.utteranceId,
                    question = ask.question,
                    startedAtMillis = clock.nowMillis(),
                    options = ask.options,
                    optionIds = ask.optionIds,
                    allowAll = ask.allowAll,
                )
                writeJournal(intent, level, "уточнение: выбор", ask.question, record)
                return AgentReply.AskAgain(ask.question, AskReason.AMBIGUOUS)
            }
            // Блок 21 (H1): текст ответа в logcat не уходит.
            JarvisLog.w("agent", "ошибка выполнения " + intent.toolId)
            writeJournal(intent, level, "ошибка выполнения", result.message, record)
            return AgentReply.Failed(result.message, result.failure)
        }
        // Блок 21 (H1): текст ответа в logcat не уходит.
        JarvisLog.i("agent", "выполнено " + intent.toolId + " (уровень " + level + ")")

        val verified = try {
            tool.verify(intent.args)
        } catch (e: Exception) {
            false
        }
        ledger.remember(intent.utteranceId, tool.spec.id, LedgerRecord(result, verified))

        if (!verified) {
            val message = "Сделал, но проверить результат не удалось. Дальше не продолжаю."
            writeJournal(intent, level, "проверка не прошла", message, record)
            return AgentReply.Failed(message)
        }

        if (result.alreadyDone) {
            val message = "Уже сделал: " + result.message
            writeJournal(intent, level, "повтор: действие не повторялось", message, record)
            return AgentReply.Repeated(message)
        }

        if (result.inverse != null) {
            undo.push(UndoEntry(intent.utteranceId, intent.phrase, result.inverse, level))
        }
        writeJournal(intent, level, "выполнено", result.message, record)
        return AgentReply.Done(result.message, level, undoAvailable = result.inverse != null, data = result.data)
    }

    private suspend fun writeJournal(intent: Intent, level: Int, decision: String, result: String, record: Boolean) {
        if (!record) return
        journal.record(
            JournalEntry(
                timestampMillis = clock.nowMillis(),
                utteranceId = intent.utteranceId,
                phrase = intent.phrase,
                parse = intent.render(),
                confidence = intent.confidence,
                level = level,
                decision = decision,
                result = result,
            ),
        )
    }

    private suspend fun writeRawJournal(
        utteranceId: String,
        phrase: String,
        parse: String,
        confidence: Double,
        level: Int,
        decision: String,
        result: String,
        record: Boolean,
    ) {
        if (!record) return
        journal.record(
            JournalEntry(
                timestampMillis = clock.nowMillis(),
                utteranceId = utteranceId,
                phrase = phrase,
                parse = parse,
                confidence = confidence,
                level = level,
                decision = decision,
                result = result,
            ),
        )
    }

    private companion object {
        /** Ключ идемпотентности отмены: одна фраза отменяет не больше одного действия. */
        const val UNDO_LEDGER_KEY = "agent.undo"
    }
}
