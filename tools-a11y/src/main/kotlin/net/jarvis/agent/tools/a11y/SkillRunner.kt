package net.jarvis.agent.tools.a11y

import net.jarvis.agent.core.Clock

/** Чем закончился навык. */
sealed class SkillResult {

    data class Finished(val log: List<String>, val tree: ScreenTree?) : SkillResult()

    /** Честный отказ: «не удалось: <шаг>». */
    data class Failed(val step: String, val reason: String, val log: List<String>) : SkillResult()

    data class Cancelled(val step: String, val log: List<String>) : SkillResult()

    data class Timeout(val step: String, val log: List<String>) : SkillResult()

    /**
     * Нужен выбор владельца: на экране несколько чатов с таким названием или
     * только похожие. options — подписи вариантов, optionIds — их номера (с 1).
     */
    data class Ambiguous(
        val question: String,
        val options: List<String>,
        val optionIds: List<Long>,
        val log: List<String>,
    ) : SkillResult()

    object ServiceUnavailable : SkillResult()

    data class NotAllowed(val packageName: String) : SkillResult()
}

/**
 * Движок навыков: ведёт шаги, проверяет результат после каждого действия,
 * повторяет навык ограниченное число раз и отказывает честно, называя шаг.
 * Отмена по «Отмена/Стоп» приходит через SkillControl.
 */
class SkillRunner(
    driver: ScreenDriver,
    private val clock: Clock,
    private val sleeper: Sleeper = RealSleeper,
    private val control: SkillControl = SkillControl(),
    private val session: SkillSession = SkillSession(),
) {

    private val guarded = GuardedScreenDriver(driver, session)

    @Volatile
    private var lastTree: ScreenTree? = null

    fun session(): SkillSession = session

    fun control(): SkillControl = control

    suspend fun run(skill: Skill): SkillResult {
        val log = mutableListOf<String>()
        control.start()
        session.openAct(skill.packages)
        val deadline = clock.nowMillis() + skill.timeoutMillis
        var failure: SkillResult? = null
        try {
            val attempts = skill.attempts.coerceAtLeast(1)
            for (attempt in 1..attempts) {
                log += "попытка " + attempt + " из " + attempts
                val outcome = runAttempt(skill, log, deadline)
                if (outcome == null) return SkillResult.Finished(log.toList(), lastTree)
                if (outcome !is SkillResult.Failed) return outcome
                failure = outcome
                if (attempt < attempts) sleeper.sleep(RETRY_DELAY_MILLIS)
            }
            return failure ?: SkillResult.Failed(skill.title, "навык не выполнился", log.toList())
        } finally {
            session.close()
            control.finish()
        }
    }

    private suspend fun runAttempt(skill: Skill, log: MutableList<String>, deadline: Long): SkillResult? {
        for (step in skill.steps) {
            if (control.isCancelled()) return SkillResult.Cancelled(step.title(), log.toList())
            if (clock.nowMillis() >= deadline) return SkillResult.Timeout(step.title(), log.toList())
            val outcome = runStep(step, log, deadline)
            if (outcome != null) return outcome
        }
        return null
    }

    private suspend fun runStep(step: Step, log: MutableList<String>, deadline: Long): SkillResult? = when (step) {
        is Step.OpenApp -> openApp(step, log)
        is Step.WaitFor -> waitFor(step, log, deadline)
        is Step.ClickById -> click(step.title(), log) { it.byId(step.id) }
        is Step.ClickByText -> click(step.title(), log) { it.byText(step.text) }
        is Step.OpenChat -> openChat(step, log, deadline)
        is Step.LongClick -> longClick(step, log)
        is Step.SetText -> setText(step, log)
        is Step.ToggleTo -> toggleTo(step, log)
        is Step.Swipe -> swipe(step, log)
        is Step.Back -> back(log)
        is Step.AssertText -> assertText(step, log)
        is Step.AssertNotText -> assertNotText(step, log)
        is Step.Delay -> delayStep(step, log)
    }

    private sealed class Look {
        data class Seen(val tree: ScreenTree) : Look()
        data class Stop(val result: SkillResult) : Look()
    }

    /** Осмотр: читаем экран и решаем, можно ли идти дальше. */
    private suspend fun observe(log: MutableList<String>): Look = when (val result = guarded.dump()) {
        is DumpResult.Tree -> {
            lastTree = result.tree
            Look.Seen(result.tree)
        }
        DumpResult.ServiceUnavailable -> Look.Stop(SkillResult.ServiceUnavailable)
        is DumpResult.NotAllowed -> Look.Stop(SkillResult.NotAllowed(result.packageName))
        DumpResult.Protected -> Look.Stop(SkillResult.Failed("осмотр", "на экране нет текста: защищённое окно", log.toList()))
        is DumpResult.Failed -> Look.Stop(SkillResult.Failed("осмотр", result.reason, log.toList()))
    }

    /** Осмотр после действия: сбой чтения не отменяет шаг, отказ доступа — отменяет. */
    private suspend fun lookAfter(log: MutableList<String>): SkillResult? {
        val look = observe(log)
        if (look is Look.Stop && look.result !is SkillResult.Failed) return look.result
        return null
    }

    private fun fail(step: String, reason: String, log: MutableList<String>): SkillResult =
        SkillResult.Failed(step, reason, log.toList())

    private suspend fun openApp(step: Step.OpenApp, log: MutableList<String>): SkillResult? {
        if (!session.allows(step.packageName)) return SkillResult.NotAllowed(step.packageName)
        log += step.title()
        return when (val result = guarded.openApp(step.packageName)) {
            ActionResult.Done -> lookAfter(log)
            ActionResult.NotFound -> fail(step.title(), "приложение не найдено на телефоне", log)
            ActionResult.ServiceUnavailable -> SkillResult.ServiceUnavailable
            ActionResult.NotAllowed -> SkillResult.NotAllowed(step.packageName)
            is ActionResult.Failed -> fail(step.title(), result.reason, log)
        }
    }

    private suspend fun waitFor(step: Step.WaitFor, log: MutableList<String>, deadline: Long): SkillResult? {
        val stepDeadline = minOf(clock.nowMillis() + step.timeoutMillis, deadline)
        while (true) {
            if (control.isCancelled()) return SkillResult.Cancelled(step.title(), log.toList())
            val look = observe(log)
            if (look is Look.Stop) {
                if (look.result !is SkillResult.Failed) return look.result
            } else {
                val tree = (look as Look.Seen).tree
                val found = when {
                    step.id.isNotEmpty() && step.text.isNotEmpty() ->
                        tree.byId(step.id)?.takeIf { it.hasText(step.text) } ?: tree.byText(step.text)
                    step.id.isNotEmpty() -> tree.byId(step.id)
                    else -> tree.byText(step.text)
                }
                if (found != null) {
                    log += step.title()
                    return null
                }
            }
            if (clock.nowMillis() >= stepDeadline) {
                val wanted = if (step.text.isNotEmpty()) step.text else step.id
                return fail(step.title(), "не дождался на экране «" + wanted + "»", log)
            }
            sleeper.sleep(POLL_MILLIS)
        }
    }

    private suspend fun click(title: String, log: MutableList<String>, find: (ScreenTree) -> UiNode?): SkillResult? {
        val look = observe(log)
        if (look is Look.Stop) return look.result
        val tree = (look as Look.Seen).tree
        val node = find(tree) ?: return fail(title, "не нашёл на экране нужный элемент", log)
        log += title
        return when (val result = guarded.click(node)) {
            ActionResult.Done -> lookAfter(log)
            ActionResult.ServiceUnavailable -> SkillResult.ServiceUnavailable
            ActionResult.NotAllowed -> SkillResult.NotAllowed(tree.packageName)
            ActionResult.NotFound -> fail(title, "элемент исчез с экрана", log)
            is ActionResult.Failed -> fail(title, result.reason, log)
        }
    }

    /**
     * Открыть чат по точному названию (блок 17): ждём, пока поиск покажет
     * запрос, затем ищем точное совпадение. Одно точное — открываем; несколько
     * точных или только похожие — возвращаем вопрос-выбор; ничего — честный отказ.
     * Выбранный владельцем вариант (chosen) открываем по названию как есть.
     */
    private suspend fun openChat(step: Step.OpenChat, log: MutableList<String>, deadline: Long): SkillResult? {
        val chosen = step.chosen.trim()
        val waitDeadline = minOf(clock.nowMillis() + CHAT_WAIT_MILLIS, deadline)
        var ambiguous: ChatLookup.Choose? = null
        var ambiguousSince = 0L
        while (true) {
            if (control.isCancelled()) return SkillResult.Cancelled(step.title(), log.toList())
            val look = observe(log)
            if (look is Look.Stop) {
                if (look.result !is SkillResult.Failed) return look.result
            } else {
                val tree = (look as Look.Seen).tree
                if (chosen.isNotEmpty()) {
                    val node = WhatsAppChats.byTitle(tree, chosen)
                    if (node != null) return clickChat(step, node, chosen, log)
                } else if (WhatsAppChats.searchShows(tree, step.key)) {
                    when (val found = WhatsAppChats.lookup(tree, step.key)) {
                        is ChatLookup.One -> return clickChat(step, found.node, found.title, log)
                        is ChatLookup.Choose -> {
                            if (ambiguous == null || ambiguous?.titles != found.titles) {
                                ambiguous = found
                                ambiguousSince = clock.nowMillis()
                            }
                        }
                        ChatLookup.None -> ambiguous = null
                    }
                }
            }
            val now = clock.nowMillis()
            if (ambiguous != null && now - ambiguousSince >= CHAT_SETTLE_MILLIS) break
            if (now >= waitDeadline) break
            sleeper.sleep(POLL_MILLIS)
        }
        val choice = ambiguous
        if (chosen.isEmpty() && choice != null) {
            val listed = choice.titles.joinToString("; ") { "«" + it + "»" }
            val exact = choice.titles.any { ChatNames.exact(it, step.key) }
            val question = if (exact) {
                "Нашёл несколько чатов с названием «" + step.name + "»: " + listed + ". Какой открыть?"
            } else {
                "Точного чата «" + step.name + "» нет. Нашёл похожие: " + listed + ". Какой открыть?"
            }
            return SkillResult.Ambiguous(
                question = question,
                options = choice.titles,
                optionIds = choice.nodes.indices.map { (it + 1).toLong() },
                log = log.toList(),
            )
        }
        val reason = if (chosen.isNotEmpty()) {
            "выбранный чат «" + chosen + "» не нашёлся в поиске"
        } else {
            "не нашёл чат с точным названием «" + step.name + "» в WhatsApp"
        }
        return fail(step.title(), reason, log)
    }

    /** Нажать на найденную строку чата и убедиться, что открылся именно он. */
    private suspend fun clickChat(
        step: Step.OpenChat,
        node: UiNode,
        expected: String,
        log: MutableList<String>,
    ): SkillResult? {
        when (val result = guarded.click(node)) {
            ActionResult.Done -> Unit
            ActionResult.ServiceUnavailable -> return SkillResult.ServiceUnavailable
            ActionResult.NotAllowed -> return SkillResult.NotAllowed(lastTree?.packageName.orEmpty())
            ActionResult.NotFound -> return fail(step.title(), "строка чата исчезла с экрана", log)
            is ActionResult.Failed -> return fail(step.title(), result.reason, log)
        }
        log += step.title()
        lookAfter(log)?.let { if (it !is SkillResult.Failed) return it }
        val tree = lastTree
        if (tree != null) {
            val opened = tree.nodes.any { candidate ->
                candidate.label.trim().equals(expected, ignoreCase = true) ||
                    ChatNames.exact(candidate.label, expected)
            }
            if (!opened) {
                return fail(step.title(), "открытый чат не совпал с названием «" + expected + "»", log)
            }
        }
        return null
    }

    private suspend fun longClick(step: Step.LongClick, log: MutableList<String>): SkillResult? {
        val look = observe(log)
        if (look is Look.Stop) return look.result
        val tree = (look as Look.Seen).tree
        val node = when {
            step.id.isNotEmpty() -> tree.byId(step.id)
            else -> tree.byText(step.text)
        } ?: return fail(step.title(), "не нашёл на экране нужный элемент", log)
        log += step.title()
        return when (val result = guarded.longClick(node)) {
            ActionResult.Done -> lookAfter(log)
            ActionResult.ServiceUnavailable -> SkillResult.ServiceUnavailable
            ActionResult.NotAllowed -> SkillResult.NotAllowed(tree.packageName)
            ActionResult.NotFound -> fail(step.title(), "элемент исчез с экрана", log)
            is ActionResult.Failed -> fail(step.title(), result.reason, log)
        }
    }

    private suspend fun setText(step: Step.SetText, log: MutableList<String>): SkillResult? {
        val look = observe(log)
        if (look is Look.Stop) return look.result
        val tree = (look as Look.Seen).tree
        val node = when {
            step.id.isNotEmpty() -> tree.byId(step.id)
            step.text.isNotEmpty() -> tree.byText(step.text)
            else -> tree.editable()
        } ?: return fail(step.title(), "не нашёл поле ввода", log)
        if (!node.editable) return fail(step.title(), "поле ввода не принимает текст", log)
        when (val result = guarded.setText(node, step.value)) {
            ActionResult.Done -> Unit
            ActionResult.ServiceUnavailable -> return SkillResult.ServiceUnavailable
            ActionResult.NotAllowed -> return SkillResult.NotAllowed(tree.packageName)
            ActionResult.NotFound -> return fail(step.title(), "поле ввода исчезло с экрана", log)
            is ActionResult.Failed -> return fail(step.title(), result.reason, log)
        }
        val after = observe(log)
        if (after is Look.Seen) {
            val inserted = if (step.id.isNotEmpty()) {
                val updated = after.tree.byId(step.id)
                updated != null && updated.text.contains(step.value, ignoreCase = true)
            } else {
                after.tree.hasText(step.value)
            }
            if (!inserted) return fail(step.title(), "текст не вставился в поле", log)
        } else if (after is Look.Stop && after.result !is SkillResult.Failed) {
            return after.result
        }
        log += step.title()
        return null
    }

    private suspend fun toggleTo(step: Step.ToggleTo, log: MutableList<String>): SkillResult? {
        val look = observe(log)
        if (look is Look.Stop) return look.result
        val tree = (look as Look.Seen).tree
        val switch = tree.byText(step.onText) ?: tree.byText(step.offText)
            ?: return fail(step.title(), "не нашёл переключатель на экране", log)
        val current = if (switch.hasText(step.onText)) true else false
        if (current == step.on) {
            log += step.title() + " — уже так"
            return null
        }
        return when (val result = guarded.click(switch)) {
            ActionResult.Done -> {
                val after = observe(log)
                if (after is Look.Stop) return after.result
                val updated = (after as Look.Seen).tree
                val wanted = if (step.on) step.onText else step.offText
                if (!updated.hasText(wanted)) return fail(step.title(), "состояние не переключилось", log)
                log += step.title()
                null
            }
            ActionResult.ServiceUnavailable -> SkillResult.ServiceUnavailable
            ActionResult.NotAllowed -> SkillResult.NotAllowed(tree.packageName)
            ActionResult.NotFound -> fail(step.title(), "переключатель исчез с экрана", log)
            is ActionResult.Failed -> fail(step.title(), result.reason, log)
        }
    }

    private suspend fun swipe(step: Step.Swipe, log: MutableList<String>): SkillResult? {
        val look = observe(log)
        if (look is Look.Stop) return look.result
        val tree = (look as Look.Seen).tree
        val node = if (step.id.isNotEmpty()) tree.byId(step.id) else tree.scrollable()
        log += step.title()
        return when (val result = guarded.scrollForward(node)) {
            ActionResult.Done -> lookAfter(log)
            ActionResult.ServiceUnavailable -> SkillResult.ServiceUnavailable
            ActionResult.NotAllowed -> SkillResult.NotAllowed(tree.packageName)
            ActionResult.NotFound -> fail(step.title(), "прокручивать нечего", log)
            is ActionResult.Failed -> fail(step.title(), result.reason, log)
        }
    }

    private suspend fun back(log: MutableList<String>): SkillResult? {
        log += Step.Back.title()
        return when (val result = guarded.back()) {
            ActionResult.Done -> lookAfter(log)
            ActionResult.ServiceUnavailable -> SkillResult.ServiceUnavailable
            ActionResult.NotAllowed -> SkillResult.NotAllowed(lastTree?.packageName.orEmpty())
            ActionResult.NotFound -> fail(Step.Back.title(), "вернуться назад не получилось", log)
            is ActionResult.Failed -> fail(Step.Back.title(), result.reason, log)
        }
    }

    private suspend fun assertText(step: Step.AssertText, log: MutableList<String>): SkillResult? {
        val look = observe(log)
        if (look is Look.Stop) return look.result
        val tree = (look as Look.Seen).tree
        if (!tree.hasText(step.text)) return fail(step.title(), "на экране нет «" + step.text + "»", log)
        log += step.title()
        return null
    }

    private suspend fun assertNotText(step: Step.AssertNotText, log: MutableList<String>): SkillResult? {
        val look = observe(log)
        if (look is Look.Stop) return look.result
        val tree = (look as Look.Seen).tree
        if (tree.hasText(step.text)) return fail(step.title(), "на экране всё ещё есть «" + step.text + "»", log)
        log += step.title()
        return null
    }

    private suspend fun delayStep(step: Step.Delay, log: MutableList<String>): SkillResult? {
        sleeper.sleep(step.millis)
        log += step.title()
        return null
    }

    private companion object {
        const val POLL_MILLIS = 250L
        const val RETRY_DELAY_MILLIS = 500L

        /** Сколько ждём, пока поиск WhatsApp покажет результаты. */
        const val CHAT_WAIT_MILLIS = 6_000L

        /** Сколько ждём после первого похожего результата: вдруг точный доедет. */
        const val CHAT_SETTLE_MILLIS = 750L
    }
}
