package net.jarvis.agent.tools.local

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

/**
 * «Отложи все напоминания на час». Уровень 1: действие локальное и обратимое,
 * каталог (spec-commands §1) подтверждения не требует.
 */
class ReminderSnoozeTool(
    private val store: LocalStore,
    private val scheduler: AlarmScheduler,
) : Tool {

    private val expected = mutableMapOf<Long, Long>()

    override val spec = ToolSpec(
        id = "reminder.snooze",
        args = ArgsSchema.of(
            ArgField("minutes", ArgType.NUMBER),
            ArgField("id", ArgType.NUMBER, required = false),
            ArgField("ids", ArgType.TEXT_LIST, required = false),
            ArgField("all", ArgType.FLAG, required = false),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = "reminder.snooze",
        title = "отложить напоминание",
        category = ToolCategory.TIME,
    )

    override fun describe(args: Args): String {
        val minutes = args.number("minutes") ?: 0L
        return if (minutes >= 0L) {
            "отложить напоминание на " + TimeFormat.duration(minutes * 60_000L)
        } else {
            "вернуть напоминание на " + TimeFormat.duration(-minutes * 60_000L)
        }
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val minutes = args.number("minutes")
            ?: return ToolResult(ok = false, message = "Не понял, на сколько отложить.", failure = "no_minutes")
        val targets = resolve(args)
        if (targets.isEmpty()) return ToolResult(ok = true, message = "Напоминаний нет.")
        exactAlarmBlock(scheduler)?.let { return it }
        val shift = minutes * 60_000L
        val ids = mutableListOf<String>()
        val processed = mutableListOf<Reminder>()
        expected.clear()
        for (reminder in targets) {
            val updated = reminder.copy(triggerAtMillis = reminder.triggerAtMillis + shift)
            if (store.updateReminder(updated)) {
                scheduler.cancelReminder(reminder.id)
                processed += reminder
                val refusal = scheduleRefusal(scheduler.scheduleReminder(updated))
                if (refusal != null) {
                    processed.forEach { store.updateReminder(it) }
                    return refusal
                }
                expected[updated.id] = updated.triggerAtMillis
                ids += reminder.id.toString()
            }
        }
        val message = if (targets.size == 1) {
            "Напоминание перенесено: " + targets[0].text + "."
        } else {
            "Отложил напоминаний: " + ids.size + "."
        }
        return ToolResult(
            ok = true,
            message = message,
            inverse = InverseAction(
                "reminder.snooze",
                Args.of("minutes" to ArgValue.Number(-minutes), "ids" to ArgValue.TextList(ids)),
            ),
            data = mapOf("count" to ids.size.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean {
        if (expected.isEmpty()) return false
        val reminders = store.reminders()
        return expected.all { entry ->
            reminders.any { it.id == entry.key && it.triggerAtMillis == entry.value }
        }
    }

    private suspend fun resolve(args: Args): List<Reminder> {
        val id = args.number("id")
        if (id != null) return listOfNotNull(store.reminder(id)?.takeIf { !it.done })
        val ids = args.textList("ids")
        if (ids != null) {
            return ids.mapNotNull { it.toLongOrNull() }
                .mapNotNull { store.reminder(it) }
                .filter { !it.done }
        }
        return store.reminders().filter { !it.done }.sortedBy { it.triggerAtMillis }
    }
}
