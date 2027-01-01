package net.jarvis.agent.telegram

import org.drinkless.tdlib.TdApi
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/** Как отправлять запросы в TDLib: в приложении — нативный клиент, в тестах — двойник. */
interface TdTransport {
    fun send(request: TdApi.Function<*>, onResult: (TdApi.Object) -> Unit)
}

/** Где взять файл для отправки: по имени или последний на телефоне. */
interface TelegramFileSource {
    /** Путь к файлу; null — файла нет. */
    fun resolve(name: String?): String?
}

/**
 * Инструменты telegram.* поверх TDLib (блок 18, пункт 3). Пока сеанс не
 * авторизован, отвечает «не подключён» и ничего не выдумывает.
 */
class TdLibTelegramClient(
    private val transport: TdTransport,
    private val ready: () -> Boolean,
    private val files: TelegramFileSource,
) : TelegramClient {

    private val userNames = HashMap<Long, String>()

    override fun connected(): Boolean = ready()

    private suspend fun call(request: TdApi.Function<*>): TdApi.Object =
        suspendCoroutine { continuation -> transport.send(request) { result -> continuation.resume(result) } }

    private fun <T> failureOf(result: TelegramResult<*>): TelegramResult<T> = when (result) {
        is TelegramResult.NotFound -> TelegramResult.NotFound(result.what)
        is TelegramResult.Failed -> TelegramResult.Failed(result.reason)
        else -> TelegramResult.Failed("Telegram не ответил.")
    }

    private suspend fun resolveChat(name: String): TelegramResult<TdApi.Chat> {
        val wanted = name.trim().lowercase()
        if (wanted.isEmpty()) return TelegramResult.NotFound("чат")
        val known = call(TdLibRequests.chats(TdLibRequests.CHAT_SCAN_LIMIT))
        if (known is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(known))
        val ids = (known as? TdApi.Chats)?.chatIds ?: LongArray(0)
        for (id in ids) {
            val chat = call(TdLibRequests.chat(id)) as? TdApi.Chat ?: continue
            if (chat.title.orEmpty().lowercase().contains(wanted)) return TelegramResult.Ok(chat)
        }
        val found = call(TdLibRequests.publicChats(name))
        if (found is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(found))
        val publicIds = (found as? TdApi.Chats)?.chatIds ?: LongArray(0)
        if (publicIds.isEmpty()) return TelegramResult.NotFound("чат «" + name + "»")
        val chat = call(TdLibRequests.chat(publicIds[0]))
        if (chat is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(chat))
        return (chat as? TdApi.Chat)?.let { TelegramResult.Ok(it) }
            ?: TelegramResult.NotFound("чат «" + name + "»")
    }

    private suspend fun firstChat(): TelegramResult<TdApi.Chat> {
        val list = call(TdLibRequests.chats(1))
        if (list is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(list))
        val id = (list as? TdApi.Chats)?.chatIds?.firstOrNull() ?: return TelegramResult.NotFound("чат Telegram")
        val chat = call(TdLibRequests.chat(id))
        if (chat is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(chat))
        return (chat as? TdApi.Chat)?.let { TelegramResult.Ok(it) } ?: TelegramResult.NotFound("чат Telegram")
    }

    private suspend fun targetChat(name: String?): TelegramResult<TdApi.Chat> =
        if (name.isNullOrBlank()) firstChat() else resolveChat(name)

    private suspend fun senderName(sender: TdApi.MessageSender?): String = when (sender) {
        is TdApi.MessageSenderUser -> {
            val cached = userNames[sender.userId]
            if (cached != null) {
                cached
            } else {
                val user = call(TdLibRequests.user(sender.userId)) as? TdApi.User
                val name = listOf(user?.firstName.orEmpty(), user?.lastName.orEmpty())
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                userNames[sender.userId] = name
                name
            }
        }
        is TdApi.MessageSenderChat -> {
            val chat = call(TdLibRequests.chat(sender.chatId)) as? TdApi.Chat
            chat?.title.orEmpty()
        }
        else -> ""
    }

    private suspend fun mapMessage(message: TdApi.Message, chatTitle: String): TelegramMessage =
        TdLibRequests.toMessage(message, chatTitle, senderName(message.senderId))

    private suspend fun historyOf(chat: TdApi.Chat, limit: Int): TelegramResult<List<TdApi.Message>> {
        val response = call(TdLibRequests.history(chat.id, limit))
        if (response is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(response))
        val messages = (response as? TdApi.Messages)?.messages
            ?: return TelegramResult.Failed("Telegram не отдал историю чата.")
        return TelegramResult.Ok(messages.filterNotNull().sortedByDescending { it.date })
    }

    private suspend fun sendText(chat: TdApi.Chat, body: String, replyTo: Long): TelegramResult<TelegramMessage> {
        val response = call(TdLibRequests.text(chat.id, body, replyTo))
        if (response is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(response))
        val message = response as? TdApi.Message ?: return TelegramResult.Failed("Telegram не принял сообщение.")
        return TelegramResult.Ok(mapMessage(message, chat.title.orEmpty()))
    }

    private suspend fun markChatRead(chat: TdApi.Chat): TelegramResult<Int> {
        if (chat.unreadCount <= 0) return TelegramResult.Ok(0)
        val history = historyOf(chat, chat.unreadCount.coerceIn(1, 50))
        if (history !is TelegramResult.Ok) return failureOf(history)
        val ids = history.value.map { it.id }.toLongArray()
        if (ids.isEmpty()) return TelegramResult.Ok(0)
        val response = call(TdLibRequests.view(chat.id, ids))
        if (response is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(response))
        return TelegramResult.Ok(ids.size)
    }

    // --- интерфейс TelegramClient ---

    override suspend fun chat(name: String): TelegramResult<TelegramChat> {
        if (!ready()) return TelegramResult.NotConnected
        val found = resolveChat(name)
        if (found !is TelegramResult.Ok) return failureOf(found)
        return TelegramResult.Ok(TdLibRequests.toChat(found.value))
    }

    override suspend fun recentMessages(chat: String?, limit: Int): TelegramResult<List<TelegramMessage>> {
        if (!ready()) return TelegramResult.NotConnected
        val safeLimit = limit.coerceIn(1, 50)
        if (!chat.isNullOrBlank()) {
            val found = resolveChat(chat)
            if (found !is TelegramResult.Ok) return failureOf(found)
            val history = historyOf(found.value, safeLimit)
            if (history !is TelegramResult.Ok) return failureOf(history)
            return TelegramResult.Ok(history.value.map { mapMessage(it, found.value.title.orEmpty()) })
        }
        val list = call(TdLibRequests.chats(TdLibRequests.CHAT_SCAN_LIMIT))
        if (list is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(list))
        val ids = (list as? TdApi.Chats)?.chatIds ?: return TelegramResult.Failed("Telegram не отдал список чатов.")
        val out = mutableListOf<TelegramMessage>()
        for (id in ids.take(safeLimit)) {
            val found = call(TdLibRequests.chat(id)) as? TdApi.Chat ?: continue
            val last = found.lastMessage ?: continue
            out += mapMessage(last, found.title.orEmpty())
        }
        return TelegramResult.Ok(out.sortedByDescending { it.dateMillis }.take(safeLimit))
    }

    override suspend fun messagesFrom(sender: String, limit: Int): TelegramResult<List<TelegramMessage>> {
        if (!ready()) return TelegramResult.NotConnected
        val wanted = sender.trim().lowercase()
        if (wanted.isEmpty()) return TelegramResult.NotFound("отправитель")
        val safeLimit = limit.coerceIn(1, 50)
        val list = call(TdLibRequests.chats(TdLibRequests.CHAT_SCAN_LIMIT))
        if (list is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(list))
        val ids = (list as? TdApi.Chats)?.chatIds ?: return TelegramResult.Failed("Telegram не отдал список чатов.")
        val out = mutableListOf<TelegramMessage>()
        for (id in ids.take(20)) {
            val found = call(TdLibRequests.chat(id)) as? TdApi.Chat ?: continue
            val history = historyOf(found, 30)
            if (history !is TelegramResult.Ok) continue
            for (message in history.value) {
                val mapped = mapMessage(message, found.title.orEmpty())
                if (mapped.sender.lowercase().contains(wanted)) out += mapped
            }
        }
        return TelegramResult.Ok(out.sortedByDescending { it.dateMillis }.take(safeLimit))
    }

    override suspend fun lastMessage(chat: String?): TelegramResult<TelegramMessage> {
        if (!ready()) return TelegramResult.NotConnected
        val target = targetChat(chat)
        if (target !is TelegramResult.Ok) return failureOf(target)
        val title = target.value.title.orEmpty()
        val last = target.value.lastMessage ?: return TelegramResult.NotFound("сообщения в чате «" + title + "»")
        return TelegramResult.Ok(mapMessage(last, title))
    }

    override suspend fun send(chat: String, text: String): TelegramResult<TelegramMessage> {
        if (!ready()) return TelegramResult.NotConnected
        val found = resolveChat(chat)
        if (found !is TelegramResult.Ok) return failureOf(found)
        return sendText(found.value, text, 0L)
    }

    override suspend fun reply(chat: String?, text: String): TelegramResult<TelegramMessage> {
        if (!ready()) return TelegramResult.NotConnected
        val target = targetChat(chat)
        if (target !is TelegramResult.Ok) return failureOf(target)
        return sendText(target.value, text, target.value.lastMessage?.id ?: 0L)
    }

    override suspend fun forward(fromChat: String, toChat: String): TelegramResult<TelegramMessage> {
        if (!ready()) return TelegramResult.NotConnected
        val from = resolveChat(fromChat)
        if (from !is TelegramResult.Ok) return failureOf(from)
        val to = resolveChat(toChat)
        if (to !is TelegramResult.Ok) return failureOf(to)
        val last = from.value.lastMessage
            ?: return TelegramResult.NotFound("сообщения в чате «" + fromChat + "»")
        val response = call(TdLibRequests.forward(to.value.id, from.value.id, longArrayOf(last.id)))
        if (response is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(response))
        val messages = (response as? TdApi.Messages)?.messages?.filterNotNull().orEmpty()
        val first = messages.firstOrNull() ?: return TelegramResult.Failed("Telegram не переслал сообщение.")
        return TelegramResult.Ok(mapMessage(first, to.value.title.orEmpty()))
    }

    override suspend fun deleteLast(chat: String?): TelegramResult<TelegramMessage> {
        if (!ready()) return TelegramResult.NotConnected
        val last = lastMessage(chat)
        if (last !is TelegramResult.Ok) return failureOf(last)
        val response = call(TdLibRequests.delete(last.value.chatId, longArrayOf(last.value.id), true))
        if (response is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(response))
        return TelegramResult.Ok(last.value)
    }

    override suspend fun markRead(chat: String?): TelegramResult<Int> {
        if (!ready()) return TelegramResult.NotConnected
        if (!chat.isNullOrBlank()) {
            val found = resolveChat(chat)
            if (found !is TelegramResult.Ok) return failureOf(found)
            return markChatRead(found.value)
        }
        val list = call(TdLibRequests.chats(TdLibRequests.CHAT_SCAN_LIMIT))
        if (list is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(list))
        val ids = (list as? TdApi.Chats)?.chatIds ?: return TelegramResult.Failed("Telegram не отдал список чатов.")
        var marked = 0
        for (id in ids.take(20)) {
            val found = call(TdLibRequests.chat(id)) as? TdApi.Chat ?: continue
            val result = markChatRead(found)
            if (result is TelegramResult.Ok) marked += result.value
        }
        return TelegramResult.Ok(marked)
    }

    override suspend fun pin(chat: String?): TelegramResult<TelegramChat> {
        if (!ready()) return TelegramResult.NotConnected
        val target = targetChat(chat)
        if (target !is TelegramResult.Ok) return failureOf(target)
        val title = target.value.title.orEmpty()
        val last = target.value.lastMessage ?: return TelegramResult.NotFound("сообщения в чате «" + title + "»")
        val response = call(TdLibRequests.pin(target.value.id, last.id))
        if (response is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(response))
        val refreshed = call(TdLibRequests.chat(target.value.id)) as? TdApi.Chat ?: target.value
        return TelegramResult.Ok(TdLibRequests.toChat(refreshed))
    }

    override suspend fun search(query: String, chat: String?): TelegramResult<List<TelegramMessage>> {
        if (!ready()) return TelegramResult.NotConnected
        val wanted = query.trim().lowercase()
        if (wanted.isEmpty()) return TelegramResult.NotFound("запрос")
        if (!chat.isNullOrBlank()) {
            val found = resolveChat(chat)
            if (found !is TelegramResult.Ok) return failureOf(found)
            val history = historyOf(found.value, 100)
            if (history !is TelegramResult.Ok) return failureOf(history)
            val title = found.value.title.orEmpty()
            val out = history.value
                .map { mapMessage(it, title) }
                .filter { it.text.lowercase().contains(wanted) }
            return TelegramResult.Ok(out)
        }
        val response = call(TdLibRequests.searchAll(query, 50))
        if (response is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(response))
        val messages = (response as? TdApi.FoundMessages)?.messages?.filterNotNull().orEmpty()
        val out = messages.map { message ->
            val found = call(TdLibRequests.chat(message.chatId)) as? TdApi.Chat
            mapMessage(message, found?.title.orEmpty())
        }
        return TelegramResult.Ok(out)
    }

    override suspend fun sendFile(chat: String?, name: String?): TelegramResult<TelegramMessage> {
        if (!ready()) return TelegramResult.NotConnected
        val path = files.resolve(name) ?: return TelegramResult.Failed("Файл не найден на телефоне.")
        val target = targetChat(chat)
        if (target !is TelegramResult.Ok) return failureOf(target)
        val response = call(TdLibRequests.document(target.value.id, path, null))
        if (response is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(response))
        val message = response as? TdApi.Message ?: return TelegramResult.Failed("Telegram не принял файл.")
        return TelegramResult.Ok(mapMessage(message, target.value.title.orEmpty()))
    }

    override suspend fun sendToChannel(channel: String?, text: String?): TelegramResult<TelegramMessage> {
        if (!ready()) return TelegramResult.NotConnected
        val body = text?.trim().orEmpty()
        if (body.isEmpty()) return TelegramResult.Failed("Не понял, что публиковать.")
        val target: TdApi.Chat
        if (channel.isNullOrBlank()) {
            val list = call(TdLibRequests.chats(TdLibRequests.CHAT_SCAN_LIMIT))
            if (list is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(list))
            val ids = (list as? TdApi.Chats)?.chatIds ?: return TelegramResult.Failed("Telegram не отдал список чатов.")
            var found: TdApi.Chat? = null
            for (id in ids) {
                val chat = call(TdLibRequests.chat(id)) as? TdApi.Chat ?: continue
                if (TdLibRequests.chatKind(chat.type) == ChatKind.CHANNEL) {
                    found = chat
                    break
                }
            }
            target = found ?: return TelegramResult.NotFound("канал Telegram")
        } else {
            val resolved = resolveChat(channel)
            if (resolved !is TelegramResult.Ok) return failureOf(resolved)
            if (TdLibRequests.chatKind(resolved.value.type) != ChatKind.CHANNEL) {
                return TelegramResult.Failed("«" + channel + "» — не канал Telegram.")
            }
            target = resolved.value
        }
        return sendText(target, body, 0L)
    }

    override suspend fun revokeSession(): TelegramResult<String> {
        if (!ready()) return TelegramResult.NotConnected
        val response = call(TdLibRequests.logOut())
        if (response is TdApi.Error) return TelegramResult.Failed(TdLibRequests.errorText(response))
        return TelegramResult.Ok("Сеанс Telegram отозван: агент больше не имеет доступа к аккаунту.")
    }
}
