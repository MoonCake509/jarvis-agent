package net.jarvis.agent.telegram

import org.drinkless.tdlib.TdApi

/**
 * Запросы TDLib и разбор ответов. Чистая логика: собирается и проверяется на
 * JVM, нативная часть не нужна.
 */
object TdLibRequests {

    /** Сколько чатов просматриваем, когда ищем чат по имени. */
    const val CHAT_SCAN_LIMIT = 50

    fun parameters(apiId: Int, apiHash: String, database: String, files: String): TdApi.SetTdlibParameters {
        val request = TdApi.SetTdlibParameters()
        request.useTestDc = false
        request.databaseDirectory = database
        request.filesDirectory = files
        request.databaseEncryptionKey = ByteArray(0)
        request.useFileDatabase = true
        request.useChatInfoDatabase = true
        request.useMessageDatabase = true
        request.useSecretChats = false
        request.apiId = apiId
        request.apiHash = apiHash
        request.systemLanguageCode = "ru"
        request.deviceModel = "Jarvis"
        request.systemVersion = "Android"
        request.applicationVersion = "1.1.0"
        return request
    }

    fun phone(number: String): TdApi.SetAuthenticationPhoneNumber {
        val request = TdApi.SetAuthenticationPhoneNumber()
        request.phoneNumber = number
        return request
    }

    fun code(value: String): TdApi.CheckAuthenticationCode {
        val request = TdApi.CheckAuthenticationCode()
        request.code = value
        return request
    }

    fun password(value: String): TdApi.CheckAuthenticationPassword {
        val request = TdApi.CheckAuthenticationPassword()
        request.password = value
        return request
    }

    fun authState(): TdApi.GetAuthorizationState = TdApi.GetAuthorizationState()

    fun chats(limit: Int): TdApi.GetChats {
        val request = TdApi.GetChats()
        request.chatList = TdApi.ChatListMain()
        request.limit = limit
        return request
    }

    fun publicChats(query: String): TdApi.SearchPublicChats {
        val request = TdApi.SearchPublicChats()
        request.query = query
        return request
    }

    fun chat(chatId: Long): TdApi.GetChat {
        val request = TdApi.GetChat()
        request.chatId = chatId
        return request
    }

    fun history(chatId: Long, limit: Int): TdApi.GetChatHistory {
        val request = TdApi.GetChatHistory()
        request.chatId = chatId
        request.fromMessageId = 0L
        request.offset = 0
        request.limit = limit
        request.onlyLocal = false
        return request
    }

    fun message(chatId: Long, messageId: Long): TdApi.GetMessage {
        val request = TdApi.GetMessage()
        request.chatId = chatId
        request.messageId = messageId
        return request
    }

    fun user(userId: Long): TdApi.GetUser {
        val request = TdApi.GetUser()
        request.userId = userId
        return request
    }

    fun text(chatId: Long, body: String, replyToMessageId: Long = 0L): TdApi.SendMessage {
        val formatted = TdApi.FormattedText()
        formatted.text = body
        val content = TdApi.InputMessageText()
        content.text = formatted
        val request = TdApi.SendMessage()
        request.chatId = chatId
        request.inputMessageContent = content
        if (replyToMessageId != 0L) {
            val reply = TdApi.InputMessageReplyToMessage()
            reply.messageId = replyToMessageId
            request.replyTo = reply
        }
        return request
    }

    fun document(chatId: Long, path: String, caption: String?): TdApi.SendMessage {
        val file = TdApi.InputFileLocal()
        file.path = path
        val input = TdApi.InputDocument()
        input.document = file
        val content = TdApi.InputMessageDocument()
        content.document = input
        if (!caption.isNullOrBlank()) {
            val formatted = TdApi.FormattedText()
            formatted.text = caption
            content.caption = formatted
        }
        val request = TdApi.SendMessage()
        request.chatId = chatId
        request.inputMessageContent = content
        return request
    }

    fun searchAll(query: String, limit: Int): TdApi.SearchMessages {
        val request = TdApi.SearchMessages()
        request.chatList = TdApi.ChatListMain()
        request.query = query
        request.limit = limit
        return request
    }

    fun delete(chatId: Long, messageIds: LongArray, revoke: Boolean): TdApi.DeleteMessages {
        val request = TdApi.DeleteMessages()
        request.chatId = chatId
        request.messageIds = messageIds
        request.revoke = revoke
        return request
    }

    fun pin(chatId: Long, messageId: Long): TdApi.PinChatMessage {
        val request = TdApi.PinChatMessage()
        request.chatId = chatId
        request.messageId = messageId
        request.disableNotification = false
        request.onlyForSelf = false
        return request
    }

    fun forward(chatId: Long, fromChatId: Long, messageIds: LongArray): TdApi.ForwardMessages {
        val request = TdApi.ForwardMessages()
        request.chatId = chatId
        request.fromChatId = fromChatId
        request.messageIds = messageIds
        request.sendCopy = false
        request.removeCaption = false
        return request
    }

    fun view(chatId: Long, messageIds: LongArray): TdApi.ViewMessages {
        val request = TdApi.ViewMessages()
        request.chatId = chatId
        request.messageIds = messageIds
        request.source = TdApi.MessageSourceChatHistory()
        request.forceRead = false
        return request
    }

    fun logOut(): TdApi.LogOut = TdApi.LogOut()

    fun close(): TdApi.Close = TdApi.Close()

    // --- разбор ответов ---

    fun chatKind(type: TdApi.ChatType?): ChatKind = when (type) {
        is TdApi.ChatTypePrivate, is TdApi.ChatTypeSecret -> ChatKind.PRIVATE
        is TdApi.ChatTypeBasicGroup -> ChatKind.GROUP
        is TdApi.ChatTypeSupergroup -> if (type.isChannel) ChatKind.CHANNEL else ChatKind.GROUP
        else -> ChatKind.UNKNOWN
    }

    /** Текст сообщения; у вложений — подпись, у остального — пометка вида. */
    fun textOf(content: TdApi.MessageContent?): String = when (content) {
        null -> ""
        is TdApi.MessageText -> content.text?.text.orEmpty()
        is TdApi.MessageDocument -> content.caption?.text.orEmpty()
        else -> "[" + content.javaClass.simpleName.removePrefix("Message").lowercase() + "]"
    }

    fun errorText(error: TdApi.Error): String =
        "Telegram: " + error.message + " (код " + error.code + ")"

    fun toChat(chat: TdApi.Chat): TelegramChat = TelegramChat(
        id = chat.id,
        title = chat.title.orEmpty(),
        kind = chatKind(chat.type),
        unreadCount = chat.unreadCount,
        pinned = chat.positions?.any { position -> position.isPinned } == true,
    )

    fun toMessage(message: TdApi.Message, chatTitle: String, sender: String): TelegramMessage =
        TelegramMessage(
            id = message.id,
            chatId = message.chatId,
            chatTitle = chatTitle,
            sender = sender,
            text = textOf(message.content),
            dateMillis = message.date.toLong() * 1000L,
            outgoing = message.isOutgoing,
        )
}
