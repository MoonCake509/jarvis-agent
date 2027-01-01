package net.jarvis.agent.telegram

import org.drinkless.tdlib.TdApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Блок 18, пункт 3: запросы TDLib и разбор ответов. */
class TdLibRequestsTest {

    @Test
    fun parametersCarryKeysAndDirectories() {
        val request = TdLibRequests.parameters(123, "hash", "db", "files")

        assertEquals(123, request.apiId)
        assertEquals("hash", request.apiHash)
        assertEquals("db", request.databaseDirectory)
        assertEquals("files", request.filesDirectory)
        assertFalse(request.useTestDc)
        assertFalse(request.useSecretChats)
        assertTrue(request.useMessageDatabase)
    }

    @Test
    fun textMessageCarriesChatTextAndReply() {
        val request = TdLibRequests.text(42L, "привет", 7L)

        assertEquals(42L, request.chatId)
        val content = request.inputMessageContent as TdApi.InputMessageText
        assertEquals("привет", content.text.text)
        assertEquals(7L, (request.replyTo as TdApi.InputMessageReplyToMessage).messageId)
    }

    @Test
    fun textMessageWithoutReplyHasNoReplyTo() {
        assertEquals(null, TdLibRequests.text(1L, "x").replyTo)
    }

    @Test
    fun documentMessageCarriesPathAndCaption() {
        val request = TdLibRequests.document(5L, "C:/file.pdf", "отчёт")

        val content = request.inputMessageContent as TdApi.InputMessageDocument
        assertEquals("C:/file.pdf", (content.document.document as TdApi.InputFileLocal).path)
        assertEquals("отчёт", content.caption.text)
    }

    @Test
    fun viewMessagesUsesChatHistorySource() {
        val request = TdLibRequests.view(3L, longArrayOf(1L, 2L))

        assertEquals(3L, request.chatId)
        assertEquals(2, request.messageIds.size)
        assertTrue(request.source is TdApi.MessageSourceChatHistory)
        assertFalse(request.forceRead)
    }

    @Test
    fun chatKindRecognizesTypes() {
        assertEquals(ChatKind.PRIVATE, TdLibRequests.chatKind(TdApi.ChatTypePrivate()))
        assertEquals(ChatKind.GROUP, TdLibRequests.chatKind(TdApi.ChatTypeBasicGroup()))
        assertEquals(ChatKind.GROUP, TdLibRequests.chatKind(TdApi.ChatTypeSupergroup()))
        val channel = TdApi.ChatTypeSupergroup()
        channel.isChannel = true
        assertEquals(ChatKind.CHANNEL, TdLibRequests.chatKind(channel))
        assertEquals(ChatKind.UNKNOWN, TdLibRequests.chatKind(null))
    }

    @Test
    fun textOfMessageContent() {
        val text = TdApi.MessageText()
        val formatted = TdApi.FormattedText()
        formatted.text = "привет"
        text.text = formatted

        assertEquals("привет", TdLibRequests.textOf(text))
        assertEquals("", TdLibRequests.textOf(null))
        assertEquals("", TdLibRequests.textOf(TdApi.MessageDocument()))
    }

    @Test
    fun chatMappingKeepsTitleKindAndPins() {
        val chat = TdApi.Chat()
        chat.id = 9L
        chat.title = "Мама"
        chat.type = TdApi.ChatTypePrivate()
        chat.unreadCount = 3
        val position = TdApi.ChatPosition()
        position.isPinned = true
        chat.positions = arrayOf(position)

        val mapped = TdLibRequests.toChat(chat)

        assertEquals(9L, mapped.id)
        assertEquals("Мама", mapped.title)
        assertEquals(ChatKind.PRIVATE, mapped.kind)
        assertEquals(3, mapped.unreadCount)
        assertTrue(mapped.pinned)
    }
}
