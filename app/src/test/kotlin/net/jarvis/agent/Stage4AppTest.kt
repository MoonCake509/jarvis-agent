package net.jarvis.agent

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.bridge.AppNoteSource
import net.jarvis.agent.bridge.AppReminderPort
import net.jarvis.agent.bridge.ScreenHub
import net.jarvis.agent.core.AgentReply
import net.jarvis.agent.core.ConfirmationAnswer
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.RefuseReason
import net.jarvis.agent.di.Stage4Ports
import net.jarvis.agent.di.registerStage4
import net.jarvis.agent.tools.local.Note
import net.jarvis.agent.tools.server.ScreenOpener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Сквозные сценарии этапа 4: фраза → разбор → гейт → инструмент → ответ.
 * Настоящие ядро, разбор и адаптеры напоминаний, заметок и экранов; сервер —
 * на двойнике транспорта.
 */
class Stage4AppTest {

    private val summary = """
        {"period":{"label":"декабрь 2026","from":"2026-12-01","to":"2026-12-30"},
         "total":1500.0,"count":4,
         "by_category":[{"category":"кафе","amount":1000.0,"share":0.66},{"category":"такси","amount":500.0,"share":0.34}],
         "previous":{"total":1200.0,"delta":300.0,"delta_pct":25.0}}
    """.trimIndent()

    private val healthSummary = """
        {"date":"2026-12-30","steps":8421,"sleep_hours":7.5,"weight_kg":78.0,"pulse_avg":64,"calories":540.0,"water_ml":500}
    """.trimIndent()

    private class Rig {
        val harness = Harness()
        val transport = FakeServerTransport()
        val screens = ScreenHub()
        val statements = FakeStatementSource()
        val attachments = FakeAttachmentSink()

        init {
            registerStage4(
                harness.registry,
                Stage4Ports(
                    client = fakeServerClient(transport),
                    reminders = AppReminderPort(harness.store, harness.scheduler, harness.clock),
                    statements = statements,
                    notes = AppNoteSource(harness.store, harness.journal),
                    attachments = attachments,
                    screens = screens,
                    clock = harness.clock,
                ),
            )
        }
    }

    @Test
    fun financeShowOpensScreenAndSpeaksTotal() {
        val rig = Rig()
        rig.transport.on("/api/v1/finance/summary", summary)

        val reply = rig.harness.say("Покажи финансы за последний месяц")

        assertTrue(reply is AgentReply.Done)
        val done = reply as AgentReply.Done
        assertEquals(0, done.level)
        assertTrue(done.message.contains("рублей"))
        assertEquals(ScreenOpener.FINANCE, rig.screens.screen.value)
    }

    @Test
    fun spentOnCategoryUsesServerSummary() {
        val rig = Rig()
        rig.transport.on("/api/v1/finance/summary", summary)

        val reply = rig.harness.say("Сколько я потратил на кафе за неделю")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("кафе"))
        assertTrue(rig.transport.queryOf("/api/v1/finance/summary").contains("period=week"))
    }

    @Test
    fun healthShowOpensScreen() {
        val rig = Rig()
        rig.transport.on("/api/v1/health/summary", healthSummary)

        val reply = rig.harness.say("Покажи здоровье")

        assertTrue(reply is AgentReply.Done)
        assertEquals(ScreenOpener.HEALTH, rig.screens.screen.value)
    }

    @Test
    fun mailListOpensScreen() {
        val rig = Rig()
        rig.transport.on(
            "/api/v1/mail/messages",
            """{"items":[{"id":"1","from":"bank@example.com","subject":"Выписка","date":"2026-12-30","unread":true,"has_attachments":false,"snippet":"Счёт"}],"total":1}""",
        )

        val reply = rig.harness.say("Прочитай последние письма")

        assertTrue(reply is AgentReply.Done)
        assertEquals(ScreenOpener.MAIL, rig.screens.screen.value)
    }

    @Test
    fun serverCommandIsRefusedWithoutNetwork() {
        val rig = Rig()

        val reply = rig.harness.say("Сколько шагов сегодня", DeviceState(offline = true))

        assertTrue(reply is AgentReply.Refused)
        val refused = reply as AgentReply.Refused
        assertEquals("Без сети эта команда не работает.", refused.message)
        assertEquals(RefuseReason.NEEDS_NETWORK, refused.reason)
        assertTrue(rig.transport.requests.isEmpty())
    }

    @Test
    fun mailSendAsksConfirmationAndSends() {
        val rig = Rig()
        rig.transport.on("/api/v1/mail/send", """{"sent":true}""")

        val ask = rig.harness.say("Отправь письмо Елене: тема отчёт текст всё готово")

        assertTrue(ask is AgentReply.AskConfirmation)
        val request = ask as AgentReply.AskConfirmation
        assertEquals(3, request.level)
        assertTrue(request.prompt.contains("елене"))
        assertTrue(rig.transport.requests.isEmpty())

        val done = rig.harness.answer(ConfirmationAnswer.YES)

        assertTrue(done is AgentReply.Done)
        assertEquals("POST", rig.transport.lastMethod())
        val body = rig.transport.lastBody().orEmpty()
        assertTrue(body.contains("елене"))
        assertTrue(body.contains("готово"))
    }

    @Test
    fun documentToTelegramIsHonestRefusal() {
        val rig = Rig()
        rig.transport.on(
            "/api/v1/documents/0/send-telegram",
            """{"error":{"code":"telegram_not_connected","message":"Telegram не подключён: TDLib отложен (ADR-036)"}}""",
            503,
        )

        val ask = rig.harness.say("Отправь документ в Telegram")
        assertTrue(ask is AgentReply.AskConfirmation)

        val reply = rig.harness.answer(ConfirmationAnswer.YES)

        assertTrue(reply is AgentReply.Failed)
        assertTrue((reply as AgentReply.Failed).message.contains("Telegram"))
    }

    @Test
    fun hotelBookingIsHonestRefusal() {
        val rig = Rig()

        val ask = rig.harness.say("Забронируй отель")
        assertTrue(ask is AgentReply.AskConfirmation)

        val reply = rig.harness.answer(ConfirmationAnswer.YES)

        assertTrue(reply is AgentReply.Failed)
        assertTrue((reply as AgentReply.Failed).message.contains("Бронирование отеля не подключено"))
        assertTrue(rig.transport.requests.isEmpty())
    }

    @Test
    fun remindBillCreatesLocalReminder() {
        val rig = Rig()
        rig.transport.on(
            "/api/v1/finance/bills",
            """{"items":[{"id":1,"name":"интернет","amount":900.0,"due_date":"2027-01-05","days_left":6,"paid":false}]}""",
        )

        val reply = rig.harness.say("Напомни оплатить счёт")

        assertTrue(reply is AgentReply.Done)
        assertEquals(1, rig.harness.scheduler.reminders.size)
        assertTrue(rig.harness.scheduler.reminders.first().text.contains("интернет"))
        assertEquals(1, runBlocking { rig.harness.store.reminders().size })
    }

    @Test
    fun syncUploadsNotesAndJournal() {
        val rig = Rig()
        runBlocking {
            rig.harness.store.addNote(Note(text = "купить хлеб", createdAtMillis = rig.harness.clock.nowMillis()))
        }
        rig.harness.say("Сколько шагов сегодня")
        rig.transport.on("/api/v1/sync/notes", """{"accepted":2,"updated":0,"ids":[1,2]}""")

        val reply = rig.harness.say("Синхронизируй заметки")

        assertTrue(reply is AgentReply.Done)
        val body = rig.transport.lastBody().orEmpty()
        assertTrue(body.contains("note-1"))
        assertTrue(body.contains("journal-"))
        assertTrue(body.contains("купить хлеб"))
    }

    @Test
    fun importWithoutStatementFailsHonestly() {
        val rig = Rig()

        val reply = rig.harness.say("Импортируй выписку")

        assertTrue(reply is AgentReply.Failed)
        assertTrue((reply as AgentReply.Failed).message.contains("выписк"))
        assertTrue(rig.transport.requests.isEmpty())
    }

    @Test
    fun importSendsChosenStatement() {
        val rig = Rig()
        rig.statements.csv = "Дата операции;Сумма;Валюта;Описание;Категория\n30.12.2026;-500,00;RUB;Такси;транспорт"
        rig.transport.on("/api/v1/finance/import", """{"imported":1,"duplicates":0,"skipped":0}""")

        val reply = rig.harness.say("Импортируй выписку")

        assertTrue(reply is AgentReply.Done)
        assertEquals("POST", rig.transport.lastMethod())
        assertTrue(rig.transport.lastBody().orEmpty().contains("Дата операции"))
    }

    @Test
    fun strictModeAsksBeforeWrite() {
        val rig = Rig()
        rig.harness.gateConfig.strict = true

        val ask = rig.harness.say("Добавь расход вручную: 500 рублей, такси")

        assertTrue(ask is AgentReply.AskConfirmation)
        assertEquals(2, (ask as AgentReply.AskConfirmation).level)
        assertTrue(rig.transport.requests.isEmpty())
    }

    @Test
    fun foreignPhraseDoesNotReachStage4() {
        val rig = Rig()

        val reply = rig.harness.say("Запусти тренировку языка на десять минут")

        assertTrue(reply is AgentReply.AskAgain)
        assertTrue(rig.transport.requests.isEmpty())
    }
}
