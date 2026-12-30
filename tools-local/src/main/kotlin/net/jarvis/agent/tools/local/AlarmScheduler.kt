package net.jarvis.agent.tools.local

/**
 * Планировщик срабатываний. На телефоне — AlarmManager.setAlarmClock,
 * в тестах — запись вызовов.
 */
interface AlarmScheduler {
    fun scheduleAlarm(alarm: Alarm)
    fun cancelAlarm(alarmId: Long)
    fun scheduleTimer(timer: TimerItem)
    fun cancelTimer(timerId: Long)
    fun scheduleReminder(reminder: Reminder)
    fun cancelReminder(reminderId: Long)

    /** Восстановление расписания после перезагрузки. */
    fun rescheduleAll(alarms: List<Alarm>, timers: List<TimerItem>, reminders: List<Reminder>) {
        alarms.forEach { scheduleAlarm(it) }
        timers.forEach { scheduleTimer(it) }
        reminders.forEach { scheduleReminder(it) }
    }
}
