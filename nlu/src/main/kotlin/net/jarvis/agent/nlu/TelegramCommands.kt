package net.jarvis.agent.nlu

/**
 * Команды Telegram этапа 2 (spec-commands §3 и §19).
 *
 * Группа стоит до системных команд: «Прочитай последние сообщения в Telegram» —
 * это Telegram, а не уведомления. Чужие мессенджеры и то, что отложено на этап 3
 * (файлы, голосовые сообщения, каналы), разбирает Stage3Commands: агент не
 * отправляет сообщение в чат с таким именем.
 */
internal object TelegramCommands {

    private const val TG = "(?:телеграм[а-я]*|тг|telegram)"

    private val otherMessenger = Regex("(?<![а-яa-z])(?:whatsapp|ватсап[а-я]*|вацап[а-я]*|вотсап[а-я]*)(?![а-яa-z])")
    private val stage3Target = Regex("(?<![а-яa-z])(?:голосовое|файл[а-я]*|канал[а-я]*)(?![а-яa-z])")
    private val inTelegram = Regex("\\s+в\\s+" + TG + "$")
    private val onlyTelegram = Regex("^в\\s+" + TG + "$")

    private val sendWithWord = Regex(
        "^(?:отправь|напиши)\\s+сообщение\\s+(?:в\\s+" + TG + "\\s+)?(.+?)(?:\\s*:\\s*(.*))?$",
    )
    private val sendToTelegram = Regex("^(?:отправь|напиши)\\s+в\\s+" + TG + "\\s+(.+?)(?:\\s*:\\s*(.*))?$")
    private val writeToTelegram = Regex("^напиши\\s+(.+?)\\s+в\\s+" + TG + "(?:\\s*:\\s*(.*))?$")

    private val replyHead = Regex("^ответь\\s+на\\s+(?:последнее\\s+)?сообщение(.*)$")
    private val replyInChat = Regex("^в\\s+чате(?:\\s+(.*))?$")
    private val replyInTelegram = Regex("^в\\s+" + TG + "(?![а-яa-z])(.*)$")

    private val readTelegram = Regex(
        "^(?:прочитай|прочитать|покажи)\\s+(?:последние\\s+|новые\\s+)?(?:(\\d+)\\s+)?" +
            "сообщени[яеий]\\s+в\\s+" + TG + "(?:\\s+в\\s+чате\\s+(.+))?$",
    )
    private val readChat = Regex(
        "^(?:прочитай|прочитать|покажи)\\s+(?:последние\\s+|новые\\s+)?(?:(\\d+)\\s+)?" +
            "сообщени[яеий]\\s+в\\s+чате(?:\\s+(.+))?$",
    )

    private val from = Regex("^что\\s+(?:мне\\s+)?(?:написал|написала|написали|пишет|пишут)(?:\\s+(.+))?$")

    private val forward = Regex(
        "^перешли\\s+(?:последнее\\s+)?сообщение\\s+из\\s+чата\\s+(.+?)\\s+в\\s+(?:чат\\s+)?(.+)$",
    )

    private val delete = Regex(
        "^(?:удали|убери|сотри)\\s+последнее\\s+сообщение" +
            "(?:\\s+в\\s+чате(?:\\s+(.+?))?)?(?:\\s+в\\s+" + TG + ")?$",
    )

    private val markRead = Regex(
        "^отметь\\s+(?:(?:последнее\\s+)?сообщени[яеий]\\s+)?прочитанн(?:ым|ыми|ое|ой|ые)" +
            "(?:\\s+в\\s+чате(?:\\s+(.+?))?)?(?:\\s+в\\s+" + TG + ")?$",
    )

    private val pin = Regex("^закрепи\\s+чат(?:\\s+(.+?))?(?:\\s+в\\s+" + TG + ")?$")

    private val search = Regex(
        "^(?:найди|поищи)\\s+в\\s+" + TG + "\\s+(?:(?:переписку|сообщени[яеий]|чат)\\s+)?про\\s+" +
            "(.+?)(?:\\s+в\\s+чате\\s+(.+))?$",
    )

    private val revoke = Regex("^отзови\\s+сеанс(?:\\s+" + TG + ")?$")

    fun match(c: Ctx): ParseResult? {
        if (otherMessenger.containsMatchIn(c.text)) return null
        return matchSend(c)
            ?: matchReply(c)
            ?: matchRead(c)
            ?: matchFrom(c)
            ?: matchForward(c)
            ?: matchDelete(c)
            ?: matchMarkRead(c)
            ?: matchPin(c)
            ?: matchSearch(c)
            ?: matchRevoke(c)
    }

    private fun matchSend(c: Ctx): ParseResult? {
        val match = sendWithWord.find(c.text) ?: sendToTelegram.find(c.text) ?: writeToTelegram.find(c.text) ?: return null
        val chat = clean(match.groupValues[1])
        val text = match.groupValues[2].trim()
        if (stage3Target.containsMatchIn(chat)) return null
        if (chat.isEmpty()) return c.clarify("Кому отправить сообщение в Telegram?", "чат")
        if (text.isEmpty()) return c.clarify("Что отправить в Telegram?", "текст")
        return c.command("telegram.send", mapOf("chat" to Slot.Text(chat), "text" to Slot.Text(text)))
    }

    private fun matchReply(c: Ctx): ParseResult? {
        val tail = replyHead.find(c.text)?.groupValues?.get(1)?.trim() ?: return null
        var rest = tail
        var chat: String? = null
        val inChat = replyInChat.find(rest)
        val inTg = if (inChat == null) replyInTelegram.find(rest) else null
        when {
            inChat != null -> {
                val parts = splitColon(inChat.groupValues[1].trim())
                chat = clean(parts.first).ifEmpty { null }
                rest = parts.second
            }
            inTg != null -> rest = splitColon(inTg.groupValues[1].trim()).second
            rest.startsWith(":") -> rest = rest.removePrefix(":").trim()
            rest.isNotEmpty() -> return null
        }
        if (rest.isEmpty()) return c.clarify("Что ответить в Telegram?", "текст")
        val slots = mutableMapOf<String, Slot>("text" to Slot.Text(rest))
        if (chat != null) slots["chat"] = Slot.Text(chat)
        return c.command("telegram.reply", slots)
    }

    private fun matchRead(c: Ctx): ParseResult? {
        val text = Numbers.wordsToDigits(c.text)
        val match = readTelegram.find(text) ?: readChat.find(text) ?: return null
        val slots = mutableMapOf<String, Slot>()
        val limit = match.groupValues[1].toLongOrNull()
        if (limit != null) slots["limit"] = Slot.Number(limit)
        val chat = clean(match.groupValues[2])
        if (chat.isNotEmpty()) slots["chat"] = Slot.Text(chat)
        return c.command("telegram.read", slots)
    }

    private fun matchFrom(c: Ctx): ParseResult? {
        val match = from.find(c.text) ?: return null
        val sender = clean(match.groupValues[1].trim())
        if (sender.contains("экран") || sender.contains("уведомлен")) return null
        if (sender.isEmpty() || onlyTelegram.matches(sender)) {
            return c.clarify("От кого ждать сообщений в Telegram?", "контакт")
        }
        return c.command("telegram.from", mapOf("sender" to Slot.Text(sender)))
    }

    private fun matchForward(c: Ctx): ParseResult? {
        val match = forward.find(c.text) ?: return null
        val fromChat = clean(match.groupValues[1])
        val toChat = clean(match.groupValues[2])
        if (fromChat.isEmpty() || toChat.isEmpty()) {
            return c.clarify("Из какого чата и в какой переслать?", "чат")
        }
        return c.command(
            "telegram.forward",
            mapOf("fromChat" to Slot.Text(fromChat), "toChat" to Slot.Text(toChat)),
        )
    }

    private fun matchDelete(c: Ctx): ParseResult? {
        val match = delete.find(c.text) ?: return null
        val slots = mutableMapOf<String, Slot>()
        val chat = clean(match.groupValues[1])
        if (chat.isNotEmpty()) slots["chat"] = Slot.Text(chat)
        return c.command("telegram.delete", slots)
    }

    private fun matchMarkRead(c: Ctx): ParseResult? {
        val match = markRead.find(c.text) ?: return null
        val slots = mutableMapOf<String, Slot>()
        val chat = clean(match.groupValues[1])
        if (chat.isNotEmpty()) slots["chat"] = Slot.Text(chat)
        return c.command("telegram.mark_read", slots)
    }

    private fun matchPin(c: Ctx): ParseResult? {
        val match = pin.find(c.text) ?: return null
        val slots = mutableMapOf<String, Slot>()
        val chat = clean(match.groupValues[1])
        if (chat.isNotEmpty()) slots["chat"] = Slot.Text(chat)
        return c.command("telegram.pin", slots)
    }

    private fun matchSearch(c: Ctx): ParseResult? {
        val match = search.find(c.text) ?: return null
        val query = match.groupValues[1].trim()
        if (query.isEmpty()) return c.clarify("Что искать в Telegram?", "запрос")
        val slots = mutableMapOf<String, Slot>("query" to Slot.Text(query))
        val chat = clean(match.groupValues[2])
        if (chat.isNotEmpty()) slots["chat"] = Slot.Text(chat)
        return c.command("telegram.search", slots)
    }

    private fun matchRevoke(c: Ctx): ParseResult? =
        if (revoke.matches(c.text)) c.command("telegram.revoke_session") else null

    /** «мама в телеграме» → «мама»: упоминание мессенджера в имени чата не нужно. */
    private fun clean(raw: String): String = raw.replace(inTelegram, "").trim()

    private fun splitColon(text: String): Pair<String, String> {
        val index = text.indexOf(':')
        if (index < 0) return text.trim() to ""
        return text.substring(0, index).trim() to text.substring(index + 1).trim()
    }
}
