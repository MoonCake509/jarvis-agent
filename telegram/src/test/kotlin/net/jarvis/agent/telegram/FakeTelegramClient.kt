package net.jarvis.agent.telegram

/** Двойник клиента Telegram: чаты и сообщения в памяти, без сети и без TDLib. */
class FakeTelegramClient : TelegramClient {

    var connectedFlag = true
    var failWith: String? = null
    var revoked = false

    val chats = LinkedHashMap<String, TelegramChat>()
    val messages = mutableListOf<TelegramMessage>()
    val sent = mutableListOf<Pair<String, String>>()
    val files = mutableListOf<Pair<String, String>>()
    val channelPosts = mutableListOf<Pair<String, String>>()
    val marked = mutableListOf<String?>()
    var lastChat: String? = null
    private var nextId = 100L

    fun addChat(
        title: String,
        kind: ChatKind = ChatKind.PRIVATE,
        unread: Int = 0,
        pinned: Boolean = false,
    ): TelegramChat {
        val chat = TelegramChat(
            id = chats.size + 1L,
            title = title,
            kind = kind,
            unreadCount = unread,
            pinned = pinned,
        )
        chats[title] = chat
        lastChat = title
        return chat
    }

    fun addMessage(
        chatTitle: String,
        sender: String,
        text: String,
        outgoing: Boolean = false,
        dateMillis: Long = 1_000L,
    ): TelegramMessage {
        val chat = chats[chatTitle] ?: addChat(chatTitle)
        val message = TelegramMessage(nextId++, chat.id, chatTitle, sender, text, dateMillis, outgoing)
        messages += message
        lastChat = chatTitle
        return message
    }

    private fun <T> guard(value: T): TelegramResult<T> {
        if (!connectedFlag) return TelegramResult.NotConnected
        val failure = failWith
        if (failure != null) return TelegramResult.Failed(failure)
        return TelegramResult.Ok(value)
    }

    private fun chatOf(name: String?): TelegramChat? {
        val title = name ?: lastChat ?: return null
        return chats[title]
    }

    override fun connected(): Boolean = connectedFlag && !revoked

    override suspend fun chat(name: String): TelegramResult<TelegramChat> {
        val found = chats[name] ?: return TelegramResult.NotFound(name)
        return guard(found)
    }

    override suspend fun recentMessages(chat: String?, limit: Int): TelegramResult<List<TelegramMessage>> {
        if (chat == null) {
            return guard(messages.sortedByDescending { it.dateMillis }.take(limit))
        }
        val found = chats[chat] ?: return TelegramResult.NotFound(chat)
        return guard(messages.filter { it.chatId == found.id }.takeLast(limit))
    }

    override suspend fun messagesFrom(sender: String, limit: Int): TelegramResult<List<TelegramMessage>> {
        val found = messages.filter { it.sender.equals(sender, ignoreCase = true) && !it.outgoing }
        return guard(found.takeLast(limit))
    }

    override suspend fun lastMessage(chat: String?): TelegramResult<TelegramMessage> {
        val found = chatOf(chat) ?: return TelegramResult.NotFound(chat ?: "последний чат")
        val last = messages.lastOrNull { it.chatId == found.id } ?: return TelegramResult.NotFound("сообщение")
        return guard(last)
    }

    override suspend fun send(chat: String, text: String): TelegramResult<TelegramMessage> {
        val target = chats[chat] ?: return TelegramResult.NotFound(chat)
        val message = addMessage(target.title, "я", text, outgoing = true, dateMillis = 2_000L)
        sent += chat to text
        return guard(message)
    }

    override suspend fun reply(chat: String?, text: String): TelegramResult<TelegramMessage> {
        val target = chatOf(chat) ?: return TelegramResult.NotFound(chat ?: "последний чат")
        return send(target.title, text)
    }

    override suspend fun forward(fromChat: String, toChat: String): TelegramResult<TelegramMessage> {
        val source = chats[fromChat] ?: return TelegramResult.NotFound(fromChat)
        val target = chats[toChat] ?: return TelegramResult.NotFound(toChat)
        val last = messages.lastOrNull { it.chatId == source.id } ?: return TelegramResult.NotFound("сообщение")
        return guard(addMessage(target.title, "я", last.text, outgoing = true, dateMillis = 3_000L))
    }

    override suspend fun deleteLast(chat: String?): TelegramResult<TelegramMessage> {
        val target = chatOf(chat) ?: return TelegramResult.NotFound(chat ?: "последний чат")
        val index = messages.indexOfLast { it.chatId == target.id }
        if (index < 0) return TelegramResult.NotFound("сообщение")
        return guard(messages.removeAt(index))
    }

    override suspend fun markRead(chat: String?): TelegramResult<Int> {
        val target = chatOf(chat) ?: return TelegramResult.NotFound(chat ?: "последний чат")
        val count = target.unreadCount
        chats[target.title] = target.copy(unreadCount = 0)
        marked += chat
        return guard(count)
    }

    override suspend fun pin(chat: String?): TelegramResult<TelegramChat> {
        val target = chatOf(chat) ?: return TelegramResult.NotFound(chat ?: "последний чат")
        val updated = target.copy(pinned = true)
        chats[target.title] = updated
        return guard(updated)
    }

    override suspend fun search(query: String, chat: String?): TelegramResult<List<TelegramMessage>> {
        val found = messages.filter { it.text.contains(query, ignoreCase = true) }
        return guard(found)
    }

    override suspend fun sendFile(chat: String?, name: String?): TelegramResult<TelegramMessage> {
        if (!connected()) return TelegramResult.NotConnected
        val target = chatOf(chat) ?: return TelegramResult.NotFound(chat ?: "последний чат")
        val fileName = name?.takeIf { it.isNotBlank() } ?: "файл"
        val message = addMessage(target.title, "я", "Файл: " + fileName, outgoing = true, dateMillis = 4_000L)
        files += target.title to fileName
        return guard(message)
    }

    override suspend fun sendToChannel(channel: String?, text: String?): TelegramResult<TelegramMessage> {
        if (!connected()) return TelegramResult.NotConnected
        val title = channel?.takeIf { it.isNotBlank() }
        val target = when {
            title != null -> chats[title]
            else -> chats.values.lastOrNull { it.kind == ChatKind.CHANNEL }
        } ?: return TelegramResult.NotFound(title ?: "канал")
        if (target.kind != ChatKind.CHANNEL) return TelegramResult.Failed("«" + target.title + "» — не канал")
        val body = text?.takeIf { it.isNotBlank() } ?: return TelegramResult.Failed("не понял текст сообщения")
        val message = addMessage(target.title, "я", body, outgoing = true, dateMillis = 5_000L)
        channelPosts += target.title to body
        return guard(message)
    }

    override suspend fun revokeSession(): TelegramResult<String> {
        revoked = true
        return guard("Сеанс Telegram отозван. Агент больше не имеет доступа к аккаунту.")
    }
}
