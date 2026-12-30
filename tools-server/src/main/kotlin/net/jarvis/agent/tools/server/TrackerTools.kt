package net.jarvis.agent.tools.server

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import net.jarvis.agent.server.JarvisServerClient
import net.jarvis.agent.server.ServerResult

/** Показатели трекера за дату: шаги, сон, вес, пульс, калории. */
data class TrackerMetrics(
    val date: String,
    val steps: Int? = null,
    val sleepHours: Double? = null,
    val weightKg: Double? = null,
    val pulse: Int? = null,
    val calories: Double? = null,
    val device: String = "",
)

/** Что ответил источник показателей: данные, нет устройства, нет данных или сбой. */
sealed class TrackerReading {
    data class Data(val metrics: TrackerMetrics) : TrackerReading()
    object NotConnected : TrackerReading()
    object Empty : TrackerReading()
    data class Failed(val reason: String) : TrackerReading()
}

/**
 * Источник показателей трекера: на телефоне это может быть адаптер носимого
 * устройства или Health Connect, в тестах — двойник. Пока источника нет,
 * инструмент честно говорит «Носимое устройство не подключено.».
 */
interface TrackerSource {
    suspend fun read(date: String): TrackerReading
}

/** Заглушка приложения: носимого устройства нет, показателей нет. */
object NoTrackerSource : TrackerSource {
    override suspend fun read(date: String): TrackerReading = TrackerReading.NotConnected
}

/**
 * HTTP-реализация источника: читает уже сохранённые за дату показатели с
 * сервера (GET /api/v1/tracker/metrics?from=&to=). Нужна для тонкого клиента
 * и проверки тракта на мок-клиенте; шаги — накопительный счётчик, поэтому
 * берём максимум за день, остальное — последнее по времени значение.
 */
class HttpTrackerPort(private val client: JarvisServerClient) : TrackerSource {

    override suspend fun read(date: String): TrackerReading {
        val query = mapOf("from" to date, "to" to date, "limit" to "1000")
        return when (val result = client.get("/api/v1/tracker/metrics", query)) {
            is ServerResult.Failed -> TrackerReading.Failed(result.failure.message())
            is ServerResult.Ok -> parse(result.value, date)
        }
    }

    private fun parse(json: JsonValue, date: String): TrackerReading {
        val items = json.getArray("items").orEmpty()
        var steps: Int? = null
        var sleep: Double? = null
        var weight: Double? = null
        var pulse: Int? = null
        var calories: Double? = null
        var device = ""
        val latestAt = HashMap<String, String>()
        for (item in items) {
            val kind = item.getString("kind")?.trim()?.lowercase().orEmpty()
            val value = item.get("value")?.asNum() ?: continue
            val at = item.getString("at").orEmpty()
            if (device.isEmpty()) device = item.getString("device").orEmpty()
            when (kind) {
                "steps" -> {
                    val v = value.toInt()
                    val prev = steps
                    if (prev == null || v > prev) steps = v
                }
                "sleep" -> if (isLatest(kind, at, latestAt)) sleep = value
                "weight" -> if (isLatest(kind, at, latestAt)) weight = value
                "pulse" -> if (isLatest(kind, at, latestAt)) pulse = value.toInt()
                "calories" -> if (isLatest(kind, at, latestAt)) calories = value
            }
        }
        if (steps == null && sleep == null && weight == null && pulse == null && calories == null) {
            return TrackerReading.Empty
        }
        return TrackerReading.Data(TrackerMetrics(date, steps, sleep, weight, pulse, calories, device))
    }

    private fun isLatest(kind: String, at: String, latestAt: MutableMap<String, String>): Boolean {
        val previous = latestAt[kind]
        if (previous == null || at > previous) {
            latestAt[kind] = at
            return true
        }
        return false
    }
}

/**
 * «Отправь показатели трекера»: забирает показатели за дату из источника и
 * отправляет каждый на POST /api/v1/tracker/metrics. Без голосовой команды
 * (announced = false): это служебный шаг, а не фраза владельца.
 */
class TrackerReportTool(
    client: JarvisServerClient,
    private val source: TrackerSource = NoTrackerSource,
    private val clock: Clock = SystemClock,
) : ServerTool(
    ToolSpec(
        id = "tracker.report",
        title = "отправить показатели трекера",
        category = ToolCategory.HEALTH,
        args = ArgsSchema.of(ArgField("date", ArgType.TEXT, required = false)),
        level = { _, _ -> 1 },
        offline = false,
        announced = false,
    ),
    client,
) {

    override fun describe(args: Args): String = "отправить показатели трекера на сервер"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val date = args.text("date")?.trim().orEmpty().ifEmpty { PeriodAnchor.today(clock).toString() }
        return when (val reading = source.read(date)) {
            is TrackerReading.NotConnected -> refuse("Носимое устройство не подключено.", "not_connected")
            is TrackerReading.Empty -> ok("Нет показателей трекера за " + date + ".", mapOf("date" to date, "count" to "0"))
            is TrackerReading.Failed -> refuse("Не получилось прочитать показатели трекера: " + reading.reason + ".", "failed")
            is TrackerReading.Data -> send(reading.metrics, date)
        }
    }

    private suspend fun send(metrics: TrackerMetrics, date: String): ToolResult {
        val values = ArrayList<Pair<MetricOut, String>>()
        metrics.steps?.let { values += MetricOut("steps", it.toDouble(), "steps") to ("шаги " + it) }
        metrics.sleepHours?.let { values += MetricOut("sleep", it, "h") to ("сон " + Say.hours(it)) }
        metrics.weightKg?.let { values += MetricOut("weight", it, "kg") to ("вес " + Say.number(it) + " кг") }
        metrics.pulse?.let { values += MetricOut("pulse", it.toDouble(), "bpm") to ("пульс " + it) }
        metrics.calories?.let { values += MetricOut("calories", it, "kcal") to ("калории " + Say.number(it)) }
        if (values.isEmpty()) {
            return ok("Нет показателей трекера за " + date + ".", mapOf("date" to date, "count" to "0"))
        }
        val sent = ArrayList<String>()
        for ((metric, label) in values) {
            val body = Json.obj(
                "device" to Json.str(metrics.device),
                "kind" to Json.str(metric.kind),
                "value" to Json.num(metric.value),
                "unit" to Json.str(metric.unit),
                "at" to Json.str(date),
                "source" to Json.str("tracker"),
            )
            when (val result = client.post("/api/v1/tracker/metrics", body)) {
                is ServerResult.Failed -> return failed(result)
                is ServerResult.Ok -> sent += label
            }
        }
        return ok(
            "Показатели трекера отправлены: " + sent.joinToString(", ") + ".",
            mapOf(
                "date" to date,
                "count" to sent.size.toString(),
                "kinds" to values.joinToString(",") { it.first.kind },
            ),
        )
    }

    private data class MetricOut(val kind: String, val value: Double, val unit: String)
}
