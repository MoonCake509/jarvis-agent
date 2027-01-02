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
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Сценарий 1: «Поставь будильник на 8:25». */
class AlarmCreateTool(
    private val store: LocalStore,
    private val scheduler: AlarmScheduler,
    private val clock: Clock = SystemClock,
) : Tool {

    override val spec = ToolSpec(
        id = "alarm.create",
        title = "поставить будильник",
        category = ToolCategory.TIME,
        args = ArgsSchema.of(
            ArgField("hour", ArgType.NUMBER),
            ArgField("minute", ArgType.NUMBER),
            ArgField("daysMask", ArgType.NUMBER, required = false),
            ArgField("dateEpochDay", ArgType.NUMBER, required = false),
            ArgField("label", ArgType.TEXT, required = false),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = true,
        inverse = "alarm.remove",
    )

    override fun describe(args: Args): String {
        val hour = args.number("hour")?.toInt() ?: 0
        val minute = args.number("minute")?.toInt() ?: 0
        return "будильник на " + TimeFormat.time(hour, minute)
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val hour = args.number("hour")?.toInt()
            ?: return ToolResult(ok = false, message = "Не понял время будильника.")
        val minute = args.number("minute")?.toInt()
            ?: return ToolResult(ok = false, message = "Не понял время будильника.")
        if (hour !in 0..23 || minute !in 0..59) {
            return ToolResult(ok = false, message = "Такого времени не бывает.")
        }
        val daysMask = args.number("daysMask")?.toInt() ?: 0
        val dateEpochDay = args.number("dateEpochDay")
        val label = args.text("label") ?: ""
        val at = TimeFormat.time(hour, minute)

        val existing = store.alarms().firstOrNull {
            it.hour == hour && it.minute == minute && it.daysMask == daysMask && it.dateEpochDay == dateEpochDay
        }
        if (existing != null) {
            if (existing.enabled) {
                return ToolResult(ok = true, message = "Будильник на " + at + " уже стоит.")
            }
            exactAlarmBlock(scheduler)?.let { return it }
            val restored = existing.copy(enabled = true, skipEpochDay = null)
            store.updateAlarm(restored)
            val refusal = scheduleRefusal(scheduler.scheduleAlarm(restored))
            if (refusal != null) {
                store.updateAlarm(existing)
                return refusal
            }
            return ToolResult(
                ok = true,
                message = "Будильник на " + at + " снова включён.",
                inverse = InverseAction("alarm.disable", Args.of("id" to ArgValue.Number(existing.id))),
            )
        }

        exactAlarmBlock(scheduler)?.let { return it }
        val created = store.addAlarm(
            Alarm(
                hour = hour,
                minute = minute,
                daysMask = daysMask,
                dateEpochDay = dateEpochDay,
                label = label,
                createdAtMillis = clock.nowMillis(),
                // Блок 21 (M7): разовый будильник без даты помечается явно.
                oneShot = daysMask == 0 && dateEpochDay == null,
            ),
        )
        val refusal = scheduleRefusal(scheduler.scheduleAlarm(created))
        if (refusal != null) {
            store.removeAlarm(created.id)
            return refusal
        }
        return ToolResult(
            ok = true,
            message = "Поставил будильник на " + at + ".",
            inverse = InverseAction("alarm.remove", Args.of("id" to ArgValue.Number(created.id))),
        )
    }

    override suspend fun verify(args: Args): Boolean {
        val hour = args.number("hour")?.toInt() ?: return false
        val minute = args.number("minute")?.toInt() ?: return false
        return store.alarms().any { it.hour == hour && it.minute == minute && it.enabled }
    }
}

/** Сценарий 2: «Покажи мои будильники». */
class AlarmListTool(private val store: LocalStore) : Tool {

    override val spec = ToolSpec(
        id = "alarm.list",
        title = "показать будильники",
        category = ToolCategory.TIME,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = true,
        inverse = null,
    )

    override fun describe(args: Args): String = "список будильников"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val alarms = store.alarms().sortedWith(compareBy({ it.hour }, { it.minute }))
        if (alarms.isEmpty()) return ToolResult(ok = true, message = "Будильников нет.")
        val text = alarms.joinToString(", ") { alarm ->
            TimeFormat.time(alarm.hour, alarm.minute) + " " + if (alarm.enabled) "включён" else "выключен"
        }
        return ToolResult(
            ok = true,
            message = "Будильники: " + text + ".",
            data = mapOf("count" to alarms.size.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean = try {
        store.alarms()
        true
    } catch (e: Exception) {
        false
    }
}

/** Сценарий 3: «Отключи будильник на завтра». */
class AlarmDisableTool(
    private val store: LocalStore,
    private val scheduler: AlarmScheduler,
    private val clock: Clock = SystemClock,
) : Tool, Clarifiable {

    override val spec = ToolSpec(
        id = "alarm.disable",
        title = "отключить будильник",
        category = ToolCategory.TIME,
        args = ArgsSchema.of(
            ArgField("id", ArgType.NUMBER, required = false),
            ArgField("ids", ArgType.TEXT_LIST, required = false),
            ArgField("dayEpochDay", ArgType.NUMBER, required = false),
            ArgField("hour", ArgType.NUMBER, required = false),
            ArgField("minute", ArgType.NUMBER, required = false),
            ArgField("all", ArgType.FLAG, required = false),
        ),
        level = { args, _ -> if (args.flag("all") == true) 2 else 1 },
        offline = true,
        allowedWhenLocked = true,
        inverse = "alarm.enable",
    )

    override fun describe(args: Args): String {
        val hour = args.number("hour")?.toInt()
        val minute = args.number("minute")?.toInt()
        return if (hour != null && minute != null) {
            "отключить будильник на " + TimeFormat.time(hour, minute)
        } else {
            "отключить будильник"
        }
    }

    override suspend fun clarify(args: Args): Clarification? {
        if (args.has("id") || args.has("ids") || args.flag("all") == true) return null
        val targets = resolve(args)
        if (targets.size <= 1) return null
        val options = ChoiceLabels.distinct(targets.map { TimeFormat.time(it.hour, it.minute) })
        return Clarification(
            question = "Какой будильник отключить? Подходят: " + options.joinToString(", ") + ".",
            options = options,
            optionIds = targets.map { it.id },
            allowAll = true,
        )
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val targets = resolve(args)
        if (targets.isEmpty()) return ToolResult(ok = true, message = "Подходящих будильников нет.")
        val day = args.number("dayEpochDay")
        val needsSchedule = targets.any { day != null && it.daysMask != 0 }
        if (needsSchedule) exactAlarmBlock(scheduler)?.let { return it }
        val ids = mutableListOf<String>()
        val processed = mutableListOf<Alarm>()
        for (alarm in targets) {
            val updated = if (day != null && alarm.daysMask != 0) {
                alarm.copy(skipEpochDay = day)
            } else {
                alarm.copy(enabled = false)
            }
            if (store.updateAlarm(updated)) {
                scheduler.cancelAlarm(alarm.id)
                processed += alarm
                if (updated.enabled) {
                    val refusal = scheduleRefusal(scheduler.scheduleAlarm(updated))
                    if (refusal != null) {
                        processed.forEach { store.updateAlarm(it) }
                        return refusal
                    }
                }
                ids += alarm.id.toString()
            }
        }
        val message = if (targets.size == 1) {
            "Будильник на " + TimeFormat.time(targets[0].hour, targets[0].minute) + " отключён."
        } else {
            "Отключил будильников: " + ids.size + "."
        }
        return ToolResult(
            ok = true,
            message = message,
            inverse = InverseAction("alarm.enable", Args.of("ids" to ArgValue.TextList(ids))),
        )
    }

    override suspend fun verify(args: Args): Boolean = resolve(args).isEmpty()

    private suspend fun resolve(args: Args): List<Alarm> {
        val id = args.number("id")
        if (id != null) return listOfNotNull(store.alarm(id)?.takeIf { it.enabled })
        // Обратное действие для «включи будильники»: отключить именно те, что включали.
        val ids = args.textList("ids")
        if (ids != null) {
            return ids.mapNotNull { it.toLongOrNull() }
                .mapNotNull { store.alarm(it) }
                .filter { it.enabled }
        }
        val now = now()
        val day = args.number("dayEpochDay")?.let { LocalDate.ofEpochDay(it) }
        val hour = args.number("hour")?.toInt()
        val minute = args.number("minute")?.toInt()
        return store.alarms().filter { alarm ->
            if (!alarm.enabled) return@filter false
            if (hour != null && minute != null && (alarm.hour != hour || alarm.minute != minute)) return@filter false
            if (day != null && !AlarmRules.occursOn(alarm, day, now)) return@filter false
            true
        }
    }

    private fun now(): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(clock.nowMillis()), ZoneId.systemDefault())
}

/** Обратное действие для отключения будильника. */
class AlarmEnableTool(
    private val store: LocalStore,
    private val scheduler: AlarmScheduler,
) : Tool {

    override val spec = ToolSpec(
        id = "alarm.enable",
        title = "включить будильник",
        category = ToolCategory.TIME,
        args = ArgsSchema.of(
            ArgField("id", ArgType.NUMBER, required = false),
            ArgField("ids", ArgType.TEXT_LIST, required = false),
            ArgField("all", ArgType.FLAG, required = false),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = true,
        inverse = "alarm.disable",
    )

    override fun describe(args: Args): String = "включить будильник"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val targets = resolve(args)
        if (targets.isEmpty()) return ToolResult(ok = true, message = "Включать нечего.")
        exactAlarmBlock(scheduler)?.let { return it }
        val ids = mutableListOf<String>()
        val processed = mutableListOf<Alarm>()
        for (alarm in targets) {
            val updated = alarm.copy(enabled = true, skipEpochDay = null)
            if (store.updateAlarm(updated)) {
                processed += alarm
                val refusal = scheduleRefusal(scheduler.scheduleAlarm(updated))
                if (refusal != null) {
                    processed.forEach { store.updateAlarm(it) }
                    return refusal
                }
                ids += alarm.id.toString()
            }
        }
        val message = if (targets.size == 1) {
            "Будильник на " + TimeFormat.time(targets[0].hour, targets[0].minute) + " снова включён."
        } else {
            "Включил будильников: " + ids.size + "."
        }
        return ToolResult(
            ok = true,
            message = message,
            inverse = InverseAction("alarm.disable", Args.of("ids" to ArgValue.TextList(ids))),
        )
    }

    override suspend fun verify(args: Args): Boolean = resolve(args).isEmpty()

    private suspend fun resolve(args: Args): List<Alarm> {
        val id = args.number("id")
        if (id != null) return listOfNotNull(store.alarm(id)?.takeIf { !it.enabled || it.skipEpochDay != null })
        val ids = args.textList("ids")
        if (ids != null) {
            return ids.mapNotNull { it.toLongOrNull() }
                .mapNotNull { store.alarm(it) }
                .filter { !it.enabled || it.skipEpochDay != null }
        }
        if (args.flag("all") == true) {
            return store.alarms().filter { !it.enabled || it.skipEpochDay != null }
        }
        return emptyList()
    }
}

/**
 * Удаление будильника: уровень 3, необратимое действие. Вызывается голосом
 * («Удали будильник на 8:25», «Удали все будильники») и как обратное действие
 * для создания (по id). Если будильников несколько и время не названо — уточнение.
 */
class AlarmRemoveTool(
    private val store: LocalStore,
    private val scheduler: AlarmScheduler,
) : Tool, Clarifiable {

    override val spec = ToolSpec(
        id = "alarm.remove",
        title = "удалить будильник",
        category = ToolCategory.TIME,
        args = ArgsSchema.of(
            ArgField("id", ArgType.NUMBER, required = false),
            ArgField("hour", ArgType.NUMBER, required = false),
            ArgField("minute", ArgType.NUMBER, required = false),
            ArgField("all", ArgType.FLAG, required = false),
        ),
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = true,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val hour = args.number("hour")?.toInt()
        val minute = args.number("minute")?.toInt()
        return when {
            args.flag("all") == true -> "удалить все будильники"
            hour != null && minute != null -> "удалить будильник на " + TimeFormat.time(hour, minute)
            else -> "удалить будильник"
        }
    }

    override suspend fun clarify(args: Args): Clarification? {
        if (args.has("id") || args.flag("all") == true) return null
        val targets = resolve(args)
        if (targets.size <= 1) return null
        val options = ChoiceLabels.distinct(targets.map { TimeFormat.time(it.hour, it.minute) })
        return Clarification(
            question = "Какой будильник удалить? Подходят: " + options.joinToString(", ") + ".",
            options = options,
            optionIds = targets.map { it.id },
            allowAll = true,
        )
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val targets = resolve(args)
        if (targets.isEmpty()) return ToolResult(ok = true, message = "Подходящих будильников нет.")
        for (alarm in targets) {
            store.removeAlarm(alarm.id)
            scheduler.cancelAlarm(alarm.id)
        }
        val message = if (targets.size == 1) {
            "Будильник на " + TimeFormat.time(targets[0].hour, targets[0].minute) + " удалён."
        } else {
            "Удалил будильников: " + targets.size + "."
        }
        return ToolResult(ok = true, message = message, data = mapOf("count" to targets.size.toString()))
    }

    override suspend fun verify(args: Args): Boolean = resolve(args).isEmpty()

    private suspend fun resolve(args: Args): List<Alarm> {
        val id = args.number("id")
        if (id != null) return listOfNotNull(store.alarm(id))
        val all = store.alarms().sortedWith(compareBy({ it.hour }, { it.minute }))
        if (args.flag("all") == true) return all
        val hour = args.number("hour")?.toInt()
        val minute = args.number("minute")?.toInt()
        if (hour != null && minute != null) return all.filter { it.hour == hour && it.minute == minute }
        return all
    }
}
