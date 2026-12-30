package net.jarvis.agent.tools.home

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.InverseAction
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Фабрика инструментов умного дома: 11 команд раздела 14. */
fun homeTools(hub: SmartHomeHub): List<Tool> = listOf(
    HomeLightTool(hub),
    HomeClimateTool(hub),
    HomeCoverTool(hub),
    HomeLockTool(hub),
    HomeGarageTool(hub),
    HomeSceneTool(hub),
    HomeAlarmTool(hub),
    HomeCameraTool(hub),
    HomeMediaTool(hub),
    HomeKettleTool(hub),
    HomeConsumptionTool(hub),
)

/**
 * Общая основа инструментов умного дома: выполнить действие через хаб,
 * превратить исход в ToolResult и запомнить, подтвердилось ли состояние.
 * verify() возвращает именно факт проверки из последнего execute, а не
 * «команда отправлена»: агент по нему решает, считать ли действие выполненным.
 */
abstract class HomeTool(
    final override val spec: ToolSpec,
    protected val hub: SmartHomeHub,
) : Tool {

    private val verifications = ConcurrentHashMap<String, Boolean>()

    protected abstract fun action(args: Args): HomeAction

    /** Проверка аргументов до обращения к хабу: явный отказ лучше выдумки. */
    protected open fun check(args: Args): HomeOutcome.Failed? = null

    /** Обратное действие с аргументами; null — отменять нечем. */
    protected open fun inverseOf(args: Args): InverseAction? = null

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        check(args)?.let { return fail(args, it.code, it.message) }
        val outcome = try {
            hub.perform(action(args))
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: Exception) {
            HomeOutcome.Failed("Не получилось выполнить команду: " + (e.message ?: e.javaClass.simpleName), "exception")
        }
        return when (outcome) {
            is HomeOutcome.Done -> {
                verifications[args.render()] = outcome.verified
                ToolResult(
                    ok = true,
                    message = outcome.message,
                    inverse = if (outcome.verified) inverseOf(args) else null,
                    data = mapOf(
                        "entity_id" to outcome.entityId,
                        "verified" to outcome.verified.toString(),
                    ),
                )
            }
            is HomeOutcome.NotConfigured -> fail(args, "not_configured", outcome.message)
            is HomeOutcome.NotFound -> fail(args, "not_found", outcome.message)
            is HomeOutcome.Failed -> fail(args, outcome.code, outcome.message)
        }
    }

    override suspend fun verify(args: Args): Boolean = verifications[args.render()] == true

    private fun fail(args: Args, code: String, message: String): ToolResult {
        verifications[args.render()] = false
        return ToolResult(ok = false, message = message, failure = code)
    }

    protected fun flipped(args: Args, name: String): Args {
        val current = args.flag(name) ?: false
        return args.with(name, ArgValue.Flag(!current))
    }
}

class HomeLightTool(hub: SmartHomeHub) : HomeTool(
    ToolSpec(
        id = "home.light",
        title = "свет",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(
            ArgField("on", ArgType.FLAG),
            ArgField("room", ArgType.TEXT, required = false),
            ArgField("all", ArgType.FLAG, required = false),
        ),
        level = { _, _ -> 1 },
        offline = false,
        allowedWhenLocked = false,
        inverse = "home.light",
    ),
    hub,
) {

    override fun action(args: Args): HomeAction = HomeAction.Light(
        room = args.text("room")?.trim()?.takeIf { it.isNotEmpty() },
        all = args.flag("all") ?: false,
        on = args.flag("on") ?: false,
    )

    override fun describe(args: Args): String {
        val verb = if (args.flag("on") == true) "включить" else "выключить"
        val room = args.text("room")?.trim().orEmpty()
        return when {
            args.flag("all") == true -> verb + " свет везде"
            room.isNotEmpty() -> verb + " свет в " + room
            else -> verb + " свет"
        }
    }

    override fun inverseOf(args: Args): InverseAction = InverseAction(spec.id, flipped(args, "on"))
}

class HomeClimateTool(hub: SmartHomeHub) : HomeTool(
    ToolSpec(
        id = "home.climate",
        title = "температура",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(
            ArgField("temperature", ArgType.NUMBER),
            ArgField("room", ArgType.TEXT, required = false),
        ),
        level = { _, _ -> 1 },
        offline = false,
        allowedWhenLocked = false,
    ),
    hub,
) {

    override fun check(args: Args): HomeOutcome.Failed? =
        if (args.number("temperature") == null) {
            HomeOutcome.Failed("Не понял, какую температуру поставить.", "missing_argument")
        } else {
            null
        }

    override fun action(args: Args): HomeAction = HomeAction.Climate(
        room = args.text("room")?.trim()?.takeIf { it.isNotEmpty() },
        temperature = (args.number("temperature") ?: 0L).toInt(),
    )

    override fun describe(args: Args): String {
        val temperature = args.number("temperature") ?: 0L
        val room = args.text("room")?.trim().orEmpty()
        val where = if (room.isEmpty()) "" else " в " + room
        return "установить температуру " + temperature + " градуса" + where
    }
}

class HomeCoverTool(hub: SmartHomeHub) : HomeTool(
    ToolSpec(
        id = "home.cover",
        title = "шторы",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(
            ArgField("action", ArgType.TEXT),
            ArgField("room", ArgType.TEXT, required = false),
        ),
        level = { _, _ -> 1 },
        offline = false,
        allowedWhenLocked = false,
        inverse = "home.cover",
    ),
    hub,
) {

    override fun check(args: Args): HomeOutcome.Failed? =
        if (normalizedAction(args) !in setOf("open", "close")) {
            HomeOutcome.Failed("Не понял, открыть или закрыть шторы.", "bad_action")
        } else {
            null
        }

    override fun action(args: Args): HomeAction = HomeAction.Cover(
        room = args.text("room")?.trim()?.takeIf { it.isNotEmpty() },
        open = normalizedAction(args) == "open",
    )

    override fun describe(args: Args): String {
        val verb = if (normalizedAction(args) == "open") "открыть" else "закрыть"
        val room = args.text("room")?.trim().orEmpty()
        return verb + " шторы" + (if (room.isEmpty()) "" else " в " + room)
    }

    override fun inverseOf(args: Args): InverseAction {
        val next = if (normalizedAction(args) == "open") "close" else "open"
        return InverseAction(spec.id, args.with("action", ArgValue.Text(next)))
    }

    private fun normalizedAction(args: Args): String =
        args.text("action")?.trim()?.lowercase(Locale.ROOT).orEmpty()
}

class HomeLockTool(hub: SmartHomeHub) : HomeTool(
    ToolSpec(
        id = "home.lock",
        title = "замок",
        category = ToolCategory.SECURITY,
        args = ArgsSchema.of(
            ArgField("action", ArgType.TEXT),
            ArgField("room", ArgType.TEXT, required = false),
        ),
        level = { _, _ -> 3 },
        offline = false,
        allowedWhenLocked = false,
        inverse = "home.lock",
    ),
    hub,
) {

    override fun check(args: Args): HomeOutcome.Failed? =
        if (normalizedAction(args) !in setOf("lock", "unlock")) {
            HomeOutcome.Failed("Не понял, запереть или отпереть дверь.", "bad_action")
        } else {
            null
        }

    override fun action(args: Args): HomeAction = HomeAction.Lock(
        room = args.text("room")?.trim()?.takeIf { it.isNotEmpty() },
        lock = normalizedAction(args) == "lock",
    )

    override fun describe(args: Args): String {
        val room = args.text("room")?.trim().orEmpty()
        val locking = normalizedAction(args) == "lock"
        return when {
            locking && room.isEmpty() -> "запереть входную дверь"
            locking -> "запереть дверь в " + room
            room.isEmpty() -> "отпереть входную дверь"
            else -> "отпереть дверь в " + room
        }
    }

    override fun inverseOf(args: Args): InverseAction {
        val next = if (normalizedAction(args) == "lock") "unlock" else "lock"
        return InverseAction(spec.id, args.with("action", ArgValue.Text(next)))
    }

    private fun normalizedAction(args: Args): String =
        args.text("action")?.trim()?.lowercase(Locale.ROOT).orEmpty()
}

class HomeGarageTool(hub: SmartHomeHub) : HomeTool(
    ToolSpec(
        id = "home.garage",
        title = "гараж",
        category = ToolCategory.SECURITY,
        args = ArgsSchema.of(ArgField("action", ArgType.TEXT)),
        level = { _, _ -> 3 },
        offline = false,
        allowedWhenLocked = false,
        inverse = "home.garage",
    ),
    hub,
) {

    override fun check(args: Args): HomeOutcome.Failed? =
        if (normalizedAction(args) !in setOf("open", "close")) {
            HomeOutcome.Failed("Не понял, открыть или закрыть гараж.", "bad_action")
        } else {
            null
        }

    override fun action(args: Args): HomeAction = HomeAction.Garage(open = normalizedAction(args) == "open")

    override fun describe(args: Args): String =
        if (normalizedAction(args) == "open") "открыть гараж" else "закрыть гараж"

    override fun inverseOf(args: Args): InverseAction {
        val next = if (normalizedAction(args) == "open") "close" else "open"
        return InverseAction(spec.id, args.with("action", ArgValue.Text(next)))
    }

    private fun normalizedAction(args: Args): String =
        args.text("action")?.trim()?.lowercase(Locale.ROOT).orEmpty()
}

class HomeSceneTool(hub: SmartHomeHub) : HomeTool(
    ToolSpec(
        id = "home.scene",
        title = "сценарий",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(ArgField("name", ArgType.TEXT)),
        level = { args, _ ->
            // Сценарий с замками или сигнализацией (и сценарий с неизвестным
            // составом) требует подтверждения; безопасный — нет.
            val name = args.text("name").orEmpty()
            if (hub.sceneSafety(name) == SceneSafety.SAFE) 1 else 3
        },
        offline = false,
        allowedWhenLocked = false,
    ),
    hub,
) {

    override fun check(args: Args): HomeOutcome.Failed? =
        if (args.text("name").isNullOrBlank()) {
            HomeOutcome.Failed("Какой сценарий запустить?", "missing_argument")
        } else {
            null
        }

    override fun action(args: Args): HomeAction = HomeAction.Scene(args.text("name")?.trim().orEmpty())

    override fun describe(args: Args): String =
        "запустить сценарий «" + (args.text("name")?.trim().orEmpty()) + "»"
}

class HomeAlarmTool(hub: SmartHomeHub) : HomeTool(
    ToolSpec(
        id = "home.alarm",
        title = "сигнализация",
        category = ToolCategory.SECURITY,
        args = ArgsSchema.of(ArgField("on", ArgType.FLAG)),
        level = { _, _ -> 3 },
        offline = false,
        allowedWhenLocked = false,
        inverse = "home.alarm",
    ),
    hub,
) {

    override fun action(args: Args): HomeAction = HomeAction.Alarm(args.flag("on") ?: false)

    override fun describe(args: Args): String =
        if (args.flag("on") == true) "поставить сигнализацию на охрану" else "снять сигнализацию с охраны"

    override fun inverseOf(args: Args): InverseAction = InverseAction(spec.id, flipped(args, "on"))
}

class HomeCameraTool(hub: SmartHomeHub) : HomeTool(
    ToolSpec(
        id = "home.camera",
        title = "камера",
        category = ToolCategory.SECURITY,
        args = ArgsSchema.of(ArgField("name", ArgType.TEXT)),
        level = { _, _ -> 1 },
        offline = false,
        allowedWhenLocked = false,
    ),
    hub,
) {

    override fun check(args: Args): HomeOutcome.Failed? =
        if (args.text("name").isNullOrBlank()) {
            HomeOutcome.Failed("Какую камеру показать?", "missing_argument")
        } else {
            null
        }

    override fun action(args: Args): HomeAction = HomeAction.Camera(args.text("name")?.trim().orEmpty())

    override fun describe(args: Args): String = "показать камеру " + (args.text("name")?.trim().orEmpty())
}

class HomeMediaTool(hub: SmartHomeHub) : HomeTool(
    ToolSpec(
        id = "home.media",
        title = "музыка",
        category = ToolCategory.MEDIA,
        args = ArgsSchema.of(
            ArgField("on", ArgType.FLAG),
            ArgField("all", ArgType.FLAG, required = false),
        ),
        level = { _, _ -> 1 },
        offline = false,
        allowedWhenLocked = false,
        inverse = "home.media",
    ),
    hub,
) {

    override fun action(args: Args): HomeAction = HomeAction.Media(
        all = args.flag("all") ?: false,
        on = args.flag("on") ?: false,
    )

    override fun describe(args: Args): String {
        val verb = if (args.flag("on") == true) "включить" else "выключить"
        val where = if (args.flag("all") == true) " во всех комнатах" else ""
        return verb + " музыку" + where
    }

    override fun inverseOf(args: Args): InverseAction = InverseAction(spec.id, flipped(args, "on"))
}

class HomeKettleTool(hub: SmartHomeHub) : HomeTool(
    ToolSpec(
        id = "home.kettle",
        title = "чайник",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(ArgField("on", ArgType.FLAG)),
        level = { _, _ -> 3 },
        offline = false,
        allowedWhenLocked = false,
        inverse = "home.kettle",
    ),
    hub,
) {

    override fun action(args: Args): HomeAction = HomeAction.Kettle(args.flag("on") ?: false)

    override fun describe(args: Args): String =
        if (args.flag("on") == true) "включить чайник" else "выключить чайник"

    override fun inverseOf(args: Args): InverseAction = InverseAction(spec.id, flipped(args, "on"))
}

class HomeConsumptionTool(hub: SmartHomeHub) : HomeTool(
    ToolSpec(
        id = "home.consumption",
        title = "потребление дома",
        category = ToolCategory.OTHER,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = false,
        allowedWhenLocked = false,
    ),
    hub,
) {

    override fun action(args: Args): HomeAction = HomeAction.Consumption

    override fun describe(args: Args): String = "сколько потребляет дом"
}
