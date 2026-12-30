package net.jarvis.agent.nlu

/**
 * Команды управления самим агентом (spec-commands §20) и экспорт данных.
 * «Делай» и «Не делай» разбираются раньше как ответы на подтверждение.
 */
internal object AgentCommands {

    private val capabilities = Regex(
        "^(?:что ты умеешь|что умеешь|что ты можешь|какие команды ты знаешь)" +
            "(?:\\s+в разделе\\s+(.+))?$",
    )
    private val repeat = Regex("^(?:повтори|повтори последний ответ|скажи еще раз|скажи еще|еще раз)$")
    private val louder = Regex("^(?:громче|говори громче)$")
    private val quieter = Regex("^(?:тише|говори тише)$")
    private val stopListening = Regex("^(?:перестань слушать|хватит слушать|не слушай)$")
    private val plan = Regex(
        "^(?:покажи что ты собираешься сделать|что ты собираешься сделать|" +
            "покажи что собираешься сделать|что собираешься сделать)$",
    )
    private val why = Regex("^(?:почему ты так решил|почему так решил|почему ты это сделал)$")
    private val correction = Regex("^исправь:?\\s+не\\s+(\\S+)\\s+а\\s+(\\S+)$")
    private val export = Regex(
        "^(?:экспортируй мои данные|сделай экспорт данных|выгрузи мои данные|экспорт данных)$",
    )

    fun match(c: Ctx): ParseResult? {
        capabilities.find(c.text)?.let { match ->
            val category = match.groupValues[1].trim()
            val slots = if (category.isEmpty()) emptyMap() else mapOf("category" to Slot.Text(category))
            return c.command("agent.capabilities", slots)
        }
        if (repeat.matches(c.text)) return c.command("agent.repeat")
        if (louder.matches(c.text)) {
            return c.command("agent.tts_volume", mapOf("delta" to Slot.Number(10L)))
        }
        if (quieter.matches(c.text)) {
            return c.command("agent.tts_volume", mapOf("delta" to Slot.Number(-10L)))
        }
        if (stopListening.matches(c.text)) return c.command("agent.stop_listening")
        if (plan.matches(c.text)) return c.command("agent.plan")
        if (why.matches(c.text)) return c.command("agent.why")
        correction.find(c.text)?.let { match ->
            return ParseResult.Correction(match.groupValues[1], match.groupValues[2], c.confidence)
        }
        if (export.matches(c.text)) return c.command("data.export")
        return null
    }
}
