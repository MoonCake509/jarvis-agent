package net.jarvis.agent.tools.local.android

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import net.jarvis.agent.tools.local.Alarm
import net.jarvis.agent.tools.local.AlarmRules
import net.jarvis.agent.tools.local.AlarmScheduler
import net.jarvis.agent.tools.local.Reminder
import net.jarvis.agent.tools.local.TimerItem
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Планировщик на AlarmManager.setAlarmClock: срабатывание видно пользователю
 * и не требует разрешения на точные будильники.
 */
class SystemAlarmScheduler(private val context: Context) : AlarmScheduler {

    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    override fun scheduleAlarm(alarm: Alarm) {
        val next = AlarmRules.nextOccurrence(alarm, LocalDateTime.now()) ?: return
        val triggerAt = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        schedule(triggerAt, ACTION_ALARM, alarm.id, "Будильник", alarm.label)
    }

    override fun cancelAlarm(alarmId: Long) = cancel(ACTION_ALARM, alarmId)

    override fun scheduleTimer(timer: TimerItem) {
        schedule(timer.endsAtMillis, ACTION_TIMER, timer.id, "Таймер", timer.label)
    }

    override fun cancelTimer(timerId: Long) = cancel(ACTION_TIMER, timerId)

    override fun scheduleReminder(reminder: Reminder) {
        schedule(reminder.triggerAtMillis, ACTION_REMINDER, reminder.id, "Напоминание", reminder.text)
    }

    override fun cancelReminder(reminderId: Long) = cancel(ACTION_REMINDER, reminderId)

    private fun schedule(triggerAtMillis: Long, action: String, id: Long, title: String, text: String) {
        val operation = PendingIntent.getBroadcast(
            context,
            requestCode(action, id),
            Intent(context, JarvisAlarmReceiver::class.java).apply {
                this.action = action
                putExtra(EXTRA_ID, id)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_TEXT, text)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val show = PendingIntent.getActivity(
            context,
            requestCode(action, id) + 1,
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAtMillis, show), operation)
    }

    private fun cancel(action: String, id: Long) {
        val operation = PendingIntent.getBroadcast(
            context,
            requestCode(action, id),
            Intent(context, JarvisAlarmReceiver::class.java).apply { this.action = action },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        alarmManager.cancel(operation)
    }

    private fun requestCode(action: String, id: Long): Int = (action.hashCode() + id).toInt()

    companion object {
        const val ACTION_ALARM = "net.jarvis.agent.ALARM"
        const val ACTION_TIMER = "net.jarvis.agent.TIMER"
        const val ACTION_REMINDER = "net.jarvis.agent.REMINDER"
        const val EXTRA_ID = "id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_TEXT = "text"
    }
}
