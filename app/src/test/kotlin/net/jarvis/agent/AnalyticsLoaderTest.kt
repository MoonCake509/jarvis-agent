package net.jarvis.agent

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.server.CategoryAmount
import net.jarvis.agent.server.FinanceSummary
import net.jarvis.agent.server.ServerFailure
import net.jarvis.agent.server.TransportResult
import net.jarvis.agent.ui.analytics.AnalyticsLoader
import net.jarvis.agent.ui.analytics.FinanceState
import net.jarvis.agent.ui.analytics.FinanceUiState
import net.jarvis.agent.ui.analytics.Format
import net.jarvis.agent.ui.analytics.HealthState
import net.jarvis.agent.ui.analytics.HealthUiState
import net.jarvis.agent.ui.analytics.MailState
import net.jarvis.agent.ui.analytics.MailUiState
import net.jarvis.agent.ui.analytics.TrendPoint
import net.jarvis.agent.server.HealthSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Экраны аналитики: сборка состояния из ответов сервера и честные отказы. */
class AnalyticsLoaderTest {

    private val summary = """
        {"period":{"label":"декабрь 2026","from":"2026-12-01","to":"2026-12-30"},
         "total":1500.0,"count":4,
         "by_category":[{"category":"кафе","amount":1000.0,"share":0.66},{"category":"такси","amount":500.0,"share":0.34}],
         "previous":{"total":1200.0,"delta":300.0,"delta_pct":25.0}}
    """.trimIndent()

    private val transactions = """
        {"items":[
          {"date":"2026-12-02","amount":-500.0,"category":"такси"},
          {"date":"2026-12-02","amount":-300.0,"category":"кафе"},
          {"date":"2026-12-01","amount":-200.0,"category":"кафе"},
          {"date":"2026-12-03","amount":1000.0,"category":"зарплата"}
        ],"total":4}
    """.trimIndent()

    private fun loader(transport: FakeServerTransport) = AnalyticsLoader(fakeServerClient(transport))

    @Test
    fun financeAggregatesDailyExpenses() = runBlocking {
        val transport = FakeServerTransport()
            .on("/api/v1/finance/summary", summary)
            .on("/api/v1/finance/transactions", transactions)

        val state = loader(transport).finance("month")

        assertTrue(state is FinanceState.Ready)
        val value = (state as FinanceState.Ready).value
        assertEquals("декабрь 2026", value.label)
        assertEquals(1500.0, value.total, 0.001)
        assertEquals(2, value.categories.size)
        assertEquals("кафе", value.categories.first().category)
        assertEquals(66.0, value.categories.first().sharePercent, 0.001)
        assertEquals(25.0, value.deltaPercent!!, 0.001)
        assertEquals(listOf("2026-12-01", "2026-12-02"), value.trend.map { it.date })
        assertEquals(listOf(200.0, 800.0), value.trend.map { it.value })
        val query = transport.queryOf("/api/v1/finance/transactions")
        assertTrue(query.contains("from=2026-12-01"))
        assertTrue(query.contains("to=2026-12-30"))
    }

    @Test
    fun financeSurvivesMissingTransactions() = runBlocking {
        val transport = FakeServerTransport()
            .on("/api/v1/finance/summary", summary)
            .onResult("/api/v1/finance/transactions", TransportResult.Network("ConnectException"))

        val state = loader(transport).finance("month")

        assertTrue(state is FinanceState.Ready)
        assertTrue((state as FinanceState.Ready).value.trend.isEmpty())
    }

    @Test
    fun financeFailureIsHonest() = runBlocking {
        val transport = FakeServerTransport().onResult("/api/v1/finance/summary", TransportResult.Timeout)

        val state = loader(transport).finance("month")

        assertTrue(state is FinanceState.Failed)
        assertEquals(ServerFailure.Timeout.message(), (state as FinanceState.Failed).message)
    }

    @Test
    fun healthCollectsTrends() = runBlocking {
        val transport = FakeServerTransport()
            .on(
                "/api/v1/health/summary",
                """{"date":"2026-12-30","steps":8421,"sleep_hours":7.5,"weight_kg":78.0,"pulse_avg":64,"calories":540.0,"water_ml":500}""",
            )
            .on(
                "/api/v1/health/steps",
                """{"period":{"label":"неделя"},"total":15421.0,"average":7710.5,"days":[{"date":"2026-12-29","steps":7000},{"date":"2026-12-30","steps":8421}]}""",
            )
            .on(
                "/api/v1/health/sleep",
                """{"period":{"label":"неделя"},"total":7.5,"average":7.5,"days":[{"date":"2026-12-30","hours":7.5}]}""",
            )
            .on(
                "/api/v1/health/weight",
                """{"period":{"label":"месяц"},"current":78.0,"start":80.0,"delta":-2.0,"points":[{"date":"2026-12-01","kg":80.0},{"date":"2026-12-30","kg":78.0}]}""",
            )

        val state = loader(transport).health()

        assertTrue(state is HealthState.Ready)
        val value = (state as HealthState.Ready).value
        assertEquals(8421, value.steps)
        assertEquals(7.5, value.sleepHours, 0.001)
        assertEquals(78.0, value.weightKg!!, 0.001)
        assertEquals(2, value.stepsTrend.size)
        assertEquals(8421.0, value.stepsTrend.last().value, 0.001)
        assertEquals(1, value.sleepTrend.size)
        assertEquals(2, value.weightTrend.size)
        assertEquals(-2.0, value.weightDelta!!, 0.001)
    }

    @Test
    fun healthWithoutSeriesStillShowsDay() = runBlocking {
        val transport = FakeServerTransport()
            .on(
                "/api/v1/health/summary",
                """{"date":"2026-12-30","steps":100,"sleep_hours":0.0,"calories":0.0,"water_ml":0}""",
            )

        val state = loader(transport).health()

        assertTrue(state is HealthState.Ready)
        val value = (state as HealthState.Ready).value
        assertEquals(100, value.steps)
        assertTrue(value.stepsTrend.isEmpty())
        assertTrue(value.sleepTrend.isEmpty())
        assertTrue(value.weightTrend.isEmpty())
    }

    @Test
    fun healthFailureIsHonest() = runBlocking {
        val transport = FakeServerTransport().onResult("/api/v1/health/summary", TransportResult.Network("ConnectException"))

        val state = loader(transport).health()

        assertTrue(state is HealthState.Failed)
        assertEquals(ServerFailure.Network("x").message(), (state as HealthState.Failed).message)
    }

    @Test
    fun mailPassesQueryAndCountsUnread() = runBlocking {
        val transport = FakeServerTransport().on(
            "/api/v1/mail/messages",
            """{"items":[
              {"id":"1","from":"bank@example.com","subject":"Выписка","date":"2026-12-30","unread":true,"has_attachments":true,"snippet":"Счёт"},
              {"id":"2","from":"friend@example.com","subject":"Привет","date":"2026-12-29","unread":false,"has_attachments":false,"snippet":""}
            ],"total":2}""",
        )

        val state = loader(transport).mail("банк")

        assertTrue(state is MailState.Ready)
        val value = (state as MailState.Ready).value
        assertEquals("банк", value.query)
        assertEquals(2, value.messages.size)
        assertEquals(1, value.unread)
        assertEquals("Выписка", value.messages.first().subject)
        assertTrue(transport.queryOf("/api/v1/mail/messages").contains("query="))
    }

    @Test
    fun financeStateSortsCategoriesByAmount() {
        val state = FinanceUiState.from(
            FinanceSummary(
                label = "месяц",
                from = "2026-12-01",
                to = "2026-12-30",
                total = 1500.0,
                count = 4,
                byCategory = listOf(CategoryAmount("такси", 500.0, 0.34), CategoryAmount("кафе", 1000.0, 0.66)),
                previousTotal = 1200.0,
                delta = 300.0,
                deltaPct = 25.0,
            ),
            listOf(TrendPoint("2026-12-01", 200.0)),
        )

        assertEquals(listOf("кафе", "такси"), state.categories.map { it.category })
        assertEquals(66.0, state.categories.first().sharePercent, 0.001)
        assertEquals(1, state.trend.size)
    }

    @Test
    fun healthStateWithoutSeriesHasEmptyTrends() {
        val state = HealthUiState.from(
            HealthSummary("2026-12-30", 100, 0.0, null, null, 0.0, 0),
            null,
            null,
            null,
        )

        assertTrue(state.stepsTrend.isEmpty())
        assertTrue(state.weightTrend.isEmpty())
        assertEquals(null, state.weightDelta)
    }

    @Test
    fun mailStateCountsUnread() {
        val state = MailUiState.from("", emptyList())

        assertEquals(0, state.unread)
        assertTrue(state.messages.isEmpty())
    }

    @Test
    fun formatSpeaksRussian() {
        assertEquals("1 500 ₽", Format.money(1500.0))
        assertEquals("7,5", Format.number(7.5))
        assertEquals("7", Format.number(7.0))
        assertEquals("12,5%", Format.percent(12.5))
        assertEquals("7,5 ч", Format.hours(7.5))
        assertEquals("30.12", Format.date("2026-12-30"))
        assertEquals("30.12", Format.date("2026-12-30T10:00:00"))
        assertEquals("не дата", Format.date("не дата"))
    }
}
