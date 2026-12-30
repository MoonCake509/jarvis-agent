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
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Сценарий 6: «Напомни завтра в 10 позвонить маме». */
class ReminderCreateTool(
    private val store: LocalStore,
    private val scheduler: AlarmScheduler,
    private val clock: Clock = SystemClock,
) : Tool {

    override val spec = ToolSpec(
        id = "reminder.create",
        title = "напомнить",
        category = ToolCategory.TIME,
        args = ArgsSchema.of(
            ArgField("triggerAtMillis", ArgType.NUMBER),
            ArgField("text", ArgType.TEXT),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = "reminder.cancel",
    )

    override fun describe(args: Args): String {
        val text = args.text("text") ?: ""
        val at = args.number("triggerAtMillis")?.let { at(it) } ?: return "напоминание: " + text
        return "напомнить " + TimeFormat.dateTime(at, now()) + ": " + text
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val triggerAt = args.number("triggerAtMillis")
            ?: return ToolResult(ok = false, message = "Не понял, когда напомнить.")
        val text = args.text("text")
            ?: return ToolResult(ok = false, message = "Не понял, о чём напомнить.")
        if (text.isBlank()) return ToolResult(ok = false, message = "Не понял, о чём напомнить.")

        exactAlarmBlock(scheduler)?.let { return it }
        val created = store.addReminder(
            Reminder(triggerAtMillis = triggerAt, text = text, createdAtMillis = clock.nowMillis()),
        )
        val refusal = scheduleRefusal(scheduler.scheduleReminder(created))
        if (refusal != null) {
            store.removeReminder(created.id)
            return refusal
        }
        return ToolResult(
            ok = true,
            message = "Напомню " + TimeFormat.dateTime(at(triggerAt), now()) + ": " + text + ".",
            inverse = InverseAction("reminder.cancel", Args.of("id" to ArgValue.Number(created.id))),
        )
    }

    override suspend fun verify(args: Args): Boolean {
        val triggerAt = args.number("triggerAtMillis") ?: return false
        val text = args.text("text") ?: return false
        return store.reminders().any { it.triggerAtMillis == triggerAt && it.text == text && !it.done }
    }

    private fun at(millis: Long): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())

    private fun now(): LocalDateTime = at(clock.nowMillis())
}

/** Обратное действие для напоминания. */
class ReminderCancelTool(
    private val store: LocalStore,
    private val scheduler: AlarmScheduler,
) : Tool, Clarifiable {

    override val spec = ToolSpec(
        id = "reminder.cancel",
        title = "отменить напоминание",
        category = ToolCategory.TIME,
        args = ArgsSchema.of(ArgField("id", ArgType.NUMBER, required = false)),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "отменить напоминание"

    override suspend fun clarify(args: Args): Clarification? {
        if (args.has("id")) return null
        val pending = resolve(args)
        if (pending.size <= 1) return null
        val options = pending.map { it.text }
        return Clarification("Какое напоминание отменить? Есть: " + options.joinToString("; ") + ".", options)
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val targets = resolve(args)
        if (targets.isEmpty()) return ToolResult(ok = true, message = "Напоминаний нет.")
        for (reminder in targets) {
            store.updateReminder(reminder.copy(done = true))
            scheduler.cancelReminder(reminder.id)
        }
        val message = if (targets.size == 1) {
            "Напоминание отменено: " + targets[0].text + "."
        } else {
            "Отменил напоминаний: " + targets.size + "."
        }
        return ToolResult(ok = true, message = message)
    }

    override suspend fun verify(args: Args): Boolean = resolve(args).isEmpty()

    private suspend fun resolve(args: Args): List<Reminder> {
        val id = args.number("id")
        if (id != null) return listOfNotNull(store.reminder(id)?.takeIf { !it.done })
        return store.reminders().filter { !it.done }.sortedBy { it.triggerAtMillis }
    }
}
