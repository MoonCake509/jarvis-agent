package net.jarvis.agent.telegram

/** Вид чата Telegram. */
enum class ChatKind { PRIVATE, GROUP, CHANNEL, UNKNOWN }

data class TelegramChat(
    val id: Long,
    val title: String,
    val kind: ChatKind = ChatKind.UNKNOWN,
    val unreadCount: Int = 0,
    val pinned: Boolean = false,
)

data class TelegramMessage(
    val id: Long,
    val chatId: Long,
    val chatTitle: String,
    val sender: String,
    val text: String,
    val dateMillis: Long,
    val outgoing: Boolean = false,
)

sealed class TelegramResult<out T> {
    data class Ok<T>(val value: T) : TelegramResult<T>()
    object NotConnected : TelegramResult<Nothing>()
    data class NotFound(val what: String) : TelegramResult<Nothing>()
    data class Failed(val reason: String) : TelegramResult<Nothing>()
}

/**
 * Клиент Telegram на телефоне (TDLib, ADR-008/ADR-036). Сеанс и база TDLib
 * лежат только в приватной папке приложения, api_id и api_hash приходят из
 * настроек. Тексты сообщений наружу не уходят: их читает вслух системный
 * синтез речи, в модель они не попадают.
 *
 * Чтение чата не отмечает сообщения прочитанными: это отдельная команда.
 */
interface TelegramClient {

    /** Сеанс авторизован и библиотека готова. */
    fun connected(): Boolean

    suspend fun chat(name: String): TelegramResult<TelegramChat>

    /** Последние сообщения: без чата — по всем чатам, новые сверху; с чатом — последние в нём. */
    suspend fun recentMessages(chat: String?, limit: Int): TelegramResult<List<TelegramMessage>>

    suspend fun messagesFrom(sender: String, limit: Int): TelegramResult<List<TelegramMessage>>

    suspend fun lastMessage(chat: String?): TelegramResult<TelegramMessage>

    suspend fun send(chat: String, text: String): TelegramResult<TelegramMessage>

    suspend fun reply(chat: String?, text: String): TelegramResult<TelegramMessage>

    suspend fun forward(fromChat: String, toChat: String): TelegramResult<TelegramMessage>

    suspend fun deleteLast(chat: String?): TelegramResult<TelegramMessage>

    /** Сколько сообщений отмечено прочитанными. */
    suspend fun markRead(chat: String?): TelegramResult<Int>

    suspend fun pin(chat: String?): TelegramResult<TelegramChat>

    suspend fun search(query: String, chat: String?): TelegramResult<List<TelegramMessage>>

    /**
     * Отправить файл в чат (этап 3, §18): без чата — в последний открытый,
     * без имени — последний файл на телефоне.
     */
    suspend fun sendFile(chat: String?, name: String?): TelegramResult<TelegramMessage>

    /** Опубликовать сообщение в канале (этап 3, §3): канал по имени, текст как сказал владелец. */
    suspend fun sendToChannel(channel: String?, text: String?): TelegramResult<TelegramMessage>

    /** Отзыв сеанса: агент теряет доступ к аккаунту. */
    suspend fun revokeSession(): TelegramResult<String>
}

/**
 * Честный клиент без сеанса: библиотека не подключена или сеанс не авторизован.
 * Инструменты отвечают «Telegram не подключён» и ничего не выдумывают.
 */
class NotConnectedTelegramClient(
    private val reason: String = "Сеанс Telegram не подключён.",
) : TelegramClient {

    override fun connected(): Boolean = false

    private fun <T> no(): TelegramResult<T> = TelegramResult.Failed(reason)

    override suspend fun chat(name: String): TelegramResult<TelegramChat> = no()

    override suspend fun recentMessages(chat: String?, limit: Int): TelegramResult<List<TelegramMessage>> = no()

    override suspend fun messagesFrom(sender: String, limit: Int): TelegramResult<List<TelegramMessage>> = no()

    override suspend fun lastMessage(chat: String?): TelegramResult<TelegramMessage> = no()

    override suspend fun send(chat: String, text: String): TelegramResult<TelegramMessage> = no()

    override suspend fun reply(chat: String?, text: String): TelegramResult<TelegramMessage> = no()

    override suspend fun forward(fromChat: String, toChat: String): TelegramResult<TelegramMessage> = no()

    override suspend fun deleteLast(chat: String?): TelegramResult<TelegramMessage> = no()

    override suspend fun markRead(chat: String?): TelegramResult<Int> = no()

    override suspend fun pin(chat: String?): TelegramResult<TelegramChat> = no()

    override suspend fun search(query: String, chat: String?): TelegramResult<List<TelegramMessage>> = no()

    override suspend fun sendFile(chat: String?, name: String?): TelegramResult<TelegramMessage> = no()

    override suspend fun sendToChannel(channel: String?, text: String?): TelegramResult<TelegramMessage> = no()

    override suspend fun revokeSession(): TelegramResult<String> = no()
}
