package net.jarvis.agent.nlu

/**
 * Команды этапа 2 вне Telegram и модели: SMS (§2), часовой пояс и банкоматы (§16),
 * подключённые устройства и «Забудь это» (§19).
 */
internal object Stage2Commands {

    private val sms = Regex("^отправь\\s+(?:sms|смс|эсэмэс|эсэмэску)(?:\\s+(.+?))?(?:\\s*:\\s*(.*))?$")

    private val timeZone = Regex(
        "^(?:(?:покажи|какой|какая)\\s+)?часовой\\s+пояс(?:\\s+города)?(?:\\s+в)?(?:\\s+(.+))?$",
    )

    private val atm = Regex(
        "^(?:где|покажи|найди)\\s+(?:ближайш(?:ий|ие|ую)\\s+)?(?:(\\d+)\\s+)?банкомат(?:ы|ов|а)?(?:\\s+рядом)?$",
    )

    private val devices = Regex("^(?:покажи|какие|выведи)\\s+(?:все\\s+)?подключенные\\s+устройства$")

    private val forget = Regex("^забудь\\s+(?:это|последнюю\\s+фразу)(?:\\s+из\\s+журнала)?$")

    fun match(c: Ctx): ParseResult? =
        matchSms(c) ?: matchTimeZone(c) ?: matchAtm(c) ?: matchDevices(c) ?: matchForget(c)

    private fun matchSms(c: Ctx): ParseResult? {
        val match = sms.find(c.text) ?: return null
        val name = match.groupValues[1].trim()
        val text = match.groupValues[2].trim()
        if (name.isEmpty()) return c.clarify("Кому отправить SMS?", "контакт")
        if (text.isEmpty()) return c.clarify("Что отправить в SMS?", "текст")
        return c.command(
            "sms.send",
            mapOf(
                "name" to Slot.Text(name),
                "nameKey" to Slot.Text(Names.canonical(name)),
                "text" to Slot.Text(text),
            ),
        )
    }

    private fun matchTimeZone(c: Ctx): ParseResult? {
        val match = timeZone.find(c.text) ?: return null
        val city = match.groupValues[1].trim().removePrefix("городе ").trim()
        if (city.isEmpty()) return c.clarify("Часовой пояс какого города?", "город")
        return c.command("time.zone", mapOf("city" to citySlot(city)))
    }

    private fun matchAtm(c: Ctx): ParseResult? {
        val match = atm.find(c.text) ?: return null
        val limit = match.groupValues[1].toLongOrNull()
        val slots = if (limit == null) emptyMap() else mapOf("limit" to Slot.Number(limit))
        return c.command("places.atm", slots)
    }

    private fun matchDevices(c: Ctx): ParseResult? =
        if (devices.matches(c.text)) c.command("device.connected") else null

    private fun matchForget(c: Ctx): ParseResult? =
        if (forget.matches(c.text)) c.command("agent.forget") else null

    private fun citySlot(raw: String): Slot.Text =
        Slot.Text(Cities.nominative(raw).replaceFirstChar { it.uppercase() })
}
