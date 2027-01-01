package net.jarvis.agent.health

import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolRegistry
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import java.time.ZoneId

/** Отказ источника превращается в честный ответ инструмента. */
internal fun <T> HealthResult<T>.toToolResult(ok: (T) -> ToolResult): ToolResult = when (this) {
    is HealthResult.Ok -> ok(value)
    is HealthResult.Unavailable -> ToolResult(
        ok = false,
        message = "Health Connect недоступен: установи или обнови приложение Health Connect.",
        failure = "not_available",
    )
    is HealthResult.NotPermitted -> ToolResult(
        ok = false,
        message = "Нет разрешения на чтение данных здоровья: выдай его в настройках.",
        failure = "not_permitted",
    )
    is HealthResult.Failed -> ToolResult(
        ok = false,
        message = "Не получилось прочитать данные здоровья: " + reason,
        failure = "failed",
    )
}

/** «Сколько шагов сегодня»: чтение, уровень 0. */
class HealthStepsTool(private val source: HealthSource) : Tool {

    private var last: Long = -1L

    override val spec = ToolSpec(
        id = "health.steps_today",
        title = "шаги за сегодня",
        category = ToolCategory.HEALTH,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "шаги за сегодня из Health Connect"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult =
        source.stepsToday().toToolResult { steps ->
            last = steps
            ToolResult(
                ok = true,
                message = HealthSummary.stepsText(steps),
                data = mapOf("steps" to steps.toString()),
            )
        }

    override suspend fun verify(args: Args): Boolean = last >= 0L && source.status() == HealthStatus.READY
}

/** «Сколько калорий сожжено сегодня»: чтение, уровень 0. */
class HealthCaloriesTool(private val source: HealthSource) : Tool {

    private var last: Long = -1L

    override val spec = ToolSpec(
        id = "health.calories_today",
        title = "калории за сегодня",
        category = ToolCategory.HEALTH,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "калории за сегодня из Health Connect"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult =
        source.caloriesToday().toToolResult { kilocalories ->
            last = Math.round(kilocalories)
            ToolResult(
                ok = true,
                message = HealthSummary.caloriesText(kilocalories),
                data = mapOf("kilocalories" to last.toString()),
            )
        }

    override suspend fun verify(args: Args): Boolean = last >= 0L && source.status() == HealthStatus.READY
}

/** «Как я спал»: чтение, уровень 0. */
class HealthSleepTool(
    private val source: HealthSource,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : Tool {

    private var last: SleepNight? = null

    override val spec = ToolSpec(
        id = "health.sleep_last",
        title = "последний сон",
        category = ToolCategory.HEALTH,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "последний сон из Health Connect"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult =
        source.lastSleep().toToolResult { night ->
            last = night
            ToolResult(
                ok = true,
                message = HealthSummary.sleepText(night, zone),
                data = mapOf("minutes" to ((night.endMillis - night.startMillis) / 60_000L).toString()),
            )
        }

    override suspend fun verify(args: Args): Boolean = last != null && source.status() == HealthStatus.READY
}

/** «Какой пульс»: чтение, уровень 0. */
class HealthHeartRateTool(private val source: HealthSource) : Tool {

    private var last: HeartRateSummary? = null

    override val spec = ToolSpec(
        id = "health.heart_rate_today",
        title = "пульс за сегодня",
        category = ToolCategory.HEALTH,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "пульс за сегодня из Health Connect"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult =
        source.heartRateToday().toToolResult { summary ->
            last = summary
            ToolResult(
                ok = true,
                message = HealthSummary.heartRateText(summary),
                data = mapOf("average" to summary.average.toString()),
            )
        }

    override suspend fun verify(args: Args): Boolean = last != null && source.status() == HealthStatus.READY
}

/** Зарегистрировать инструменты здоровья в реестре. */
fun registerHealth(registry: ToolRegistry, source: HealthSource, zone: ZoneId = ZoneId.systemDefault()) {
    registry.register(HealthStepsTool(source))
    registry.register(HealthCaloriesTool(source))
    registry.register(HealthSleepTool(source, zone))
    registry.register(HealthHeartRateTool(source))
}
