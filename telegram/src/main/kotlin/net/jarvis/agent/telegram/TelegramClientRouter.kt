package net.jarvis.agent.telegram

/**
 * Клиент Telegram, который смотрит на текущий сеанс (блок 18, пункт 3):
 * инструменты регистрируются один раз, а сеанс может появиться позже —
 * на экране входа. Пока сеанса нет, ответы приходят от офлайн-клиента.
 */
class TelegramClientRouter(private val source: () -> TelegramClient) : TelegramClient {

    private val current: TelegramClient get() = source()

    override fun connected(): Boolean = current.connected()

    override suspend fun chat(name: String): TelegramResult<TelegramChat> = current.chat(name)

    override suspend fun recentMessages(chat: String?, limit: Int): TelegramResult<List<TelegramMessage>> =
        current.recentMessages(chat, limit)

    override suspend fun messagesFrom(sender: String, limit: Int): TelegramResult<List<TelegramMessage>> =
        current.messagesFrom(sender, limit)

    override suspend fun lastMessage(chat: String?): TelegramResult<TelegramMessage> = current.lastMessage(chat)

    override suspend fun send(chat: String, text: String): TelegramResult<TelegramMessage> = current.send(chat, text)

    override suspend fun reply(chat: String?, text: String): TelegramResult<TelegramMessage> =
        current.reply(chat, text)

    override suspend fun forward(fromChat: String, toChat: String): TelegramResult<TelegramMessage> =
        current.forward(fromChat, toChat)

    override suspend fun deleteLast(chat: String?): TelegramResult<TelegramMessage> = current.deleteLast(chat)

    override suspend fun markRead(chat: String?): TelegramResult<Int> = current.markRead(chat)

    override suspend fun pin(chat: String?): TelegramResult<TelegramChat> = current.pin(chat)

    override suspend fun search(query: String, chat: String?): TelegramResult<List<TelegramMessage>> =
        current.search(query, chat)

    override suspend fun sendFile(chat: String?, name: String?): TelegramResult<TelegramMessage> =
        current.sendFile(chat, name)

    override suspend fun sendToChannel(channel: String?, text: String?): TelegramResult<TelegramMessage> =
        current.sendToChannel(channel, text)

    override suspend fun revokeSession(): TelegramResult<String> = current.revokeSession()
}
