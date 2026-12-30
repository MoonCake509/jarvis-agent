package net.jarvis.agent.server

import net.jarvis.agent.core.JsonValue

/** Сумма по категории в сводке расходов. */
data class CategoryAmount(val category: String, val amount: Double, val share: Double)

/** Сводка по финансам за период: total, разбивка по категориям и сравнение с прошлым периодом. */
data class FinanceSummary(
    val label: String,
    val from: String,
    val to: String,
    val total: Double,
    val count: Int,
    val byCategory: List<CategoryAmount>,
    val previousTotal: Double?,
    val delta: Double?,
    val deltaPct: Double?,
)

/** Сводка за день: шаги, сон, вес, пульс, калории и вода. */
data class HealthSummary(
    val date: String,
    val steps: Int,
    val sleepHours: Double,
    val weightKg: Double?,
    val pulseAvg: Int?,
    val calories: Double,
    val waterMl: Int,
)

/** Письмо в списке: без тела, только заголовок и признаки. */
data class MailMessage(
    val id: String,
    val from: String,
    val subject: String,
    val date: String,
    val unread: Boolean,
    val hasAttachments: Boolean,
    val snippet: String,
)

/** Точка графика: дата и значение. */
data class SeriesPoint(val date: String, val value: Double)

/** Ряд за период: всего, среднее и точки по дням. */
data class Series(val label: String, val total: Double, val average: Double, val points: List<SeriesPoint>)

/** Прогресс веса: текущий, начальный и разница. */
data class WeightProgress(val label: String, val current: Double?, val start: Double?, val delta: Double?, val points: List<SeriesPoint>)

internal object Models {

    fun financeSummary(json: JsonValue): FinanceSummary {
        val period = json.get("period")
        val previous = json.get("previous")
        return FinanceSummary(
            label = period?.getString("label") ?: "",
            from = period?.getString("from") ?: "",
            to = period?.getString("to") ?: "",
            total = json.get("total")?.asNum() ?: 0.0,
            count = json.get("count")?.asNum()?.toInt() ?: 0,
            byCategory = json.getArray("by_category").orEmpty().map { item ->
                CategoryAmount(
                    category = item.getString("category") ?: "прочее",
                    amount = item.get("amount")?.asNum() ?: 0.0,
                    share = item.get("share")?.asNum() ?: 0.0,
                )
            },
            previousTotal = previous?.get("total")?.asNum(),
            delta = previous?.get("delta")?.asNum(),
            deltaPct = previous?.get("delta_pct")?.asNum(),
        )
    }

    fun healthSummary(json: JsonValue): HealthSummary = HealthSummary(
        date = json.getString("date") ?: "",
        steps = json.get("steps")?.asNum()?.toInt() ?: 0,
        sleepHours = json.get("sleep_hours")?.asNum() ?: 0.0,
        weightKg = json.get("weight_kg")?.asNum(),
        pulseAvg = json.get("pulse_avg")?.asNum()?.toInt(),
        calories = json.get("calories")?.asNum() ?: 0.0,
        waterMl = json.get("water_ml")?.asNum()?.toInt() ?: 0,
    )

    fun mailMessages(json: JsonValue): List<MailMessage> =
        json.getArray("items").orEmpty().map { item ->
            MailMessage(
                id = item.getString("id") ?: "",
                from = item.getString("from") ?: "",
                subject = item.getString("subject") ?: "",
                date = item.getString("date") ?: "",
                unread = item.getBool("unread") ?: false,
                hasAttachments = item.getBool("has_attachments") ?: false,
                snippet = item.getString("snippet") ?: "",
            )
        }

    fun series(json: JsonValue, valueKey: String): Series {
        val period = json.get("period")
        return Series(
            label = period?.getString("label") ?: "",
            total = json.get("total")?.asNum() ?: 0.0,
            average = json.get("average")?.asNum() ?: 0.0,
            points = json.getArray("days").orEmpty().map { day ->
                SeriesPoint(day.getString("date") ?: "", day.get(valueKey)?.asNum() ?: 0.0)
            },
        )
    }

    fun weight(json: JsonValue): WeightProgress {
        val period = json.get("period")
        return WeightProgress(
            label = period?.getString("label") ?: "",
            current = json.get("current")?.asNum(),
            start = json.get("start")?.asNum(),
            delta = json.get("delta")?.asNum(),
            points = json.getArray("points").orEmpty().map { point ->
                SeriesPoint(point.getString("date") ?: "", point.get("kg")?.asNum() ?: 0.0)
            },
        )
    }

    fun pulse(json: JsonValue): Series {
        val period = json.get("period")
        return Series(
            label = period?.getString("label") ?: "",
            total = json.get("max")?.asNum() ?: 0.0,
            average = json.get("average")?.asNum() ?: 0.0,
            points = json.getArray("points").orEmpty().map { point ->
                SeriesPoint(point.getString("date") ?: "", point.get("bpm")?.asNum() ?: 0.0)
            },
        )
    }
}