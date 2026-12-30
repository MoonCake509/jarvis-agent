package net.jarvis.agent.nlu

/** Задачи: добавить, отметить, показать, перенести, удалить (spec-commands §11). */
internal object TaskCommands {

    private val add = Regex("^(?:добавь|создай|запиши|поставь|заведи)\\s+задачу(?:\\s+(.+))?$")
    private val markDone = Regex("^(?:отметь|отметить)\\s+задачу(?:\\s+(.+))?$")
    private val donePhrase = Regex("^задача\\s+(.+?)\\s+(?:выполнена|готова|сделана)$")
    private val reopen = Regex("^(?:верни\\s+задачу|сними\\s+отметку\\s+с\\s+задачи)(?:\\s+(.+))?$")
    private val list = Regex(
        "^(?:покажи|выведи|какие|что)\\s+(?:мне\\s+)?(?:все\\s+)?задачи" +
            "(?:\\s+на\\s+(сегодня|завтра))?$",
    )
    private val listBare = Regex("^(?:все\\s+)?задачи(?:\\s+на\\s+(сегодня|завтра))?$")
    private val reschedule = Regex("^(?:перенеси|отложи)\\s+задачу(?:\\s+(.+?))?\\s+на\\s+(.+)$")
    private val delete = Regex("^(?:удали|убери|сотри)\\s+задачу(?:\\s+(.+))?$")

    private val doneTail = Regex(
        "(?:\\s+как)?\\s*(?:выполненной|выполнено|выполненную|готово|сделанной|сделано)$",
    )

    fun match(c: Ctx): ParseResult? {
        add.find(c.text)?.let { match ->
            val tail = match.groupValues[1].trim()
            if (tail.isEmpty()) return c.clarify("Какую задачу добавить?", "текст")
            val moment = c.moment(tail)
            val text = moment?.text ?: tail
            if (text.isEmpty()) return c.clarify("Какую задачу добавить?", "текст")
            val slots = mutableMapOf<String, Slot>("text" to Slot.Text(text))
            if (moment != null) slots["dueAtMillis"] = Slot.Number(moment.millis)
            return c.command("task.add", slots)
        }
        markDone.find(c.text)?.let { match ->
            val selector = match.groupValues[1].trim().replace(doneTail, "").trim()
            val slots = if (selector.isEmpty()) emptyMap() else mapOf("selector" to Slot.Text(selector))
            return c.command("task.done", slots)
        }
        donePhrase.find(c.text)?.let { match ->
            return c.command("task.done", mapOf("selector" to Slot.Text(match.groupValues[1].trim())))
        }
        reopen.find(c.text)?.let { match ->
            val selector = match.groupValues[1].trim()
            val slots = mutableMapOf<String, Slot>("done" to Slot.Flag(false))
            if (selector.isNotEmpty()) slots["selector"] = Slot.Text(selector)
            return c.command("task.done", slots)
        }
        val listMatch = list.find(c.text) ?: listBare.find(c.text)
        if (listMatch != null) {
            val day = listMatch.groupValues[1]
            val scope = when {
                c.text.contains("все задачи") -> "all"
                day == "сегодня" -> "today"
                day == "завтра" -> "tomorrow"
                else -> "pending"
            }
            return c.command("task.list", mapOf("scope" to Slot.Text(scope)))
        }
        reschedule.find(c.text)?.let { match ->
            val selector = match.groupValues[1].trim()
            val moment = c.moment(match.groupValues[2].trim())
                ?: return c.clarify("На когда перенести задачу?", "дата")
            val slots = mutableMapOf<String, Slot>("dueAtMillis" to Slot.Number(moment.millis))
            if (selector.isNotEmpty()) slots["selector"] = Slot.Text(selector)
            return c.command("task.reschedule", slots)
        }
        delete.find(c.text)?.let { match ->
            val selector = match.groupValues[1].trim()
            val slots = if (selector.isEmpty()) emptyMap() else mapOf("selector" to Slot.Text(selector))
            return c.command("task.delete", slots)
        }
        return null
    }
}
