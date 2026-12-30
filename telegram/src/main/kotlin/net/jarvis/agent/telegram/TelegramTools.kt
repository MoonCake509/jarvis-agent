package net.jarvis.agent.telegram

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec

private const val MAX_SPOKEN_CHARS = 900
private const val DEFAULT_LIMIT = 5L

/** Что читать вслух: отправитель и текст, с ограничением по длине. */
internal fun spoken(messages: List<TelegramMessage>): String {
    val builder = StringBuilder()
    for (message in messages) {
        val line = message.sender + ": " + message.text
        if (builder.length + line.length > MAX_SPOKEN_CHARS) break
        if (builder.isNotEmpty()) builder.append(". ")
        builder.append(line)
    }
    return builder.toString()
}

internal fun <T> TelegramResult<T>.toToolResult(ok: (T) -> ToolResult): ToolResult = when (this) {
    is TelegramResult.Ok -> ok(value)
    TelegramResult.NotConnected -> ToolResult(
        ok = false,
        message = "Telegram не подключён: сеанс не авторизован на телефоне.",
        failure = "not_connected",
    )
    is TelegramResult.NotFound -> ToolResult(
        ok = false,
        message = "Не нашёл в Telegram: " + what + ".",
        failure = "not_found",
    )
    is TelegramResult.Failed -> ToolResult(
        ok = false,
        message = "Telegram: " + reason,
        failure = "failed",
    )
}

/** Ответ без сеанса: без уточняющих вопросов и без выдумывания (ADR-036). */
private fun notConnected(): ToolResult = ToolResult(
    ok = false,
    message = "Telegram не подключён: сеанс не авторизован на телефоне.",
    failure = "not_connected",
)

private fun chatSuffix(args: Args): String {
    val chat = args.text("chat")?.trim()
    return if (chat.isNullOrEmpty()) "" else " в чате «" + chat + "»"
}

private fun limitOf(args: Args): Int = (args.number("limit") ?: DEFAULT_LIMIT).toInt().coerceIn(1, 20)

/** «Прочитай последние сообщения в Telegram»: чтение, уровень 0. */
class TelegramReadTool(private val client: TelegramClient) : Tool {

    private var last: List<TelegramMessage> = emptyList()

    override val spec = ToolSpec(
        id = "telegram.read",
        title = "последние сообщения в Telegram",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("chat", ArgType.TEXT, required = false),
            ArgField("limit", ArgType.NUMBER, required = false),
        ),
        level = { _, _ -> 0 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "последние сообщения в Telegram" + chatSuffix(args)

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        return client.recentMessages(args.text("chat"), limitOf(args)).toToolResult { messages ->
            last = messages
            if (messages.isEmpty()) {
                ToolResult(ok = true, message = "В Telegram новых сообщений нет.")
            } else {
                ToolResult(
                    ok = true,
                    message = "В Telegram: " + spoken(messages) + ".",
                    data = mapOf("count" to messages.size.toString()),
                )
            }
        }
    }

    /** Сообщения прочитаны из клиента; чтение не отмечает их прочитанными. */
    override suspend fun verify(args: Args): Boolean = client.connected() && last.isNotEmpty()
}

/** «Что написала мама»: чтение, уровень 0. */
class TelegramFromTool(private val client: TelegramClient) : Tool {

    private var last: List<TelegramMessage> = emptyList()

    override val spec = ToolSpec(
        id = "telegram.from",
        title = "что написал контакт в Telegram",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("sender", ArgType.TEXT),
            ArgField("limit", ArgType.NUMBER, required = false),
        ),
        level = { _, _ -> 0 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "что написал(а) " + (args.text("sender") ?: "") + " в Telegram"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val sender = args.text("sender")?.trim().orEmpty()
        if (sender.isEmpty()) {
            return ToolResult(ok = false, message = "Не понял, от кого ждать сообщений.", failure = "no_sender")
        }
        return client.messagesFrom(sender, limitOf(args)).toToolResult { messages ->
            last = messages
            if (messages.isEmpty()) {
                ToolResult(ok = true, message = "От «" + sender + "» новых сообщений в Telegram нет.")
            } else {
                ToolResult(
                    ok = true,
                    message = sender + " написал(а): " + spoken(messages) + ".",
                    data = mapOf("count" to messages.size.toString()),
                )
            }
        }
    }

    override suspend fun verify(args: Args): Boolean = client.connected() && last.isNotEmpty()
}

/** «Отправь сообщение Елене: буду в 8»: внешнее действие, уровень 3. */
class TelegramSendTool(private val client: TelegramClient) : Tool {

    override val spec = ToolSpec(
        id = "telegram.send",
        title = "отправить сообщение в Telegram",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("chat", ArgType.TEXT),
            ArgField("text", ArgType.TEXT),
        ),
        level = { _, _ -> 3 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String =
        "отправить в Telegram «" + (args.text("chat") ?: "") + "» сообщение: " + (args.text("text") ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val chat = args.text("chat")?.trim().orEmpty()
        val text = args.text("text")?.trim().orEmpty()
        if (chat.isEmpty() || text.isEmpty()) {
            return ToolResult(ok = false, message = "Не понял, кому и что отправить.", failure = "no_args")
        }
        return client.send(chat, text).toToolResult { message ->
            ToolResult(
                ok = true,
                message = "Отправил в Telegram «" + message.chatTitle + "»: " + message.text + ".",
                data = mapOf("chat" to message.chatTitle, "messageId" to message.id.toString()),
            )
        }
    }

    /** Проверяем по данным: последнее сообщение в чате — наше и с тем же текстом. */
    override suspend fun verify(args: Args): Boolean {
        val chat = args.text("chat") ?: return false
        val text = args.text("text") ?: return false
        val last = client.lastMessage(chat) as? TelegramResult.Ok ?: return false
        return last.value.outgoing && last.value.text == text
    }
}

/** «Ответь на последнее сообщение в Telegram»: внешнее действие, уровень 3. */
class TelegramReplyTool(private val client: TelegramClient) : Tool {

    override val spec = ToolSpec(
        id = "telegram.reply",
        title = "ответить на последнее сообщение в Telegram",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("chat", ArgType.TEXT, required = false),
            ArgField("text", ArgType.TEXT),
        ),
        level = { _, _ -> 3 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String =
        "ответить в Telegram на последнее сообщение" + chatSuffix(args) + ": " + (args.text("text") ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val text = args.text("text")?.trim().orEmpty()
        if (text.isEmpty()) {
            return ToolResult(ok = false, message = "Не понял, что ответить.", failure = "no_text")
        }
        return client.reply(args.text("chat"), text).toToolResult { message ->
            ToolResult(
                ok = true,
                message = "Ответил в Telegram «" + message.chatTitle + "»: " + message.text + ".",
                data = mapOf("chat" to message.chatTitle),
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val text = args.text("text") ?: return false
        val last = client.lastMessage(args.text("chat")) as? TelegramResult.Ok ?: return false
        return last.value.outgoing && last.value.text == text
    }
}

/** «Перешли сообщение из чата Х в чат Y»: внешнее действие, уровень 3. */
class TelegramForwardTool(private val client: TelegramClient) : Tool {

    override val spec = ToolSpec(
        id = "telegram.forward",
        title = "переслать сообщение в Telegram",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("fromChat", ArgType.TEXT),
            ArgField("toChat", ArgType.TEXT),
        ),
        level = { _, _ -> 3 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String =
        "переслать последнее сообщение из чата «" + (args.text("fromChat") ?: "") +
            "» в чат «" + (args.text("toChat") ?: "") + "»"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val from = args.text("fromChat")?.trim().orEmpty()
        val to = args.text("toChat")?.trim().orEmpty()
        if (from.isEmpty() || to.isEmpty()) {
            return ToolResult(ok = false, message = "Не понял, откуда и куда переслать.", failure = "no_args")
        }
        return client.forward(from, to).toToolResult { message ->
            ToolResult(
                ok = true,
                message = "Переслал сообщение в чат «" + message.chatTitle + "».",
                data = mapOf("chat" to message.chatTitle),
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val to = args.text("toChat") ?: return false
        val last = client.lastMessage(to) as? TelegramResult.Ok ?: return false
        return last.value.outgoing
    }
}

/** «Удали последнее сообщение в чате»: необратимое действие, уровень 3. */
class TelegramDeleteTool(private val client: TelegramClient) : Tool {

    private var deletedId: Long = -1L

    override val spec = ToolSpec(
        id = "telegram.delete",
        title = "удалить последнее сообщение в Telegram",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(ArgField("chat", ArgType.TEXT, required = false)),
        level = { _, _ -> 3 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "удалить последнее сообщение в Telegram" + chatSuffix(args)

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        return client.deleteLast(args.text("chat")).toToolResult { message ->
            deletedId = message.id
            ToolResult(
                ok = true,
                message = "Удалил последнее сообщение в чате «" + message.chatTitle + "».",
                data = mapOf("messageId" to message.id.toString()),
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        if (deletedId < 0L) return false
        val last = client.lastMessage(args.text("chat")) as? TelegramResult.Ok ?: return true
        return last.value.id != deletedId
    }
}

/** «Отметь сообщение прочитанным»: собеседник увидит прочтение, уровень 3. */
class TelegramMarkReadTool(private val client: TelegramClient) : Tool {

    override val spec = ToolSpec(
        id = "telegram.mark_read",
        title = "отметить сообщения прочитанными в Telegram",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(ArgField("chat", ArgType.TEXT, required = false)),
        level = { _, _ -> 3 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String =
        "отметить сообщения прочитанными в Telegram" + chatSuffix(args) + " — собеседник увидит прочтение"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        return client.markRead(args.text("chat")).toToolResult { count ->
            ToolResult(
                ok = true,
                message = "Отметил прочитанными сообщений: " + count + ".",
                data = mapOf("count" to count.toString()),
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        if (!client.connected()) return false
        val chat = args.text("chat") ?: return true
        val found = client.chat(chat) as? TelegramResult.Ok ?: return false
        return found.value.unreadCount == 0
    }
}

/** «Закрепи чат»: локальное обратимое действие, уровень 1. */
class TelegramPinTool(private val client: TelegramClient) : Tool {

    override val spec = ToolSpec(
        id = "telegram.pin",
        title = "закрепить чат в Telegram",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(ArgField("chat", ArgType.TEXT, required = false)),
        level = { _, _ -> 1 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "закрепить чат в Telegram" + chatSuffix(args)

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        return client.pin(args.text("chat")).toToolResult { chat ->
            ToolResult(ok = true, message = "Закрепил чат «" + chat.title + "».", data = mapOf("chat" to chat.title))
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val chat = args.text("chat") ?: return client.connected()
        val found = client.chat(chat) as? TelegramResult.Ok ?: return false
        return found.value.pinned
    }
}

/** «Найди в Telegram переписку про отпуск»: чтение, уровень 0. */
class TelegramSearchTool(private val client: TelegramClient) : Tool {

    private var last: List<TelegramMessage> = emptyList()

    override val spec = ToolSpec(
        id = "telegram.search",
        title = "поиск по переписке в Telegram",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("query", ArgType.TEXT),
            ArgField("chat", ArgType.TEXT, required = false),
        ),
        level = { _, _ -> 0 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "найти в Telegram переписку про «" + (args.text("query") ?: "") + "»"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val query = args.text("query")?.trim().orEmpty()
        if (query.isEmpty()) {
            return ToolResult(ok = false, message = "Не понял, что искать.", failure = "no_query")
        }
        return client.search(query, args.text("chat")).toToolResult { messages ->
            last = messages
            if (messages.isEmpty()) {
                ToolResult(ok = true, message = "В Telegram по запросу «" + query + "» ничего не нашёл.")
            } else {
                ToolResult(
                    ok = true,
                    message = "Нашёл в Telegram: " + spoken(messages) + ".",
                    data = mapOf("count" to messages.size.toString()),
                )
            }
        }
    }

    override suspend fun verify(args: Args): Boolean = client.connected() && last.isNotEmpty()
}

/** «Отзови сеанс Telegram»: агент теряет доступ к аккаунту, уровень 3. */
class TelegramRevokeSessionTool(private val client: TelegramClient) : Tool {

    override val spec = ToolSpec(
        id = "telegram.revoke_session",
        title = "отозвать сеанс Telegram",
        category = ToolCategory.SECURITY,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 3 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "отозвать сеанс Telegram: агент потеряет доступ к аккаунту"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        return client.revokeSession().toToolResult { answer ->
            ToolResult(ok = true, message = answer)
        }
    }

    /** Сеанс отозван — клиент больше не подключён. */
    override suspend fun verify(args: Args): Boolean = !client.connected()
}

/** «Отправь файл в чат Мама»: внешнее действие, уровень 3 (этап 3, §18). */
class TelegramSendFileTool(private val client: TelegramClient) : Tool {

    private var sentTitle: String = ""
    private var sentText: String = ""

    override val spec = ToolSpec(
        id = "telegram.send_file",
        title = "отправить файл в Telegram",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("chat", ArgType.TEXT, required = false),
            ArgField("name", ArgType.TEXT, required = false),
        ),
        level = { _, _ -> 3 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val name = args.text("name")?.trim().orEmpty()
        val file = if (name.isEmpty()) "файл" else "файл «" + name + "»"
        return "отправить " + file + " в Telegram" + chatSuffix(args)
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        sentTitle = ""
        sentText = ""
        if (!client.connected()) return notConnected()
        val chat = args.text("chat")?.trim()?.takeIf { it.isNotEmpty() }
        val name = args.text("name")?.trim()?.takeIf { it.isNotEmpty() }
        return client.sendFile(chat, name).toToolResult { message ->
            sentTitle = message.chatTitle
            sentText = message.text
            ToolResult(
                ok = true,
                message = "Отправил файл в Telegram «" + message.chatTitle + "»: " + message.text + ".",
                data = mapOf("chat" to message.chatTitle, "messageId" to message.id.toString()),
            )
        }
    }

    /** Проверяем по данным: последнее сообщение в чате — наше и с тем же файлом. */
    override suspend fun verify(args: Args): Boolean {
        if (!client.connected() || sentText.isEmpty()) return false
        val last = client.lastMessage(sentTitle) as? TelegramResult.Ok ?: return false
        return last.value.outgoing && last.value.text == sentText
    }
}

/** «Отправь сообщение в канал Новости: привет»: публикация, уровень 3 (этап 3, §3). */
class TelegramSendChannelTool(private val client: TelegramClient) : Tool {

    private var postedTitle: String = ""
    private var postedText: String = ""

    override val spec = ToolSpec(
        id = "telegram.send_channel",
        title = "опубликовать сообщение в канале Telegram",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("channel", ArgType.TEXT, required = false),
            ArgField("text", ArgType.TEXT, required = false),
        ),
        level = { _, _ -> 3 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val channel = args.text("channel")?.trim().orEmpty()
        val where = if (channel.isEmpty()) "в канал Telegram" else "в канал Telegram «" + channel + "»"
        val text = args.text("text")?.trim().orEmpty()
        return if (text.isEmpty()) "опубликовать сообщение " + where else "опубликовать " + where + ": " + text
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        postedTitle = ""
        postedText = ""
        if (!client.connected()) return notConnected()
        val channel = args.text("channel")?.trim()?.takeIf { it.isNotEmpty() }
        val text = args.text("text")?.trim()?.takeIf { it.isNotEmpty() }
        return client.sendToChannel(channel, text).toToolResult { message ->
            postedTitle = message.chatTitle
            postedText = message.text
            ToolResult(
                ok = true,
                message = "Опубликовал в канале Telegram «" + message.chatTitle + "»: " + message.text + ".",
                data = mapOf("channel" to message.chatTitle, "messageId" to message.id.toString()),
            )
        }
    }

    /** Проверяем по данным: последнее сообщение в канале — наше и с тем же текстом. */
    override suspend fun verify(args: Args): Boolean {
        if (!client.connected() || postedText.isEmpty()) return false
        val last = client.lastMessage(postedTitle) as? TelegramResult.Ok ?: return false
        return last.value.outgoing && last.value.text == postedText
    }
}
