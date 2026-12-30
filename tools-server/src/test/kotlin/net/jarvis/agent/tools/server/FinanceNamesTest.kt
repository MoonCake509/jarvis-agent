package net.jarvis.agent.tools.server

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Сверка названий: речь даёт падежные формы, сервер — канонические. */
class FinanceNamesTest {

    private fun args(vararg pairs: Pair<String, ArgValue>) = Args.of(*pairs)

    private val budget = """
        {"month":"2026-12","items":[
          {"category":"еда","limit":10000.0,"spent":4000.0,"remaining":6000.0,"exceeded":false},
          {"category":"рестораны","limit":5000.0,"spent":5500.0,"remaining":-500.0,"exceeded":true}
        ]}
    """.trimIndent()

    private val summary = """
        {"period":{"label":"декабрь 2026"},"total":900.0,"count":2,
         "by_category":[{"category":"рестораны","amount":900.0,"share":1.0}]}
    """.trimIndent()

    private val bills = """{"items":[{"name":"Интернет","amount":900.0,"due_date":"2027-01-05","paid":false}]}"""

    @Test
    fun budgetCheckAcceptsCaseForm() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/budget", budget)
        val result = FinanceBudgetCheckTool(fakeClient(transport))
            .execute(args("category" to ArgValue.Text("еду")), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("не превышен"))
    }

    @Test
    fun budgetCheckAcceptsGenitiveForm() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/budget", budget)
        val result = FinanceBudgetCheckTool(fakeClient(transport))
            .execute(args("category" to ArgValue.Text("ресторанов")), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("превышен"))
        assertFalse(result.message.contains("не превышен"))
    }

    @Test
    fun budgetCheckRefusesUnrelatedCategory() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/budget", budget)
        val result = FinanceBudgetCheckTool(fakeClient(transport))
            .execute(args("category" to ArgValue.Text("вода")), "u1")

        assertFalse(result.ok)
        assertEquals("budget_not_set", result.failure)
    }

    @Test
    fun spentAcceptsCaseForm() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/summary", summary)
        val result = FinanceSpentTool(fakeClient(transport))
            .execute(args("period" to ArgValue.Text("month"), "category" to ArgValue.Text("ресторанов")), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("рестораны"))
        assertTrue(result.message.contains("900"))
    }

    @Test
    fun spentReportsAbsenceForUnrelatedCategory() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/summary", summary)
        val result = FinanceSpentTool(fakeClient(transport))
            .execute(args("period" to ArgValue.Text("month"), "category" to ArgValue.Text("аптека")), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("трат не было"))
    }

    @Test
    fun billDueAcceptsCaseForm() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/bills", bills)
        val result = FinanceBillDueTool(fakeClient(transport))
            .execute(args("name" to ArgValue.Text("интернета")), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("2027-01-05"))
    }

    @Test
    fun remindBillAcceptsCaseForm() = runBlocking {
        val transport = FakeTransport().on("/api/v1/finance/bills", bills)
        val reminders = FakeReminderPort()
        val result = FinanceRemindBillTool(fakeClient(transport), reminders)
            .execute(args("name" to ArgValue.Text("интернета")), "u1")

        assertTrue(result.ok)
        assertEquals(1, reminders.created.size)
    }

    @Test
    fun nameMatchHandlesFormsAndTypos() {
        assertTrue(NameMatch.matches("ресторан", "ресторан"))
        assertTrue(NameMatch.matches("Рестораны", "ресторанов"))
        assertTrue(NameMatch.matches("еда", "еду"))
        assertTrue(NameMatch.matches("интернет", "интернета"))
        assertTrue(NameMatch.matches("такси", "такси"))
        assertTrue(NameMatch.matches("кафе", "кафе"))
        assertFalse(NameMatch.matches("еда", "вода"))
        assertFalse(NameMatch.matches("аптека", "рестораны"))
        assertFalse(NameMatch.matches("", "еда"))
        assertFalse(NameMatch.matches("еда", ""))
    }
}