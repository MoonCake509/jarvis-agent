package net.jarvis.agent.nlu

/** Заметки: показать, дополнить, найти (spec-commands §11). */
internal object NoteExtraCommands {

    private val list = Regex(
        "^(?:(?:покажи|выведи|какие|все)\\s+(?:мне\\s+)?)?заметки" +
            "(?:\\s+за\\s+(неделю|сегодня|день))?$",
    )
    private val append = Regex("^(?:дополни|допиши)\\s+заметк(?:у|а|е):?(?:\\s+(.*))?$")
    private val search = Regex("^(?:найди|поищи|покажи)\\s+заметк(?:у|и)\\s+про\\s+(.+)$")

    fun match(c: Ctx): ParseResult? {
        list.find(c.text)?.let { match ->
            val period = when (match.groupValues[1]) {
                "неделю" -> "week"
                "сегодня", "день" -> "today"
                else -> "all"
            }
            return c.command("note.list", mapOf("period" to Slot.Text(period)))
        }
        append.find(c.text)?.let { match ->
            val tail = match.groupValues[1].trim()
            if (tail.isEmpty()) return c.clarify("Чем дополнить заметку?", "текст")
            val slots = mutableMapOf<String, Slot>()
            val colon = tail.indexOf(':')
            if (colon >= 0) {
                val head = tail.substring(0, colon).trim().removePrefix("про ").trim()
                val body = tail.substring(colon + 1).trim()
                if (body.isEmpty()) return c.clarify("Чем дополнить заметку?", "текст")
                if (head.isNotEmpty()) slots["selector"] = Slot.Text(head)
                slots["text"] = Slot.Text(body)
                return c.command("note.append", slots)
            }
            val tokens = tail.split(" ").filter { it.isNotBlank() }
            if (tokens.size >= 3 && tokens[0] == "про") {
                slots["selector"] = Slot.Text(tokens[1])
                slots["text"] = Slot.Text(tokens.drop(2).joinToString(" "))
                return c.command("note.append", slots)
            }
            slots["text"] = Slot.Text(tail.removePrefix("что ").trim())
            return c.command("note.append", slots)
        }
        search.find(c.text)?.let { match ->
            val query = match.groupValues[1].trim()
            if (query.isEmpty()) return c.clarify("Что искать в заметках?", "запрос")
            return c.command("note.search", mapOf("query" to Slot.Text(query)))
        }
        return null
    }
}
