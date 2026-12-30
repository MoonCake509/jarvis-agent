package net.jarvis.agent.nlu

/**
 * Команды доступности блока 2: что на экране, текст с экрана, блокировка,
 * скриншот переписки, запись экрана, закрытие и переключение приложений.
 */
internal object ScreenCommands {

    private val describe = Regex("^что\\s+(?:сейчас\\s+)?на\\s+экране$")
    private val readText = Regex(
        "^(?:прочитай|прочитать)\\s+(?:текст\\s+с\\s+экрана|что\\s+написано\\s+на\\s+экране|" +
            "весь\\s+текст\\s+с\\s+экрана)$",
    )
    private val lock = Regex("^(?:заблокируй\\s+(?:экран|телефон)|включи\\s+блокировку(?:\\s+экрана|\\s+телефона)?)$")
    private val chatShot = Regex("^(?:сделай|сними|сохрани)\\s+скриншот\\s+переписки(?:\\s+с\\s+(.+))?$")
    private val recordStart = Regex("^(?:начни|начинай|запиши)\\s+запись\\s+экрана$")
    private val recordStop = Regex("^(?:останови|прекрати|выключи|закончи)\\s+запись\\s+экрана$")
    private val closeApp = Regex("^(?:закрой|закрыть)\\s+приложение\\s+(.+)$")
    private val previousApp = Regex("^(?:(?:переключись|вернись|перейди)\\s+на\\s+)?предыдущее\\s+приложение$")

    fun match(c: Ctx): ParseResult? {
        if (describe.matches(c.text)) return c.command("screen.describe")
        if (readText.matches(c.text)) return c.command("screen.read_text")
        if (lock.matches(c.text)) return c.command("screen.lock")
        chatShot.find(c.text)?.let { match ->
            val contact = match.groupValues[1].trim()
            if (contact.isEmpty()) return c.clarify("С кем переписка?", "контакт")
            return c.command("screen.chat_screenshot", mapOf("contact" to Slot.Text(contact)))
        }
        if (recordStart.matches(c.text)) return c.command("screen.record_start")
        if (recordStop.matches(c.text)) return c.command("screen.record_stop")
        closeApp.find(c.text)?.let { match ->
            val name = match.groupValues[1].trim()
            if (name.isEmpty()) return c.clarify("Какое приложение закрыть?", "приложение")
            return c.command("app.close", mapOf("name" to Slot.Text(name)))
        }
        if (previousApp.matches(c.text)) return c.command("app.previous")
        return null
    }
}
