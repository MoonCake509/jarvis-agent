package net.jarvis.agent.nlu

/** «Отложи все напоминания на час» (spec-commands §1). */
internal object ReminderCommands {

    private val snooze = Regex(
        "^(?:отложи|перенеси|сдвинь)\\s+(все\\s+)?напоминани(?:я|е|ю|й)(?:\\s+на\\s+(.+))?$",
    )

    /** «Отмени напоминание»: какое именно — агент выберет сам или переспросит. */
    private val cancel = Regex("^(?:отмени|убери|удали|сотри)\\s+(все\\s+)?напоминани(?:я|е|ю|й)$")

    /** «Покажи напоминания»: список активных напоминаний по времени (не геозоны). */
    private val list = Regex(
        "^(?:(?:покажи|выведи|какие|открой|назови)\\s+(?:у\\s+меня\\s+)?(?:мои\\s+|все\\s+)?(?:список\\s+)?напоминани(?:я|й|е)" +
            "|(?:мои|все)\\s+напоминания|список\\s+напоминаний|напоминания)$",
    )

    fun match(c: Ctx): ParseResult? {
        if (list.matches(c.text)) return c.command("reminder.list", emptyMap())
        val cancelMatch = cancel.find(c.text)
        if (cancelMatch != null) {
            val all = cancelMatch.groupValues[1].isNotBlank()
            val slots: Map<String, Slot> = if (all) mapOf("all" to Slot.Flag(true)) else emptyMap()
            return c.command("reminder.cancel", slots)
        }
        val match = snooze.find(c.text) ?: return null
        val tail = match.groupValues[2].trim()
        val millis = DurationParser.parse(if (tail.isEmpty()) c.text else tail)
        val all = match.groupValues[1].isNotBlank() || c.text.contains("напоминания")
        val known: Map<String, Slot> = if (all) mapOf("all" to Slot.Flag(true)) else emptyMap()
        if (millis == null || millis <= 0L) {
            return c.clarify("На сколько отложить напоминания?", "reminder.snooze", known, "длительность")
        }
        val slots = mutableMapOf<String, Slot>("minutes" to Slot.Number(millis / 60_000L))
        if (all) slots["all"] = Slot.Flag(true)
        return c.command("reminder.snooze", slots)
    }
}
