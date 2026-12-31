package net.jarvis.agent.tools.local

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Clarifiable
import net.jarvis.agent.core.Clarification
import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.InverseAction
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec

/** Сценарий 4: «Таймер на 15 минут». */
class TimerCreateTool(
    private val store: LocalStore,
    private val scheduler: AlarmScheduler,
    private val clock: Clock = SystemClock,
) : Tool {

    override val spec = ToolSpec(
        id = "timer.create",
        title = "поставить таймер",
        category = ToolCategory.TIME,
        args = ArgsSchema.of(
            ArgField("durationMillis", ArgType.NUMBER),
            ArgField("label", ArgType.TEXT, required = false),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = true,
        inverse = "timer.cancel",
    )

    override fun describe(args: Args): String =
        "таймер на " + TimeFormat.duration(args.number("durationMillis") ?: 0L)

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val duration = args.number("durationMillis")
            ?: return ToolResult(ok = false, message = "Не понял длительность таймера.")
        if (duration <= 0L) return ToolResult(ok = false, message = "Длительность должна быть больше нуля.")
        val label = args.text("label") ?: ""
        val running = store.timers().firstOrNull {
            it.active && it.durationMillis == duration && it.label == label
        }
        if (running != null) {
            // Такой таймер уже идёт: второй не создаём, отвечаем «Уже сделал».
            return ToolResult(
                ok = true,
                message = "Таймер на " + TimeFormat.duration(duration) + " уже идёт.",
                alreadyDone = true,
            )
        }
        exactAlarmBlock(scheduler)?.let { return it }
        val now = clock.nowMillis()
        val created = store.addTimer(
            TimerItem(
                durationMillis = duration,
                startedAtMillis = now,
                endsAtMillis = now + duration,
                label = label,
            ),
        )
        val refusal = scheduleRefusal(scheduler.scheduleTimer(created))
        if (refusal != null) {
            // Удалить таймер нельзя: в хранилище есть только снятие, им и откатываем.
            store.updateTimer(created.copy(active = false))
            return refusal
        }
        return ToolResult(
            ok = true,
            message = "Таймер на " + TimeFormat.duration(duration) + " запущен.",
            inverse = InverseAction("timer.cancel", Args.of("id" to ArgValue.Number(created.id))),
        )
    }

    override suspend fun verify(args: Args): Boolean {
        val duration = args.number("durationMillis") ?: return false
        return store.timers().any { it.active && it.durationMillis == duration }
    }
}

/** Сценарий 5: «Отмени таймер». */
class TimerCancelTool(
    private val store: LocalStore,
    private val scheduler: AlarmScheduler,
) : Tool, Clarifiable {

    override val spec = ToolSpec(
        id = "timer.cancel",
        title = "отменить таймер",
        category = ToolCategory.TIME,
        args = ArgsSchema.of(
            ArgField("id", ArgType.NUMBER, required = false),
            ArgField("all", ArgType.FLAG, required = false),
        ),
        level = { args, _ -> if (args.flag("all") == true) 2 else 1 },
        offline = true,
        allowedWhenLocked = true,
        inverse = null,
    )

    override fun describe(args: Args): String = "отменить таймер"

    override suspend fun clarify(args: Args): Clarification? {
        if (args.has("id") || args.flag("all") == true) return null
        val active = resolve(args)
        if (active.size <= 1) return null
        val options = ChoiceLabels.distinct(active.map { TimeFormat.duration(it.durationMillis) })
        return Clarification(
            question = "Какой таймер отменить? Сейчас идут: " + options.joinToString(", ") + ".",
            options = options,
            optionIds = active.map { it.id },
            allowAll = true,
        )
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val targets = resolve(args)
        if (targets.isEmpty()) return ToolResult(ok = true, message = "Таймеров нет.")
        for (timer in targets) {
            store.updateTimer(timer.copy(active = false))
            scheduler.cancelTimer(timer.id)
        }
        val message = if (targets.size == 1) "Таймер отменён." else "Отменил таймеров: " + targets.size + "."
        return ToolResult(ok = true, message = message)
    }

    override suspend fun verify(args: Args): Boolean = resolve(args).isEmpty()

    private suspend fun resolve(args: Args): List<TimerItem> {
        val id = args.number("id")
        if (id != null) return listOfNotNull(store.timer(id)?.takeIf { it.active })
        return store.timers().filter { it.active }
    }
}

/** «Покажи таймеры» / «Таймеры»: список идущих таймеров. */
class TimerListTool(private val store: LocalStore) : Tool {

    override val spec = ToolSpec(
        id = "timer.list",
        title = "показать таймеры",
        category = ToolCategory.TIME,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = true,
        inverse = null,
    )

    override fun describe(args: Args): String = "список таймеров"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val timers = store.timers().filter { it.active }.sortedBy { it.endsAtMillis }
        if (timers.isEmpty()) return ToolResult(ok = true, message = "Таймеров нет.")
        val text = timers.joinToString(", ") { TimeFormat.duration(it.durationMillis) }
        return ToolResult(
            ok = true,
            message = "Таймеры: " + text + ".",
            data = mapOf("count" to timers.size.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean = try {
        store.timers()
        true
    } catch (e: Exception) {
        false
    }
}
