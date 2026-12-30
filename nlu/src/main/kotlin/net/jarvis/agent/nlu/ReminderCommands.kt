package net.jarvis.agent.nlu

/** «Отложи все напоминания на час» (spec-commands §1). */
internal object ReminderCommands {

    private val snooze = Regex(
        "^(?:отложи|перенеси|сдвинь)\\s+(все\\s+)?напоминани(?:я|е|ю|й)(?:\\s+на\\s+(.+))?$",
    )

    fun match(c: Ctx): ParseResult? {
        val match = snooze.find(c.text) ?: return null
        val tail = match.groupValues[2].trim()
        val millis = DurationParser.parse(if (tail.isEmpty()) c.text else tail)
            ?: return c.clarify("На сколько отложить напоминания?", "длительность")
        val slots = mutableMapOf<String, Slot>("minutes" to Slot.Number(millis / 60_000L))
        val all = match.groupValues[1].isNotBlank() || c.text.contains("напоминания")
        if (all) slots["all"] = Slot.Flag(true)
        return c.command("reminder.snooze", slots)
    }
}
