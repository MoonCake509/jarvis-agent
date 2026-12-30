package net.jarvis.agent.ui.analytics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.server.JarvisServerClient
import net.jarvis.agent.server.ServerResult

/**
 * Данные для экранов аналитики: клиент сервера, состояния загрузки и честные
 * сообщения об отказе. Сеть — в Dispatchers.IO, экран не блокируется.
 */
class AnalyticsLoader(private val client: JarvisServerClient) {

    suspend fun finance(period: String = "month"): FinanceState = withContext(Dispatchers.IO) {
        when (val summary = client.financeSummary(period)) {
            is ServerResult.Failed -> FinanceState.Failed(summary.failure.message())
            is ServerResult.Ok -> FinanceState.Ready(
                FinanceUiState.from(summary.value, dailyExpenses(summary.value.from, summary.value.to)),
            )
        }
    }

    suspend fun health(): HealthState = withContext(Dispatchers.IO) {
        when (val summary = client.healthSummary()) {
            is ServerResult.Failed -> HealthState.Failed(summary.failure.message())
            is ServerResult.Ok -> HealthState.Ready(
                HealthUiState.from(
                    summary = summary.value,
                    steps = client.steps("week").valueOrNull(),
                    sleep = client.sleep("week").valueOrNull(),
                    weight = client.weight("month").valueOrNull(),
                ),
            )
        }
    }

    suspend fun mail(query: String = ""): MailState = withContext(Dispatchers.IO) {
        val params = mutableMapOf("limit" to MAIL_LIMIT.toString())
        if (query.isNotBlank()) params["query"] = query.trim()
        when (val messages = client.mailMessages(params)) {
            is ServerResult.Failed -> MailState.Failed(messages.failure.message())
            is ServerResult.Ok -> MailState.Ready(MailUiState.from(query.trim(), messages.value))
        }
    }

    /** Расходы по дням: операции за период, отрицательные суммы — расходы. */
    private fun dailyExpenses(from: String, to: String): List<TrendPoint> {
        val json = client.get(
            "/api/v1/finance/transactions",
            mapOf("from" to from, "to" to to, "limit" to TRANSACTION_LIMIT.toString()),
        ).valueOrNull() ?: return emptyList()
        val byDate = LinkedHashMap<String, Double>()
        for (item in json.getArray("items").orEmpty()) {
            val amount = item.get("amount")?.asNum() ?: continue
            if (amount >= 0.0) continue
            val date = item.getString("date") ?: continue
            byDate[date] = (byDate[date] ?: 0.0) - amount
        }
        return byDate.entries.sortedBy { it.key }.map { TrendPoint(it.key, it.value) }
    }

    private companion object {
        const val MAIL_LIMIT = 50
        const val TRANSACTION_LIMIT = 500
    }
}
