package net.jarvis.agent.tools.local

/**
 * Результат попытки поставить срабатывание в планировщик.
 */
sealed interface ScheduleResult {
    /** Срабатывание поставлено. */
    data object Scheduled : ScheduleResult

    /**
     * Точные будильники запрещены: у приложения нет ни SCHEDULE_EXACT_ALARM,
     * ни USE_EXACT_ALARM. AlarmManager.setAlarmClock в этом случае падает
     * с SecurityException, поэтому отказ возвращаем значением.
     */
    data object NoExactAlarmPermission : ScheduleResult

    /** Прочая ошибка планировщика. */
    data class Failed(val reason: String) : ScheduleResult
}

/**
 * Планировщик срабатываний. На телефоне — AlarmManager.setAlarmClock,
 * в тестах — запись вызовов.
 */
interface AlarmScheduler {
    /**
     * Есть ли доступ к точным будильникам. С Android 12 (API 31) точное
     * срабатывание требует разрешения, а с Android 14 SCHEDULE_EXACT_ALARM
     * новым установкам по умолчанию не выдаётся.
     */
    fun canScheduleExactAlarms(): Boolean

    fun scheduleAlarm(alarm: Alarm): ScheduleResult
    fun cancelAlarm(alarmId: Long)
    fun scheduleTimer(timer: TimerItem): ScheduleResult
    fun cancelTimer(timerId: Long)
    fun scheduleReminder(reminder: Reminder): ScheduleResult
    fun cancelReminder(reminderId: Long)

    /** Восстановление расписания после перезагрузки. */
    fun rescheduleAll(alarms: List<Alarm>, timers: List<TimerItem>, reminders: List<Reminder>) {
        alarms.forEach { scheduleAlarm(it) }
        timers.forEach { scheduleTimer(it) }
        reminders.forEach { scheduleReminder(it) }
    }
}
