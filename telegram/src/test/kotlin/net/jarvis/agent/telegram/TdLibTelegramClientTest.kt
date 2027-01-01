package net.jarvis.agent.telegram

import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.TdApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Блок 18, пункт 3: инструменты telegram.* поверх TDLib на двойнике транспорта. */
class TdLibTelegramClientTest {

    private class FakeTransport(private val handler: (TdApi.Function<*>) -> TdApi.Object) : TdTransport {
        val sent = mutableListOf<TdApi.Function<*>>()

        override fun send(request: TdApi.Function<*>, onResult: (TdApi.Object) -> Unit) {
            sent += request
            onResult(handler(request))
        }
    }

    private class FakeFiles(private val path: String?) : TelegramFileSource {
        override fun resolve(name: String?): String? = path
    }

    private fun chat(id: Long, title: String, last: TdApi.Message? = null): TdApi.Chat {
        val chat = TdApi.Chat()
        chat.id = id
        chat.title = title
        chat.type = TdApi.ChatTypePrivate()
        chat.unreadCount = 0
        chat.lastMessage = last
        return chat
    }

    private fun message(id: Long, chatId: Long, text: String): TdApi.Message {
        val message = TdApi.Message()
        message.id = id
        message.chatId = chatId
        message.date = 1_700_000_000
        message.isOutgoing = false
        val formatted = TdApi.FormattedText()
        formatted.text = text
        val content = TdApi.MessageText()
        content.text = formatted
        message.content = content
        val sender = TdApi.MessageSenderUser()
        sender.userId = 7L
        message.senderId = sender
        return message
    }

    private fun user(first: String, last: String): TdApi.User {
        val user = TdApi.User()
        user.id = 7L
        user.firstName = first
        user.lastName = last
        return user
    }

    @Test
    fun withoutSessionToolsRefuse() = runBlocking {
        val subject = TdLibTelegramClient(FakeTransport { TdApi.Ok() }, { false }, FakeFiles(null))

        assertEquals(false, subject.connected())
        assertEquals(TelegramResult.NotConnected, subject.recentMessages(null, 5))
        assertEquals(TelegramResult.NotConnected, subject.send("Мама", "привет"))
    }

    @Test
    fun chatIsFoundByTitleAmongKnownChats() = runBlocking {
        val transport = FakeTransport { request ->
            when (request) {
                is TdApi.GetChats -> TdApi.Chats().apply { chatIds = longArrayOf(1L, 2L) }
                is TdApi.GetChat -> chat(2L, "Мама")
                else -> TdApi.Ok()
            }
        }
        val subject = TdLibTelegramClient(transport, { true }, FakeFiles(null))

        val result = subject.chat("мама")

        assertTrue(result is TelegramResult.Ok)
        assertEquals("Мама", (result as TelegramResult.Ok).value.title)
    }

    @Test
    fun unknownChatIsReportedAsNotFound() = runBlocking {
        val transport = FakeTransport { request ->
            when (request) {
                is TdApi.GetChats -> TdApi.Chats().apply { chatIds = longArrayOf(1L) }
                is TdApi.GetChat -> chat(1L, "Работа")
                is TdApi.SearchPublicChats -> TdApi.Chats().apply { chatIds = LongArray(0) }
                else -> TdApi.Ok()
            }
        }
        val subject = TdLibTelegramClient(transport, { true }, FakeFiles(null))

        val result = subject.chat("мама")

        assertTrue(result is TelegramResult.NotFound)
    }

    @Test
    fun sendBuildsRequestForResolvedChat() = runBlocking {
        val transport = FakeTransport { request ->
            when (request) {
                is TdApi.GetChats -> TdApi.Chats().apply { chatIds = longArrayOf(3L) }
                is TdApi.GetChat -> chat(3L, "Елена")
                is TdApi.SendMessage -> message(11L, 3L, "буду в 8")
                is TdApi.GetUser -> user("Елена", "Петрова")
                else -> TdApi.Ok()
            }
        }
        val subject = TdLibTelegramClient(transport, { true }, FakeFiles(null))

        val result = subject.send("Елена", "буду в 8")

        assertTrue(result is TelegramResult.Ok)
        val mapped = (result as TelegramResult.Ok).value
        assertEquals("Елена Петрова", mapped.sender)
        assertEquals("буду в 8", mapped.text)
        val sent = transport.sent.filterIsInstance<TdApi.SendMessage>()
        assertEquals(1, sent.size)
        assertEquals(3L, sent[0].chatId)
        assertEquals("буду в 8", (sent[0].inputMessageContent as TdApi.InputMessageText).text.text)
    }

    @Test
    fun replyUsesLastMessageId() = runBlocking {
        val last = message(5L, 3L, "ты где?")
        val transport = FakeTransport { request ->
            when (request) {
                is TdApi.GetChats -> TdApi.Chats().apply { chatIds = longArrayOf(3L) }
                is TdApi.GetChat -> chat(3L, "Елена", last)
                is TdApi.SendMessage -> message(6L, 3L, "иду")
                is TdApi.GetUser -> user("Елена", "")
                else -> TdApi.Ok()
            }
        }
        val subject = TdLibTelegramClient(transport, { true }, FakeFiles(null))

        val result = subject.reply(null, "иду")

        assertTrue(result is TelegramResult.Ok)
        val sent = transport.sent.filterIsInstance<TdApi.SendMessage>().single()
        assertEquals(5L, (sent.replyTo as TdApi.InputMessageReplyToMessage).messageId)
    }

    @Test
    fun libraryErrorsAreReportedHonestly() = runBlocking {
        val transport = FakeTransport { request ->
            if (request is TdApi.GetChats) {
                TdApi.Error().apply {
                    code = 401
                    message = "AUTH_KEY_UNREGISTERED"
                }
            } else {
                TdApi.Ok()
            }
        }
        val subject = TdLibTelegramClient(transport, { true }, FakeFiles(null))

        val result = subject.recentMessages(null, 5)

        assertTrue(result is TelegramResult.Failed)
        assertTrue((result as TelegramResult.Failed).reason.contains("AUTH_KEY_UNREGISTERED"))
    }

    @Test
    fun sendFileNeedsExistingFile() = runBlocking {
        val subject = TdLibTelegramClient(FakeTransport { TdApi.Ok() }, { true }, FakeFiles(null))

        val result = subject.sendFile("Мама", "отчёт.pdf")

        assertTrue(result is TelegramResult.Failed)
        assertTrue((result as TelegramResult.Failed).reason.contains("не найден"))
    }

    @Test
    fun revokeSessionLogsOut() = runBlocking {
        val transport = FakeTransport { TdApi.Ok() }
        val subject = TdLibTelegramClient(transport, { true }, FakeFiles(null))

        val result = subject.revokeSession()

        assertTrue(result is TelegramResult.Ok)
        assertTrue(transport.sent.any { it is TdApi.LogOut })
    }
}
