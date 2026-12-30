package net.jarvis.agent.bridge

import net.jarvis.agent.core.Clock
import net.jarvis.agent.tools.local.AlarmScheduler
import net.jarvis.agent.tools.local.LocalStore
import net.jarvis.agent.tools.local.Reminder
import net.jarvis.agent.tools.local.ScheduleResult
import net.jarvis.agent.tools.server.ReminderPort

/**
 * Напоминание из серверного инструмента: дата приходит с сервера, а само
 * напоминание живёт в телефоне — запись в базе и будильник. Без разрешения
 * на точные будильники напоминание не создаётся: возвращаем false.
 */
class AppReminderPort(
    private val store: LocalStore,
    private val scheduler: AlarmScheduler,
    private val clock: Clock,
) : ReminderPort {

    override suspend fun create(triggerAtMillis: Long, text: String): Boolean = try {
        if (!scheduler.canScheduleExactAlarms()) {
            false
        } else {
            val reminder = store.addReminder(
                Reminder(triggerAtMillis = triggerAtMillis, text = text, createdAtMillis = clock.nowMillis()),
            )
            if (scheduler.scheduleReminder(reminder) is ScheduleResult.Scheduled) {
                true
            } else {
                store.removeReminder(reminder.id)
                false
            }
        }
    } catch (e: Exception) {
        false
    }
}
