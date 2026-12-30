package net.jarvis.agent.tools.local

import net.jarvis.agent.core.ToolResult

/**
 * Отказ из-за точных будильников (ADR-076): текст для владельца, код отказа
 * и флаг в данных результата. По коду и флагу экран предлагает открыть
 * системный экран выдачи разрешения.
 */
const val EXACT_ALARM_FAILURE = "exact_alarm_permission"

/** Ключ в data результата: UI открывает Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM. */
const val EXACT_ALARM_NEEDED = "needsExactAlarmPermission"

const val EXACT_ALARM_MESSAGE =
    "Нужно разрешение на точные будильники: открой «Настройки → Особые возможности → " +
        "Будильники и напоминания» и включи для Джарвиса"

/** Честный отказ без исключения. */
fun exactAlarmRefusal(): ToolResult = ToolResult(
    ok = false,
    message = EXACT_ALARM_MESSAGE,
    failure = EXACT_ALARM_FAILURE,
    data = mapOf(EXACT_ALARM_NEEDED to "true"),
)

/**
 * Проверка до записи в базу: без разрешения ничего не создаём и не меняем.
 * Возвращает null, когда разрешение есть.
 */
fun exactAlarmBlock(scheduler: AlarmScheduler): ToolResult? =
    if (scheduler.canScheduleExactAlarms()) null else exactAlarmRefusal()

/**
 * Отказ по результату планировщика, когда запись уже сделана: null —
 * срабатывание поставлено, иначе запись нужно откатить.
 */
fun scheduleRefusal(outcome: ScheduleResult): ToolResult? = when (outcome) {
    ScheduleResult.Scheduled -> null
    ScheduleResult.NoExactAlarmPermission -> exactAlarmRefusal()
    is ScheduleResult.Failed -> ToolResult(
        ok = false,
        message = "Не получилось поставить срабатывание: " + outcome.reason,
        failure = "schedule_failed",
    )
}
