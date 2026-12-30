package net.jarvis.agent.ui.analytics

import net.jarvis.agent.server.FinanceSummary
import net.jarvis.agent.server.HealthSummary
import net.jarvis.agent.server.MailMessage
import net.jarvis.agent.server.Series
import net.jarvis.agent.server.WeightProgress

/** Точка графика: дата и значение. */
data class TrendPoint(val date: String, val value: Double)

/** Строка категории: название, сумма и доля в процентах. */
data class FinanceCategoryRow(val category: String, val amount: Double, val sharePercent: Double)

/** Экран «Финансы»: сводка за период, категории и динамика по дням. */
data class FinanceUiState(
    val label: String,
    val from: String,
    val to: String,
    val total: Double,
    val count: Int,
    val categories: List<FinanceCategoryRow>,
    val previousTotal: Double?,
    val deltaPercent: Double?,
    val trend: List<TrendPoint>,
) {
    companion object {
        fun from(summary: FinanceSummary, trend: List<TrendPoint>): FinanceUiState = FinanceUiState(
            label = summary.label,
            from = summary.from,
            to = summary.to,
            total = summary.total,
            count = summary.count,
            categories = summary.byCategory
                .sortedByDescending { it.amount }
                .map { FinanceCategoryRow(it.category, it.amount, it.share * 100.0) },
            previousTotal = summary.previousTotal,
            deltaPercent = summary.deltaPct,
            trend = trend,
        )
    }
}

/** Что показывает экран «Финансы»: данные, загрузку или честный отказ. */
sealed class FinanceState {
    object Loading : FinanceState()
    data class Failed(val message: String) : FinanceState()
    data class Ready(val value: FinanceUiState) : FinanceState()
}

/** Экран «Здоровье»: шаги, сон и вес. */
data class HealthUiState(
    val date: String,
    val steps: Int,
    val sleepHours: Double,
    val weightKg: Double?,
    val pulseAvg: Int?,
    val calories: Double,
    val waterMl: Int,
    val stepsTrend: List<TrendPoint>,
    val sleepTrend: List<TrendPoint>,
    val weightTrend: List<TrendPoint>,
    val weightDelta: Double?,
) {
    companion object {
        fun from(
            summary: HealthSummary,
            steps: Series?,
            sleep: Series?,
            weight: WeightProgress?,
        ): HealthUiState = HealthUiState(
            date = summary.date,
            steps = summary.steps,
            sleepHours = summary.sleepHours,
            weightKg = summary.weightKg,
            pulseAvg = summary.pulseAvg,
            calories = summary.calories,
            waterMl = summary.waterMl,
            stepsTrend = steps?.points.orEmpty().map { TrendPoint(it.date, it.value) },
            sleepTrend = sleep?.points.orEmpty().map { TrendPoint(it.date, it.value) },
            weightTrend = weight?.points.orEmpty().map { TrendPoint(it.date, it.value) },
            weightDelta = weight?.delta,
        )
    }
}

/** Что показывает экран «Здоровье»: данные, загрузку или честный отказ. */
sealed class HealthState {
    object Loading : HealthState()
    data class Failed(val message: String) : HealthState()
    data class Ready(val value: HealthUiState) : HealthState()
}

/** Строка письма в списке. */
data class MailRow(
    val id: String,
    val from: String,
    val subject: String,
    val date: String,
    val unread: Boolean,
    val hasAttachments: Boolean,
    val snippet: String,
)

/** Экран «Почта»: список писем и строка поиска. */
data class MailUiState(
    val query: String,
    val messages: List<MailRow>,
    val unread: Int,
) {
    companion object {
        fun from(query: String, messages: List<MailMessage>): MailUiState = MailUiState(
            query = query,
            messages = messages.map { message ->
                MailRow(
                    id = message.id,
                    from = message.from,
                    subject = message.subject,
                    date = message.date,
                    unread = message.unread,
                    hasAttachments = message.hasAttachments,
                    snippet = message.snippet,
                )
            },
            unread = messages.count { it.unread },
        )
    }
}

/** Что показывает экран «Почта»: данные, загрузку или честный отказ. */
sealed class MailState {
    object Loading : MailState()
    data class Failed(val message: String) : MailState()
    data class Ready(val value: MailUiState) : MailState()
}
