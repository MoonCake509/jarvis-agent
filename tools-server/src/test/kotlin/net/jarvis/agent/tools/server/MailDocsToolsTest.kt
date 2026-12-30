package net.jarvis.agent.tools.server

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.core.ToolCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MailDocsToolsTest {

    private val clock = FixedClock(1_767_225_600_000L)

    private val messages = """
        {"items":[{"id":"1","from":"bank@example.com","subject":"Выписка за ноябрь","date":"2025-11-15",
                   "unread":true,"has_attachments":true,"snippet":"Ваша выписка"}],"total":1}
    """.trimIndent()

    private fun args(vararg pairs: Pair<String, ArgValue>) = Args.of(*pairs)

    @Test
    fun mailListOpensScreen() = runBlocking {
        val transport = FakeTransport().on("/api/v1/mail/messages", messages)
        val opener = FakeOpener()
        val result = MailListTool(fakeClient(transport), opener).execute(args("limit" to ArgValue.Number(5L)), "u1")
        assertTrue(result.ok)
        assertEquals(listOf(ScreenOpener.MAIL), opener.opened)
        assertTrue(result.message.contains("Выписка"))
    }

    @Test
    fun mailListEmpty() = runBlocking {
        val transport = FakeTransport().on("/api/v1/mail/messages", """{"items":[],"total":0}""")
        val result = MailListTool(fakeClient(transport), FakeOpener()).execute(Args.EMPTY, "u1")
        assertTrue(result.message.contains("нет"))
    }

    @Test
    fun mailUnreadCount() = runBlocking {
        val transport = FakeTransport().on("/api/v1/mail/unread-count", """{"count":7}""")
        val result = MailUnreadTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("7"))
    }

    @Test
    fun mailSearchWithMonth() = runBlocking {
        val transport = FakeTransport().on("/api/v1/mail/messages", messages)
        val result = MailSearchTool(fakeClient(transport), clock)
            .execute(args("query" to ArgValue.Text("банк"), "month" to ArgValue.Text("ноябрь")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("Выписка"))
        assertTrue(transport.queryOf("/api/v1/mail/messages").contains("since=2025-11-01"))
    }

    @Test
    fun mailSearchWithoutMonth() = runBlocking {
        val transport = FakeTransport().on("/api/v1/mail/messages", messages)
        val result = MailSearchTool(fakeClient(transport), clock)
            .execute(args("query" to ArgValue.Text("банк")), "u1")
        assertTrue(result.ok)
        assertTrue(transport.queryOf("/api/v1/mail/messages").contains("query="))
    }

    @Test
    fun mailSearchNothingFound() = runBlocking {
        val transport = FakeTransport().on("/api/v1/mail/messages", """{"items":[],"total":0}""")
        val result = MailSearchTool(fakeClient(transport), clock)
            .execute(args("query" to ArgValue.Text("банк")), "u1")
        assertTrue(result.message.contains("не нашёл"))
    }

    @Test
    fun mailSearchWithoutQuery() = runBlocking {
        val transport = FakeTransport()
        val result = MailSearchTool(fakeClient(transport), clock).execute(args("query" to ArgValue.Text(" ")), "u1")
        assertFalse(result.ok)
        assertEquals("no_query", result.failure)
    }

    @Test
    fun mailSummarySpeaksText() = runBlocking {
        val body = """{"period":{"label":"неделя"},"total":12,"unread":3,"senders":[{"from":"bank","count":4}],"subjects":[],"attachments":2,"text":"Банк прислал выписку."}"""
        val transport = FakeTransport().on("/api/v1/mail/summary", body)
        val result = MailSummaryTool(fakeClient(transport)).execute(args("period" to ArgValue.Text("week")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("12"))
        assertTrue(result.message.contains("Банк прислал выписку"))
    }

    @Test
    fun mailSummaryEmpty() = runBlocking {
        val transport = FakeTransport().on("/api/v1/mail/summary", """{"period":{},"total":0,"unread":0}""")
        val result = MailSummaryTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.message.contains("нет"))
    }

    @Test
    fun mailAttachmentsListed() = runBlocking {
        val transport = FakeTransport()
            .on("/api/v1/mail/messages", messages)
            .on("/api/v1/mail/messages/1", """{"id":"1","subject":"Выписка","attachments":[{"name":"statement.pdf","size":20480,"content_type":"application/pdf"}]}""")
        val result = MailAttachmentsTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("statement.pdf"))
    }

    @Test
    fun mailAttachmentsWithoutMail() = runBlocking {
        val transport = FakeTransport().on("/api/v1/mail/messages", """{"items":[],"total":0}""")
        val result = MailAttachmentsTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertFalse(result.ok)
        assertEquals("no_mail", result.failure)
    }

    @Test
    fun mailAttachmentsEmpty() = runBlocking {
        val transport = FakeTransport()
            .on("/api/v1/mail/messages", messages)
            .on("/api/v1/mail/messages/1", """{"id":"1","subject":"Выписка","attachments":[]}""")
        val result = MailAttachmentsTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.message.contains("вложений нет"))
    }

    @Test
    fun mailDownloadSavesFile() = runBlocking {
        val transport = FakeTransport()
            .on("/api/v1/mail/messages", messages)
            .on("/api/v1/mail/messages/1", """{"id":"1","subject":"Выписка","attachments":[{"name":"statement.pdf","size":20480}]}""")
            .on("/api/v1/mail/messages/1/attachments/statement.pdf", "PDF-BYTES")
        val sink = FakeAttachmentSink()
        val result = MailDownloadTool(fakeClient(transport), sink).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertEquals(1, sink.saved.size)
        assertEquals("statement.pdf", sink.saved[0].first)
    }

    @Test
    fun mailDownloadWithoutMail() = runBlocking {
        val transport = FakeTransport().on("/api/v1/mail/messages", """{"items":[],"total":0}""")
        val result = MailDownloadTool(fakeClient(transport), FakeAttachmentSink()).execute(Args.EMPTY, "u1")
        assertFalse(result.ok)
        assertEquals("no_mail", result.failure)
    }

    @Test
    fun mailDownloadReportsFailedSave() = runBlocking {
        val transport = FakeTransport()
            .on("/api/v1/mail/messages", messages)
            .on("/api/v1/mail/messages/1", """{"id":"1","subject":"Выписка","attachments":[{"name":"statement.pdf","size":10}]}""")
            .on("/api/v1/mail/messages/1/attachments/statement.pdf", "PDF")
        val result = MailDownloadTool(fakeClient(transport), FakeAttachmentSink(path = null)).execute(Args.EMPTY, "u1")
        assertFalse(result.ok)
        assertEquals("save_failed", result.failure)
    }

    @Test
    fun mailSendPostsMessage() = runBlocking {
        val transport = FakeTransport().on("/api/v1/mail/send", """{"sent":true}""")
        val result = MailSendTool(fakeClient(transport))
            .execute(
                args(
                    "to" to ArgValue.Text("елена@example.com"),
                    "subject" to ArgValue.Text("Встреча"),
                    "text" to ArgValue.Text("Буду в 18:00"),
                ),
                "u1",
            )
        assertTrue(result.ok)
        assertTrue(transport.lastBody()!!.contains("елена"))
    }

    @Test
    fun mailSendWithoutArgs() = runBlocking {
        val transport = FakeTransport()
        val result = MailSendTool(fakeClient(transport))
            .execute(args("to" to ArgValue.Text(""), "subject" to ArgValue.Text("тема"), "text" to ArgValue.Text("")), "u1")
        assertFalse(result.ok)
        assertEquals("no_args", result.failure)
    }

    @Test
    fun mailSendNotConfiguredIsHonest() = runBlocking {
        val transport = FakeTransport()
            .on("/api/v1/mail/send", """{"error":{"code":"not_configured","message":"Почта не настроена: нет IMAP и SMTP."}}""", 503)
        val result = MailSendTool(fakeClient(transport))
            .execute(args("to" to ArgValue.Text("a@b.c"), "subject" to ArgValue.Text("s"), "text" to ArgValue.Text("t")), "u1")
        assertFalse(result.ok)
        assertEquals("server:not_configured", result.failure)
        assertTrue(result.message.contains("Почта не настроена"))
    }

    @Test
    fun mailReplyPostsToLastMessage() = runBlocking {
        val transport = FakeTransport()
            .on("/api/v1/mail/messages", messages)
            .on("/api/v1/mail/messages/1/reply", """{"sent":true}""")
        val result = MailReplyTool(fakeClient(transport)).execute(args("text" to ArgValue.Text("Спасибо!")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("Выписка"))
    }

    @Test
    fun mailReplyWithoutText() = runBlocking {
        val transport = FakeTransport()
        val result = MailReplyTool(fakeClient(transport)).execute(args("text" to ArgValue.Text(" ")), "u1")
        assertFalse(result.ok)
        assertEquals("no_text", result.failure)
    }

    @Test
    fun mailReplyWithoutMail() = runBlocking {
        val transport = FakeTransport().on("/api/v1/mail/messages", """{"items":[],"total":0}""")
        val result = MailReplyTool(fakeClient(transport)).execute(args("text" to ArgValue.Text("Спасибо")), "u1")
        assertFalse(result.ok)
        assertEquals("no_mail", result.failure)
    }

    @Test
    fun docsShowReadsText() = runBlocking {
        val transport = FakeTransport()
            .on("/api/v1/documents", """{"items":[{"id":1,"title":"Договор","format":"txt","size":100}]}""")
            .on("/api/v1/documents/1", """{"id":1,"title":"Договор","format":"txt","text":"Договор аренды квартиры"}""")
        val result = DocsShowTool(fakeClient(transport)).execute(args("title" to ArgValue.Text("Договор")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("Договор аренды"))
    }

    @Test
    fun docsShowNotFound() = runBlocking {
        val transport = FakeTransport().on("/api/v1/documents", """{"items":[]}""")
        val result = DocsShowTool(fakeClient(transport)).execute(args("title" to ArgValue.Text("Договор")), "u1")
        assertFalse(result.ok)
        assertEquals("doc_not_found", result.failure)
    }

    @Test
    fun docsSearchSpeaksTitles() = runBlocking {
        val transport = FakeTransport().on("/api/v1/documents", """{"items":[{"id":1,"title":"Отпуск 2026"},{"id":2,"title":"Билеты"}]}""")
        val result = DocsSearchTool(fakeClient(transport)).execute(args("query" to ArgValue.Text("отпуск")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("Отпуск 2026"))
    }

    @Test
    fun docsSearchNothing() = runBlocking {
        val transport = FakeTransport().on("/api/v1/documents", """{"items":[]}""")
        val result = DocsSearchTool(fakeClient(transport)).execute(args("query" to ArgValue.Text("отпуск")), "u1")
        assertTrue(result.message.contains("не встречается"))
    }

    @Test
    fun docsCreatePostsText() = runBlocking {
        val transport = FakeTransport().on("/api/v1/documents", """{"id":5,"title":"Заметка"}""")
        val result = DocsCreateTool(fakeClient(transport)).execute(args("text" to ArgValue.Text("Купить хлеб")), "u1")
        assertTrue(result.ok)
        assertTrue(transport.lastBody()!!.contains("Купить хлеб"))
    }

    @Test
    fun docsCreateWithoutText() = runBlocking {
        val transport = FakeTransport()
        val result = DocsCreateTool(fakeClient(transport)).execute(args("text" to ArgValue.Text(" ")), "u1")
        assertFalse(result.ok)
        assertEquals("no_text", result.failure)
    }

    @Test
    fun docsSendTelegramRefusesHonestly() = runBlocking {
        val transport = FakeTransport()
            .on("/api/v1/documents", """{"items":[{"id":1,"title":"Договор"}]}""")
            .on(
                "/api/v1/documents/1/send-telegram",
                """{"error":{"code":"telegram_not_connected","message":"Telegram не подключён: TDLib отложен (ADR-036)"}}""",
                503,
            )
        val result = DocsSendTelegramTool(fakeClient(transport)).execute(args("title" to ArgValue.Text("Договор")), "u1")
        assertFalse(result.ok)
        assertEquals("server:telegram_not_connected", result.failure)
        assertTrue(result.message.contains("Telegram не подключён"))
    }

    @Test
    fun docsSendTelegramNeverClaimsSuccess() = runBlocking {
        val transport = FakeTransport()
            .on("/api/v1/documents", """{"items":[{"id":1,"title":"Договор"}]}""")
            .on("/api/v1/documents/1/send-telegram", """{"sent":true}""")
        val result = DocsSendTelegramTool(fakeClient(transport)).execute(args("title" to ArgValue.Text("Договор")), "u1")
        assertFalse(result.ok)
        assertEquals("telegram_not_connected", result.failure)
    }

    @Test
    fun docsSendTelegramDocumentNotFound() = runBlocking {
        val transport = FakeTransport().on("/api/v1/documents", """{"items":[]}""")
        val result = DocsSendTelegramTool(fakeClient(transport)).execute(args("title" to ArgValue.Text("Договор")), "u1")
        assertFalse(result.ok)
        assertEquals("doc_not_found", result.failure)
    }

    @Test
    fun mailAndDocsLevels() {
        val client = fakeClient(FakeTransport())
        val device = DeviceState()
        assertEquals(0, MailListTool(client, FakeOpener()).spec.level(Args.EMPTY, device))
        assertEquals(3, MailSendTool(client).spec.level(Args.EMPTY, device))
        assertEquals(3, MailReplyTool(client).spec.level(Args.EMPTY, device))
        assertEquals(3, DocsSendTelegramTool(client).spec.level(Args.EMPTY, device))
        assertEquals(1, DocsCreateTool(client).spec.level(Args.EMPTY, device))
        assertEquals(1, MailDownloadTool(client, FakeAttachmentSink()).spec.level(Args.EMPTY, device))
        assertEquals(ToolCategory.MAIL, MailListTool(client, FakeOpener()).spec.category)
    }

    @Test
    fun describeMentionsRecipient() {
        val tool = MailSendTool(fakeClient(FakeTransport()))
        val description = tool.describe(args("to" to ArgValue.Text("Елена"), "subject" to ArgValue.Text("тема"), "text" to ArgValue.Text("текст")))
        assertTrue(description.contains("Елена"))
        assertTrue(description.contains("тема"))
    }
}