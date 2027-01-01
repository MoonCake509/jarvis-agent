package net.jarvis.agent.tools.local.android

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import net.jarvis.agent.tools.local.Alarm
import net.jarvis.agent.tools.local.AlarmAfterFire
import net.jarvis.agent.tools.local.AlarmFiring
import net.jarvis.agent.tools.local.AlarmRules
import net.jarvis.agent.tools.local.AlarmScheduler
import net.jarvis.agent.tools.local.NotificationActions
import net.jarvis.agent.tools.local.NotificationKind
import net.jarvis.agent.tools.local.Reminder
import net.jarvis.agent.tools.local.ScheduleResult
import net.jarvis.agent.tools.local.TimerItem
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Планировщик на AlarmManager.setAlarmClock: срабатывание видно пользователю
 * и не откладывается системой. С API 31 точное срабатывание требует
 * SCHEDULE_EXACT_ALARM или USE_EXACT_ALARM, поэтому доступ проверяем заранее
 * и отказываем значением, а не SecurityException.
 */
class SystemAlarmScheduler(private val context: Context) : AlarmScheduler {

    private val alarmManager: AlarmManager? = context.getSystemService(AlarmManager::class.java)
    private val cache = DeviceProtectedAlarmCache(context.applicationContext)

    override fun canScheduleExactAlarms(): Boolean {
        val manager = alarmManager ?: return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return manager.canScheduleExactAlarms()
    }

    override fun scheduleAlarm(alarm: Alarm): ScheduleResult {
        val next = AlarmRules.nextOccurrence(alarm, LocalDateTime.now())
            ?: return ScheduleResult.Failed("у будильника нет следующего срабатывания")
        val triggerAt = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val result = schedule(triggerAt, ACTION_ALARM, alarm.id, NotificationKind.ALARM.title, alarm.label)
        if (result == ScheduleResult.Scheduled) {
            // Копия расписания в защищённом хранилище устройства: по ней
            // будильники восстанавливаются после перезагрузки до разблокировки.
            cache.save(alarm)
        }
        return result
    }

    override fun cancelAlarm(alarmId: Long) {
        cancel(ACTION_ALARM, alarmId)
        cache.remove(alarmId)
    }

    override fun scheduleTimer(timer: TimerItem): ScheduleResult =
        schedule(timer.endsAtMillis, ACTION_TIMER, timer.id, NotificationKind.TIMER.title, timer.label)

    override fun cancelTimer(timerId: Long) = cancel(ACTION_TIMER, timerId)

    override fun scheduleReminder(reminder: Reminder): ScheduleResult =
        schedule(reminder.triggerAtMillis, ACTION_REMINDER, reminder.id, NotificationKind.REMINDER.title, reminder.text)

    override fun cancelReminder(reminderId: Long) = cancel(ACTION_REMINDER, reminderId)

    private fun schedule(triggerAtMillis: Long, action: String, id: Long, title: String, text: String): ScheduleResult {
        val manager = alarmManager ?: return ScheduleResult.Failed("нет доступа к AlarmManager")
        if (!canScheduleExactAlarms()) return ScheduleResult.NoExactAlarmPermission
        return try {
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
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAtMillis, show), operation)
            ScheduleResult.Scheduled
        } catch (e: SecurityException) {
            // Разрешение отозвали между проверкой и установкой.
            ScheduleResult.NoExactAlarmPermission
        } catch (e: Exception) {
            ScheduleResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun cancel(action: String, id: Long) {
        val manager = alarmManager ?: return
        val operation = PendingIntent.getBroadcast(
            context,
            requestCode(action, id),
            Intent(context, JarvisAlarmReceiver::class.java).apply { this.action = action },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        manager.cancel(operation)
    }

    private fun requestCode(action: String, id: Long): Int = (action.hashCode() + id).toInt()

    companion object {
        /**
         * После срабатывания до разблокировки база в credential storage ещё
         * недоступна: повторяемость решаем по копии расписания в защищённом
         * хранилище устройства — повторяющийся ставим на следующее время,
         * разовый снимаем с расписания.
         */
        fun rescheduleAfterFireFromCache(context: Context, alarmId: Long) {
            val scheduler = SystemAlarmScheduler(context)
            val alarm = DeviceProtectedAlarmCache(context).alarms().firstOrNull { it.id == alarmId } ?: return
            when (val plan = AlarmFiring.afterFire(alarm)) {
                is AlarmAfterFire.Reschedule -> scheduler.scheduleAlarm(plan.alarm)
                is AlarmAfterFire.Disable -> scheduler.cancelAlarm(plan.alarm.id)
                AlarmAfterFire.Ignore -> Unit
            }
        }

        /**
         * Кнопка «Отключить» до разблокировки (блок 19): база недоступна, поэтому
         * будильник снимаем с расписания и из копии в защищённом хранилище
         * устройства. Состояние разового будильника синхронизирует BootReceiver.
         */
        fun disableFromCache(context: Context, alarmId: Long) {
            SystemAlarmScheduler(context).cancelAlarm(alarmId)
        }

        // Строки срабатываний, заголовки и id записи — общие с действиями уведомлений (ADR-081).
        const val ACTION_ALARM = NotificationActions.TRIGGER_ALARM
        const val ACTION_TIMER = NotificationActions.TRIGGER_TIMER
        const val ACTION_REMINDER = NotificationActions.TRIGGER_REMINDER
        const val EXTRA_ID = NotificationActions.EXTRA_ID
        const val EXTRA_TITLE = "title"
        const val EXTRA_TEXT = "text"
    }
}
