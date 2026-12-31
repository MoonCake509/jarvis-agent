package net.jarvis.agent.tools.local

import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.SystemClock

/**
 * Кнопка в уведомлении о срабатывании: код действия для Intent и короткая подпись.
 * Код действия — он же action строки PendingIntent кнопки.
 */
enum class NotificationAction(val wire: String, val label: String) {
    ALARM_DISABLE("net.jarvis.agent.action.ALARM_DISABLE", "Отключить"),
    TIMER_CANCEL("net.jarvis.agent.action.TIMER_CANCEL", "Отменить таймер"),
    REMINDER_DONE("net.jarvis.agent.action.REMINDER_DONE", "Выполнено"),
    REMINDER_SNOOZE("net.jarvis.agent.action.REMINDER_SNOOZE", "Отложить 10 мин"),
    ;

    companion object {
        fun byWire(wire: String?): NotificationAction? = entries.firstOrNull { it.wire == wire }
    }
}

/** Тип сработавшего уведомления: action срабатывания, заголовок и кнопки в шторке. */
enum class NotificationKind(
    val triggerAction: String,
    val title: String,
    val buttons: List<NotificationAction>,
) {
    ALARM(
        triggerAction = NotificationActions.TRIGGER_ALARM,
        title = "Будильник",
        buttons = listOf(NotificationAction.ALARM_DISABLE),
    ),
    TIMER(
        triggerAction = NotificationActions.TRIGGER_TIMER,
        title = "Таймер",
        buttons = listOf(NotificationAction.TIMER_CANCEL),
    ),
    REMINDER(
        triggerAction = NotificationActions.TRIGGER_REMINDER,
        title = "Напоминание",
        buttons = listOf(NotificationAction.REMINDER_DONE, NotificationAction.REMINDER_SNOOZE),
    ),
    ;

    companion object {
        fun byTrigger(action: String?): NotificationKind? = entries.firstOrNull { it.triggerAction == action }
    }
}

/** Итог нажатия кнопки в уведомлении. */
enum class NotificationActionResult {
    /** Действие выполнено. */
    DONE,

    /** Делать нечего: запись удалена, уже выключена, уже выполнена или уже отложена. */
    NOOP,

    /** Не получилось: например, нет разрешения на точные будильники. */
    FAILED,
}

/** Что несёт PendingIntent кнопки: действие, id записи и id уведомления. */
data class NotificationTap(val action: NotificationAction, val recordId: Long, val notificationId: Int)

/**
 * Действия кнопок в уведомлениях о срабатывании будильника, таймера и напоминания (ADR-081).
 * Чистая логика без Android: какие кнопки у какого типа, что кладётся в Intent кнопки
 * и какая операция выполняется через хранилище и существующие инструменты.
 * Повторное нажатие идемпотентно: оно возвращает NOOP и ничего не меняет.
 */
class NotificationActions(
    private val store: LocalStore,
    private val scheduler: AlarmScheduler,
    private val clock: Clock = SystemClock,
) {

    suspend fun perform(action: NotificationAction, recordId: Long): NotificationActionResult = when (action) {
        NotificationAction.ALARM_DISABLE -> disableAlarm(recordId)
        NotificationAction.TIMER_CANCEL -> cancelTimer(recordId)
        NotificationAction.REMINDER_DONE -> completeReminder(recordId)
        NotificationAction.REMINDER_SNOOZE -> snoozeReminder(recordId)
    }

    private suspend fun disableAlarm(id: Long): NotificationActionResult {
        val alarm = store.alarm(id) ?: return NotificationActionResult.NOOP
        if (!alarm.enabled) return NotificationActionResult.NOOP
        val result = AlarmDisableTool(store, scheduler, clock)
            .execute(Args.of("id" to ArgValue.Number(id)), UTTERANCE_ID)
        return if (result.ok) NotificationActionResult.DONE else NotificationActionResult.FAILED
    }

    private suspend fun cancelTimer(id: Long): NotificationActionResult {
        val timer = store.timer(id) ?: return NotificationActionResult.NOOP
        if (!timer.active) return NotificationActionResult.NOOP
        val result = TimerCancelTool(store, scheduler)
            .execute(Args.of("id" to ArgValue.Number(id)), UTTERANCE_ID)
        return if (result.ok) NotificationActionResult.DONE else NotificationActionResult.FAILED
    }

    private suspend fun completeReminder(id: Long): NotificationActionResult {
        val reminder = store.reminder(id) ?: return NotificationActionResult.NOOP
        if (reminder.done) return NotificationActionResult.NOOP
        // Отдельного инструмента reminder.complete нет: done = true делает ReminderCancelTool.
        val result = ReminderCancelTool(store, scheduler, clock)
            .execute(Args.of("id" to ArgValue.Number(id)), UTTERANCE_ID)
        return if (result.ok) NotificationActionResult.DONE else NotificationActionResult.FAILED
    }

    private suspend fun snoozeReminder(id: Long): NotificationActionResult {
        val reminder = store.reminder(id) ?: return NotificationActionResult.NOOP
        if (reminder.done) return NotificationActionResult.NOOP
        val now = clock.nowMillis()
        // Сработавшее напоминание лежит в прошлом; triggerAt в будущем — уже отложено, повтор ничего не меняет.
        if (reminder.triggerAtMillis > now) return NotificationActionResult.NOOP
        val updated = reminder.copy(triggerAtMillis = now + REMINDER_SNOOZE_MILLIS)
        if (!store.updateReminder(updated)) return NotificationActionResult.NOOP
        scheduler.cancelReminder(id)
        if (scheduler.scheduleReminder(updated) != ScheduleResult.Scheduled) {
            store.updateReminder(reminder)
            return NotificationActionResult.FAILED
        }
        return NotificationActionResult.DONE
    }

    companion object {
        /** utteranceId инструментов при вызове из уведомления: действие пришло не из фразы. */
        const val UTTERANCE_ID = "notification"

        /** Имя extra с id записи — общее с планировщиком срабатываний. */
        const val EXTRA_ID = "id"
        const val EXTRA_NOTIFICATION_ID = "notificationId"

        /** Action срабатываний: общие с SystemAlarmScheduler. */
        const val TRIGGER_ALARM = "net.jarvis.agent.ALARM"
        const val TRIGGER_TIMER = "net.jarvis.agent.TIMER"
        const val TRIGGER_REMINDER = "net.jarvis.agent.REMINDER"

        /** На сколько откладывается напоминание кнопкой «Отложить 10 мин». */
        const val REMINDER_SNOOZE_MINUTES = 10L
        const val REMINDER_SNOOZE_MILLIS = REMINDER_SNOOZE_MINUTES * 60_000L

        /** Id уведомления о срабатывании: по заголовку и тексту, как и раньше. */
        fun notificationId(title: String, text: String): Int = (title + text).hashCode()

        /** requestCode PendingIntent кнопки: разный у разных действий и записей. */
        fun requestCode(action: NotificationAction, recordId: Long): Int =
            action.wire.hashCode() + recordId.toInt()

        /** Разбор нажатия: action строкой и extras (id записи, id уведомления). */
        fun parseTap(wireAction: String?, recordId: Long, notificationId: Int): NotificationTap? {
            val action = NotificationAction.byWire(wireAction) ?: return null
            if (recordId < 0L) return null
            return NotificationTap(action, recordId, notificationId)
        }
    }
}
