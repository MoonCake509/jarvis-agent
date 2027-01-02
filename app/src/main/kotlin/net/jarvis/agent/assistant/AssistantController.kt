package net.jarvis.agent.assistant

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.jarvis.agent.bridge.FallbackRouter
import net.jarvis.agent.bridge.IntentFactory
import net.jarvis.agent.bridge.SummaryProvider
import net.jarvis.agent.bridge.SummaryUi
import net.jarvis.agent.core.Agent
import net.jarvis.agent.core.AgentReply
import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.ConfirmMode
import net.jarvis.agent.core.ConfirmationAnswer
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.JarvisLog
import net.jarvis.agent.core.Journal
import net.jarvis.agent.core.JournalEntry
import net.jarvis.agent.core.MetaKind
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.Utterance
import net.jarvis.agent.llm.RouterOutcome
import net.jarvis.agent.llm.RouterRefusal
import net.jarvis.agent.nlu.Nlu
import net.jarvis.agent.nlu.ParseResult
import net.jarvis.agent.tools.local.EXACT_ALARM_FAILURE
import net.jarvis.agent.voice.ListeningSession
import net.jarvis.agent.voice.SpeechToText
import net.jarvis.agent.voice.TextToSpeech

/** Подтверждение, которое ждёт ответа: что прочитано вслух и до какого момента. */
data class ConfirmationUi(
    val utteranceId: String,
    val prompt: String,
    val level: Int,
    val mode: ConfirmMode,
    val deadlineMillis: Long,
)

data class AssistantUiState(
    val listening: Boolean = false,
    val partial: String = "",
    val result: String = "",
    val undoAvailable: Boolean = false,
    /** Инструмент отказал из-за точных будильников: экран предлагает выдать разрешение. */
    val exactAlarmPermissionNeeded: Boolean = false,
    val confirmation: ConfirmationUi? = null,
    val summary: SummaryUi = SummaryUi("Ничего не запланировано", emptyList(), emptyList()),
    val detailsExpanded: Boolean = false,
    val journal: List<JournalEntry> = emptyList(),
)

/**
 * Голосовая петля: кнопка → распознавание → разбор → гейт → инструмент →
 * проверка → журнал → ответ вслух. Android здесь нет, только интерфейсы,
 * поэтому тот же класс проверяется сквозными тестами.
 *
 * Кнопки на экране вызывают обычные функции, а работа с агентом идёт
 * в переданной области корутин.
 */
class AssistantController(
    private val agent: Agent,
    private val nlu: Nlu,
    private val factory: IntentFactory,
    private val stt: SpeechToText,
    private val tts: TextToSpeech,
    private val journal: Journal,
    private val summary: SummaryProvider,
    private val deviceState: () -> DeviceState,
    private val scope: CoroutineScope,
    private val clock: Clock = SystemClock,
    private val fallback: FallbackRouter? = null,
    /** Сколько ждать, пока вопрос без озвучки появится на экране (блок 20). */
    private val promptShownSettleMillis: Long = PROMPT_SHOWN_SETTLE_MILLIS,
    /**
     * Страховка открытия окна (блок 21): сколько ждать сигнала «озвучка закончена»,
     * если движок синтеза его не пришлёт.
     */
    private val promptSpokenFallbackMillis: Long = PROMPT_SPOKEN_FALLBACK_MILLIS,
) {

    private val _state = MutableStateFlow(AssistantUiState())
    val state: StateFlow<AssistantUiState> = _state.asStateFlow()

    private var counter = 0L
    private var confirmationJob: Job? = null
    private var promptJob: Job? = null
    private var promptFallbackJob: Job? = null
    private var clarificationJob: Job? = null
    private var lastSpoken: String? = null

    /** Окно подтверждения уже открыто для этой фразы: второй раз не переоткрываем. */
    private var windowOpenedFor: String? = null

    private val session = ListeningSession(
        onPhrase = { text, confidence -> submit(text, confidence) },
        onProblem = { message -> onListeningProblem(message) },
    )

    init {
        scope.launch {
            stt.events.collect { event ->
                session.accept(event)
                _state.update { it.copy(partial = session.partial) }
            }
        }
        scope.launch { refresh() }
    }

    /**
     * Удержание кнопки голоса: начинаем слушать. Нажатие останавливает
     * отсчёт подтверждения: на уровне 2 действие отменяется, на уровне 3
     * окно ждёт ответа голосом, пока идёт прослушивание.
     */
    fun startListening(hold: Boolean = true) {
        tts.stop()
        cancelPromptWaiting()
        windowOpenedFor = null
        confirmationJob?.cancel()
        clarificationJob?.cancel()
        val pending = agent.pendingConfirmation()
        if (pending != null && pending.request.mode == ConfirmMode.COUNTDOWN) {
            val dropped = agent.dropWaiting()
            _state.update {
                it.copy(
                    result = CANCELLED_MESSAGE,
                    undoAvailable = false,
                    confirmation = null,
                )
            }
            scope.launch {
                agent.journalDropped(dropped, "нажата кнопка микрофона")
                refresh()
            }
        }
        session.reset()
        _state.update { it.copy(listening = true, partial = "") }
        // Блок 21 (M7): кнопка удерживается — конец фразы по отпусканию; виджет,
        // плитка и ассистент — запись заканчивается сама по тишине.
        if (hold) stt.startHeld() else stt.start()
    }

    /** Отпустили кнопку: фраза досказывается и уходит агенту. */
    fun stopListening() {
        stt.stop()
        _state.update { it.copy(listening = false) }
    }

    /**
     * Остановить голос (кнопка, «отмена», отладочный вход): микрофон и синтез
     * выключаются, ожидающее подтверждение и уточнение снимаются и не
     * сработают позже от таймера или чужой фразы.
     */
    fun stopVoice() {
        tts.stop()
        stt.cancel()
        session.reset()
        cancelPromptWaiting()
        windowOpenedFor = null
        confirmationJob?.cancel()
        clarificationJob?.cancel()
        val dropped = agent.dropWaiting()
        _state.update { it.copy(listening = false, partial = "", confirmation = null) }
        if (!dropped.isEmpty) {
            scope.launch {
                agent.journalDropped(dropped, "остановлен голос")
                refresh()
            }
        }
    }

    fun isIdle(): Boolean =
        !stt.listening && agent.pendingConfirmation() == null && agent.pendingClarification() == null

    /**
     * Ошибка распознавания или молчание отменяют ожидающее действие:
     * «висящего» подтверждения не остаётся.
     */
    private fun onListeningProblem(message: String) {
        val dropped = agent.dropWaiting()
        show(message)
        if (!dropped.isEmpty) {
            scope.launch {
                agent.journalDropped(dropped, "ошибка распознавания")
                refresh()
            }
        }
    }

    /** Слушает ли агент прямо сейчас: нужно команде «перестань слушать». */
    fun isListening(): Boolean = stt.listening

    /** Последняя фраза, сказанная вслух: команда «повтори». */
    fun lastSpoken(): String? = lastSpoken

    /** Фраза владельца: разбор, гейт, выполнение, ответ. */
    fun submit(text: String, confidence: Double = 1.0) {
        val phrase = text.trim()
        if (phrase.isEmpty()) return
        counter += 1
        val utteranceId = "u-" + clock.nowMillis() + "-" + counter
        scope.launch {
            val parsed = nlu.parse(phrase, confidence)
            val device = deviceState()
            val router = fallback
            // Пока ждём уточнение, короткая фраза — ответ на него, а не вопрос модели.
            val waiting = agent.pendingClarification() != null
            if (parsed is ParseResult.NotUnderstood && router != null && !device.offline && !waiting) {
                applyModel(phrase, utteranceId, router, device)
                return@launch
            }
            val utterance = factory.toUtterance(parsed, phrase, utteranceId)
            applyReply(agent.handle(utterance, device))
        }
    }

    /**
     * Фразу, которую не поняла грамматика, спрашиваем у модели. Команду она
     * только предлагает: предложение проходит тот же гейт с подтверждением «да».
     * Без сети и без настроенного шлюза отвечаем по-старому: «не понял».
     */
    private suspend fun applyModel(
        phrase: String,
        utteranceId: String,
        router: FallbackRouter,
        device: DeviceState,
    ) {
        when (val outcome = router.route(phrase)) {
            is RouterOutcome.Command -> {
                val intent = router.toIntent(outcome, utteranceId)
                applyReply(agent.handle(Utterance.Command(intent), device))
            }
            is RouterOutcome.Answer -> {
                // Флаг «не записывай это» действует и на ответы модели.
                agent.recordModelReply(utteranceId, phrase, "llm: ответ", outcome.text)
                show(spoken(outcome.text))
            }
            is RouterOutcome.Refused -> {
                if (outcome.reason == RouterRefusal.NOT_CONFIGURED) {
                    applyReply(agent.handle(Utterance.NotUnderstood(utteranceId, phrase, 1.0), device))
                } else {
                    agent.recordModelReply(
                        utteranceId,
                        phrase,
                        "llm: отказ " + outcome.reason.name,
                        outcome.message,
                    )
                    show(outcome.message)
                }
            }
        }
    }

    private fun spoken(text: String): String =
        if (text.length <= MAX_SPOKEN_CHARS) text else text.take(MAX_SPOKEN_CHARS) + "…"

    fun answerYes() = answer(ConfirmationAnswer.YES, "да")

    fun answerNo() = answer(ConfirmationAnswer.NO, "нет")

    fun undo() {
        counter += 1
        val utteranceId = "u-" + clock.nowMillis() + "-" + counter
        val phrase = "отмени последнее действие"
        scope.launch {
            applyReply(agent.handle(Utterance.Meta(utteranceId, phrase, MetaKind.UNDO_LAST), deviceState()))
        }
    }

    fun toggleDetails() {
        _state.update { it.copy(detailsExpanded = !it.detailsExpanded) }
    }

    private fun answer(answer: ConfirmationAnswer, phrase: String) {
        cancelPromptWaiting()
        confirmationJob?.cancel()
        val pending = agent.pendingConfirmation()
        counter += 1
        val utteranceId = pending?.intent?.utteranceId ?: ("u-" + clock.nowMillis() + "-" + counter)
        scope.launch {
            applyReply(agent.handle(Utterance.Answer(utteranceId, phrase, answer), deviceState()))
        }
    }

    private fun applyReply(reply: AgentReply) {
        windowOpenedFor = null
        when (reply) {
            is AgentReply.AskConfirmation -> {
                val utteranceId = agent.pendingConfirmation()?.intent?.utteranceId ?: ""
                _state.update {
                    it.copy(
                        listening = false,
                        partial = "",
                        result = "",
                        undoAvailable = false,
                        confirmation = ConfirmationUi(
                            utteranceId = utteranceId,
                            prompt = reply.prompt,
                            level = reply.level,
                            mode = reply.mode,
                            deadlineMillis = reply.deadlineMillis,
                        ),
                    )
                }
                lastSpoken = reply.prompt
                if (tts.ready) {
                    tts.speak(reply.prompt) {
                        onPromptSpoken(utteranceId)
                    }
                    armPromptFallback(utteranceId)
                } else {
                    // Синтез не готов (блок 20): озвучки не будет, вопрос уже
                    // показан текстом — отсчёт начнётся после того, как он
                    // появится на экране.
                    onPromptShown(utteranceId)
                }
            }
            is AgentReply.Done -> show(reply.message, reply.undoAvailable)
            is AgentReply.AskAgain -> {
                show(reply.message)
                agent.pendingClarification()?.let { scheduleClarification(it.utteranceId, it.deadlineMillis) }
            }
            is AgentReply.Refused -> show(reply.message)
            is AgentReply.Cancelled -> show(reply.message)
            is AgentReply.Failed -> show(
                reply.message,
                exactAlarmPermissionNeeded = reply.failure == EXACT_ALARM_FAILURE,
            )
            is AgentReply.Repeated -> show(reply.message)
            is AgentReply.Nothing -> show(reply.message)
        }
        scope.launch { refresh() }
    }

    /**
     * Синтез договорил вопрос — только теперь начинается окно подтверждения.
     * Запоздалый вызов (подтверждение уже снято ответом, отменой или новой
     * командой) ничего не делает.
     */
    private fun onPromptSpoken(utteranceId: String) {
        cancelPromptWaiting()
        promptJob = scope.launch { startConfirmationWindow(utteranceId) }
    }

    /**
     * Страховка (блок 21): движок синтеза может не сообщить о конце озвучки —
     * нет голоса, звук выключен, движок завис. Тогда окно всё равно открывается
     * по таймеру: подтверждение не должно висеть без срока. Настоящий сигнал
     * движка приходит раньше и страховку снимает.
     */
    private fun armPromptFallback(utteranceId: String) {
        promptFallbackJob?.cancel()
        promptFallbackJob = scope.launch {
            delay(promptSpokenFallbackMillis)
            JarvisLog.w("assistant", "синтез не сообщил о конце озвучки: окно открыто по страховке")
            onPromptSpoken(utteranceId)
        }
    }

    /** Снять оба ожидания открытия окна: сигнал синтеза и страховку. */
    private fun cancelPromptWaiting() {
        promptJob?.cancel()
        promptFallbackJob?.cancel()
    }

    /**
     * Синтез не готов: вопрос показан текстом. Отсчёт не стартует раньше, чем
     * вопрос появится на экране — ждём кадр и только потом открываем окно.
     */
    private fun onPromptShown(utteranceId: String) {
        cancelPromptWaiting()
        promptJob = scope.launch {
            delay(promptShownSettleMillis)
            startConfirmationWindow(utteranceId)
        }
    }

    /** Открыть окно подтверждения: дедлайн считается от этого момента. */
    private suspend fun startConfirmationWindow(utteranceId: String) {
        // Окно открывается один раз на фразу: запоздалый сигнал синтеза или
        // страховка не должны переносить дедлайн и продлевать ожидание.
        if (windowOpenedFor == utteranceId) return
        val deadline = agent.confirmationPromptFinished(utteranceId) ?: return
        val current = agent.pendingConfirmation() ?: return
        if (current.intent.utteranceId != utteranceId) return
        windowOpenedFor = utteranceId
        _state.update { state ->
            val ui = state.confirmation
            if (ui != null && ui.utteranceId == utteranceId) {
                state.copy(confirmation = ui.copy(deadlineMillis = deadline))
            } else {
                state
            }
        }
        scheduleConfirmation(utteranceId, deadline)
    }

    /**
     * Окно подтверждения закрывается само: на уровне 2 тишина означает согласие,
     * на уровне 3 — отмену. Ответ владельца приходит раньше и снимает ожидание,
     * поэтому к дедлайну подтверждения может уже не быть.
     */
    private fun scheduleConfirmation(utteranceId: String, deadlineMillis: Long) {
        confirmationJob?.cancel()
        confirmationJob = scope.launch {
            val wait = deadlineMillis - clock.nowMillis()
            if (wait > 0L) delay(wait)
            val reply = agent.expire(utteranceId, deviceState()) ?: return@launch
            applyReply(reply)
        }
    }

    /**
     * Окно уточнения закрывается само: не дождались ответа — агент забывает
     * шаблон и говорит «Ничего не делаю».
     */
    private fun scheduleClarification(utteranceId: String, deadlineMillis: Long) {
        clarificationJob?.cancel()
        clarificationJob = scope.launch {
            val wait = deadlineMillis - clock.nowMillis()
            if (wait > 0L) delay(wait)
            val reply = agent.expireClarification(utteranceId) ?: return@launch
            applyReply(reply)
        }
    }

    private fun show(
        message: String,
        undoAvailable: Boolean = false,
        exactAlarmPermissionNeeded: Boolean = false,
    ) {
        cancelPromptWaiting()
        confirmationJob?.cancel()
        clarificationJob?.cancel()
        _state.update {
            it.copy(
                listening = false,
                partial = "",
                result = message,
                undoAvailable = undoAvailable,
                exactAlarmPermissionNeeded = exactAlarmPermissionNeeded,
                confirmation = null,
            )
        }
        speak(message)
    }

    private fun speak(text: String) {
        if (text.isBlank()) return
        lastSpoken = text
        tts.speak(text)
    }

    private suspend fun refresh() {
        val built = try {
            summary.build()
        } catch (e: Exception) {
            null
        }
        val entries = try {
            journal.recent(JOURNAL_LIMIT)
        } catch (e: Exception) {
            emptyList()
        }
        _state.update { current ->
            current.copy(
                summary = built ?: current.summary,
                journal = entries,
            )
        }
    }

    private companion object {
        const val JOURNAL_LIMIT = 50
        const val MAX_SPOKEN_CHARS = 900
        const val CANCELLED_MESSAGE = "Отменил. Ничего не делаю."

        /** Пауза перед открытием окна, когда вопрос не озвучен: кадр успевает нарисоваться. */
        const val PROMPT_SHOWN_SETTLE_MILLIS = 250L

        /**
         * Страховка открытия окна: столько ждём сигнала «озвучка закончена»,
         * если движок синтеза его не пришлёт (блок 21).
         */
        const val PROMPT_SPOKEN_FALLBACK_MILLIS = 15_000L
    }
}
