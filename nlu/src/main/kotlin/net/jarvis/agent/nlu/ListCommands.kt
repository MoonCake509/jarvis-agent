package net.jarvis.agent.nlu

/** Списки: добавить пункт, показать, очистить, создать (spec-commands §11). */
internal object ListCommands {

    private val addTo = Regex("^(?:добавь|запиши|внеси|положи)\\s+в\\s+список\\s+(\\S+)\\s+(.+)$")
    private val addInto = Regex("^(?:добавь|запиши|внеси|положи)\\s+(.+?)\\s+в\\s+список\\s+(\\S+)$")
    private val show = Regex("^(?:покажи|выведи|открой|что в|какой)\\s+список\\s+(\\S+)$")
    private val showBare = Regex("^список\\s+(\\S+)$")
    private val clear = Regex("^(?:очисти|удали|сотри|сбрось)\\s+список\\s+(\\S+)$")
    private val create = Regex("^(?:создай|заведи|сделай|новый)\\s+список\\s+(.+)$")

    /** «Список напоминаний» и «список таймеров» — это не пользовательские списки, а их показ. */
    private val reservedNames = setOf("напоминаний", "напоминания", "таймеров", "таймеры")

    fun match(c: Ctx): ParseResult? {
        addTo.find(c.text)?.let { match ->
            return c.command(
                "list.add",
                mapOf(
                    "listName" to Slot.Text(ListNames.canonical(match.groupValues[1])),
                    "text" to Slot.Text(match.groupValues[2].trim()),
                ),
            )
        }
        addInto.find(c.text)?.let { match ->
            return c.command(
                "list.add",
                mapOf(
                    "listName" to Slot.Text(ListNames.canonical(match.groupValues[2])),
                    "text" to Slot.Text(match.groupValues[1].trim()),
                ),
            )
        }
        val showMatch = show.find(c.text) ?: showBare.find(c.text)
        if (showMatch != null && showMatch.groupValues[1] !in reservedNames) {
            return c.command("list.show", mapOf("listName" to Slot.Text(ListNames.canonical(showMatch.groupValues[1]))))
        }
        clear.find(c.text)?.let { match ->
            return c.command("list.clear", mapOf("listName" to Slot.Text(ListNames.canonical(match.groupValues[1]))))
        }
        create.find(c.text)?.let { match ->
            val name = ListNames.canonical(match.groupValues[1])
            if (name.isEmpty()) return c.clarify("Как назвать список?", "list.create", emptyMap(), "название")
            return c.command("list.create", mapOf("listName" to Slot.Text(name)))
        }
        return null
    }
}
