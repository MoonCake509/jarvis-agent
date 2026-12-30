package net.jarvis.agent.tools.server

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.server.ServerFailure
import net.jarvis.agent.server.TransportResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FinanceToolsTest {

    private val summary = """
        {"period":{"label":"декабрь 2026","from":"2026-12-01","to":"2026-12-30"},
         "total":1500.0,"count":4,
         "by_category":[{"category":"кафе","amount":1000.0,"share":0.66},{"category":"такси","amount":500.0,"share":0.34}],
         "previous":{"total":1200.0,"delta":300.0,"delta_pct":25.0}}
    """.trimIndent()

    private val emptySummary = """{"period":{"label":"декабрь 2026"},"total":0.0,"count":0,"by_category":[]}"""

    private fun args(vararg pairs: Pair<String, ArgValue>) = Args.of(*pairs)

    @Test
    fun showOpensScreenAndSpeaksTotal() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/summary", summary)
        val opener = FakeOpener()
        val result = FinanceShowTool(fakeClient(transport), opener).execute(args("period" to ArgValue.Text("month")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("рублей"))
        assertEquals("1500.0", result.data["total"])
        assertEquals(listOf(ScreenOpener.FINANCE), opener.opened)
    }

    @Test
    fun showUsesPeriodLabel() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/summary", summary)
        val result = FinanceShowTool(fakeClient(transport), FakeOpener()).execute(Args.EMPTY, "u1")
        assertTrue(result.message.contains("декабрь 2026"))
        assertTrue(transport.queryOf("/api/v1/finance/summary").contains("period=month"))
    }

    @Test
    fun showFailsWhenServerIsDown() = runBlocking {
        val transport = FakeTransport().onResult("/api/v1/finance/summary", TransportResult.Network("ConnectException"))
        val opener = FakeOpener()
        val result = FinanceShowTool(fakeClient(transport), opener).execute(Args.EMPTY, "u1")
        assertFalse(result.ok)
        assertEquals("server:network", result.failure)
        assertTrue(opener.opened.isEmpty())
    }

    @Test
    fun showPassesAnchorForPreviousPeriod() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/summary", summary)
        FinanceShowTool(fakeClient(transport), FakeOpener())
            .execute(args("period" to ArgValue.Text("month"), "previous" to ArgValue.Flag(true)), "u1")
        assertTrue(transport.queryOf("/api/v1/finance/summary").contains("date="))
    }

    @Test
    fun spentWithCategory() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/summary", summary)
        val result = FinanceSpentTool(fakeClient(transport))
            .execute(args("period" to ArgValue.Text("week"), "category" to ArgValue.Text("кафе")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("кафе"))
        assertTrue(result.message.contains(Say.money(1000.0)))
    }

    @Test
    fun spentWithoutCategory() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/summary", summary)
        val result = FinanceSpentTool(fakeClient(transport)).execute(args("period" to ArgValue.Text("yesterday")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("вчера"))
    }

    @Test
    fun spentUnknownCategoryIsHonest() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/summary", summary)
        val result = FinanceSpentTool(fakeClient(transport))
            .execute(args("period" to ArgValue.Text("month"), "category" to ArgValue.Text("кино")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("трат не было"))
    }

    @Test
    fun categoriesSpeakTop() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/summary", summary)
        val result = FinanceCategoriesTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("кафе"))
        assertTrue(result.message.contains("такси"))
    }

    @Test
    fun categoriesEmpty() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/summary", emptySummary)
        val result = FinanceCategoriesTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.message.contains("нет"))
    }

    @Test
    fun compareSpeaksDelta() = runBlocking {
        val body = """{"current":{"total":1500.0},"previous":{"total":1200.0},"delta":{"total":300.0,"delta_pct":25.0}}"""
        val transport = FakeTransport().on("/api/v1/finance/compare", body)
        val result = FinanceCompareTool(fakeClient(transport)).execute(args("period" to ArgValue.Text("month")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("больше"))
    }

    @Test
    fun subscriptionsList() = runBlocking {
        val body = """{"items":[{"id":1,"name":"музыка","amount":299.0,"period":"month","next_charge":"2027-01-15","active":true}]}"""
        val transport = FakeTransport().on("/api/v1/finance/subscriptions", body)
        val result = FinanceSubscriptionsTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("музыка"))
        assertTrue(result.message.contains("2027-01-15"))
    }

    @Test
    fun subscriptionsEmpty() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/subscriptions", """{"items":[]}""")
        val result = FinanceSubscriptionsTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.message.contains("нет"))
    }

    @Test
    fun untilSalarySpeaksDaysAndMoney() = runBlocking {
        val body = """{"next_salary_date":"2027-01-10","days_left":11,"balance":50000.0,"left":12000.0,"daily_budget":1090.9,"currency":"RUB"}"""
        val transport = FakeTransport().on("/api/v1/finance/until-salary", body)
        val result = FinanceUntilSalaryTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("11"))
        assertTrue(result.message.contains("2027-01-10"))
    }

    @Test
    fun billDueFound() = runBlocking {
        val body = """{"items":[{"id":1,"name":"интернет","amount":900.0,"due_date":"2027-01-05","days_left":6,"paid":false}]}"""
        val transport = FakeTransport().on("/api/v1/finance/bills", body)
        val result = FinanceBillDueTool(fakeClient(transport)).execute(args("name" to ArgValue.Text("интернет")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("2027-01-05"))
    }

    @Test
    fun billDueNotFound() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/bills", """{"items":[]}""")
        val result = FinanceBillDueTool(fakeClient(transport)).execute(args("name" to ArgValue.Text("интернет")), "u1")
        assertFalse(result.ok)
        assertEquals("bill_not_found", result.failure)
    }

    @Test
    fun billAlreadyPaid() = runBlocking {
        val body = """{"items":[{"id":1,"name":"интернет","amount":900.0,"due_date":"2027-01-05","paid":true}]}"""
        val transport = FakeTransport().on("/api/v1/finance/bills", body)
        val result = FinanceBillDueTool(fakeClient(transport)).execute(args("name" to ArgValue.Text("интернет")), "u1")
        assertTrue(result.message.contains("оплачен"))
    }

    @Test
    fun budgetExceeded() = runBlocking {
        val body = """{"month":"2026-12","items":[{"category":"еда","limit":10000.0,"spent":12000.0,"remaining":-2000.0,"exceeded":true}]}"""
        val transport = FakeTransport().on("/api/v1/finance/budget", body)
        val result = FinanceBudgetCheckTool(fakeClient(transport)).execute(args("category" to ArgValue.Text("еда")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("превышен"))
    }

    @Test
    fun budgetWithinLimit() = runBlocking {
        val body = """{"month":"2026-12","items":[{"category":"еда","limit":10000.0,"spent":4000.0,"remaining":6000.0,"exceeded":false}]}"""
        val transport = FakeTransport().on("/api/v1/finance/budget", body)
        val result = FinanceBudgetCheckTool(fakeClient(transport)).execute(args("category" to ArgValue.Text("еда")), "u1")
        assertTrue(result.message.contains("не превышен"))
    }

    @Test
    fun budgetNotSet() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/budget", """{"items":[]}""")
        val result = FinanceBudgetCheckTool(fakeClient(transport)).execute(args("category" to ArgValue.Text("еда")), "u1")
        assertFalse(result.ok)
        assertEquals("budget_not_set", result.failure)
    }

    @Test
    fun savingsSpeaksTotal() = runBlocking {
        val body = """{"year":2026,"total":120000.0,"by_month":[{"month":"2026-01","amount":10000.0}]}"""
        val transport = FakeTransport().on("/api/v1/finance/savings", body)
        val result = FinanceSavingsTool(fakeClient(transport), FixedClock(1_767_225_600_000L)).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("2026"))
        assertTrue(transport.queryOf("/api/v1/finance/savings").contains("year="))
    }

    @Test
    fun remindBillCreatesLocalReminder() = runBlocking {
        val body = """{"items":[{"id":1,"name":"интернет","amount":900.0,"due_date":"2027-01-05","paid":false}]}"""
        val transport = FakeTransport().on("/api/v1/finance/bills", body)
        val reminders = FakeReminderPort()
        val result = FinanceRemindBillTool(fakeClient(transport), reminders, FixedClock(1_767_225_600_000L))
            .execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertEquals(1, reminders.created.size)
        assertTrue(reminders.created[0].second.contains("интернет"))
    }

    @Test
    fun remindBillWithoutBills() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/bills", """{"items":[]}""")
        val reminders = FakeReminderPort()
        val result = FinanceRemindBillTool(fakeClient(transport), reminders, FixedClock(0L)).execute(Args.EMPTY, "u1")
        assertFalse(result.ok)
        assertTrue(reminders.created.isEmpty())
    }

    @Test
    fun remindBillReportsFailedReminder() = runBlocking {
        val body = """{"items":[{"id":1,"name":"интернет","amount":900.0,"due_date":"2027-01-05","paid":false}]}"""
        val transport = FakeTransport().on("/api/v1/finance/bills", body)
        val result = FinanceRemindBillTool(fakeClient(transport), FakeReminderPort(ok = false), FixedClock(0L))
            .execute(Args.EMPTY, "u1")
        assertFalse(result.ok)
        assertEquals("reminder_failed", result.failure)
    }

    @Test
    fun addExpenseSendsNegativeAmount() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/transactions", """{"id":7}""")
        val result = FinanceAddExpenseTool(fakeClient(transport), FixedClock(1_767_225_600_000L))
            .execute(args("amount" to ArgValue.Number(500L), "category" to ArgValue.Text("такси")), "u1")
        assertTrue(result.ok)
        assertEquals("POST", transport.lastMethod())
        val body = transport.lastBody()!!
        assertTrue(body.contains("\"amount\":-500"))
        assertTrue(body.contains("такси"))
        assertEquals("7", result.data["id"])
    }

    @Test
    fun addExpenseRejectsZero() = runBlocking {
        val transport = FakeTransport()
        val result = FinanceAddExpenseTool(fakeClient(transport)).execute(args("amount" to ArgValue.Number(0L)), "u1")
        assertFalse(result.ok)
        assertEquals("bad_amount", result.failure)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun addExpenseReportsServerError() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/transactions", "{}", 500)
        val result = FinanceAddExpenseTool(fakeClient(transport)).execute(args("amount" to ArgValue.Number(500L)), "u1")
        assertFalse(result.ok)
        assertTrue(result.failure!!.startsWith("server:"))
    }

    @Test
    fun importSendsCsv() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/import", """{"imported":12,"duplicates":2,"skipped":1}""")
        val source = FakeStatementSource("Дата операции;Сумма;Валюта;Описание;Категория")
        val result = FinanceImportTool(fakeClient(transport), source).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("12"))
        assertEquals("text/csv; charset=utf-8", transport.requests.last().headers["Content-Type"])
    }

    @Test
    fun importWithoutFileIsHonest() = runBlocking {
        val transport = FakeTransport()
        val result = FinanceImportTool(fakeClient(transport), FakeStatementSource(null)).execute(Args.EMPTY, "u1")
        assertFalse(result.ok)
        assertEquals("no_statement", result.failure)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun importWithEmptyFile() = runBlocking {
        val transport = FakeTransport()
        val result = FinanceImportTool(fakeClient(transport), FakeStatementSource("   ")).execute(Args.EMPTY, "u1")
        assertFalse(result.ok)
        assertEquals("empty_statement", result.failure)
    }

    @Test
    fun financeToolsRequireNetworkAndLevels() {
        val client = fakeClient(FakeTransport())
        val read = FinanceShowTool(client, FakeOpener())
        val write = FinanceAddExpenseTool(client)
        val device = DeviceState(locked = false, offline = true)
        assertFalse(read.spec.offline)
        assertEquals(0, read.spec.level(Args.EMPTY, device))
        assertEquals(1, write.spec.level(Args.EMPTY, device))
        assertEquals(ToolCategory.FINANCE, read.spec.category)
    }

    @Test
    fun moneyFormatting() {
        assertTrue(Say.money(1500.0).endsWith("рублей"))
        assertTrue(Say.money(1500.0).contains("500"))
        assertTrue(Say.money(0.5).contains("0"))
        assertEquals("1,5", Say.number(1.5))
        assertEquals("2", Say.number(2.0))
        assertTrue(Say.hours(7.5).endsWith("ч"))
        assertEquals("месяц", Say.period("month"))
        assertEquals("вчера", Say.period("yesterday"))
    }

    @Test
    fun serverFailureMessageReachesOwner() = runBlocking {
        val transport = FakeTransport().onResult("/api/v1/finance/summary", TransportResult.Timeout)
        val result = FinanceShowTool(fakeClient(transport), FakeOpener()).execute(Args.EMPTY, "u1")
        assertFalse(result.ok)
        assertEquals(ServerFailure.Timeout.message(), result.message)
    }
}