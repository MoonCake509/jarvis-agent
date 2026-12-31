package net.jarvis.agent.tools.local.android

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.runBlocking
import net.jarvis.agent.tools.local.AlarmBootRestore
import net.jarvis.agent.tools.local.AlarmFiring
import net.jarvis.agent.tools.local.AlarmRules
import net.jarvis.agent.tools.local.NotificationAction
import net.jarvis.agent.tools.local.NotificationActions
import net.jarvis.agent.tools.local.NotificationKind
import net.jarvis.agent.tools.local.db.JarvisDatabase
import net.jarvis.agent.tools.local.db.RoomLocalStore
import java.time.LocalDateTime

/**
 * Срабатывание будильника, таймера или напоминания.
 * Будильник — полноценный звонок: запускает службу звонка (сигнал по кругу
 * и полноэкранное уведомление), а затем переставляет повторяющийся будильник
 * на следующее срабатывание или выключает разовый. Таймер и напоминание —
 * уведомление со звуком и кнопками действий.
 */
class JarvisAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val kind = NotificationKind.byTrigger(intent.action)
        val title = intent.getStringExtra(SystemAlarmScheduler.EXTRA_TITLE) ?: kind?.title ?: "Джарвис"
        val text = intent.getStringExtra(SystemAlarmScheduler.EXTRA_TEXT) ?: ""
        val recordId = intent.getLongExtra(SystemAlarmScheduler.EXTRA_ID, -1L)
        if (kind == NotificationKind.ALARM && recordId >= 0L) {
            handleAlarm(context, recordId, text)
            return
        }
        NotificationHelper.show(context, title, text, kind, recordId)
    }

    private fun handleAlarm(context: Context, recordId: Long, label: String) {
        val ringing = try {
            AlarmRingService.start(context, recordId, label)
            true
        } catch (e: Exception) {
            false
        }
        if (!ringing) {
            // Службу звонка запустить не удалось — хотя бы громкое уведомление с кнопкой.
            NotificationHelper.show(context, NotificationKind.ALARM.title, label, NotificationKind.ALARM, recordId)
        }
        val pending = goAsync()
        Thread {
            try {
                try {
                    val database = JarvisDatabase.build(context)
                    try {
                        val store = RoomLocalStore(database.dao())
                        val scheduler = SystemAlarmScheduler(context)
                        runBlocking { AlarmFiring.persist(recordId, store, scheduler) }
                    } finally {
                        database.close()
                    }
                } catch (e: Exception) {
                    // До разблокировки база недоступна: переставляем или снимаем
                    // срабатывание по копии расписания в защищённом хранилище.
                    SystemAlarmScheduler.rescheduleAfterFireFromCache(context, recordId)
                }
            } finally {
                pending.finish()
            }
        }.start()
    }
}

/**
 * Нажатие кнопки в уведомлении о срабатывании (ADR-081): выполняет действие
 * через хранилище и существующие инструменты и закрывает уведомление.
 * Запись уже удалена или действие уже выполнено — просто закрывает уведомление.
 * Кнопки звонящего будильника всегда останавливают звонок, даже если база
 * ещё закрыта до разблокировки.
 */
class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val hasNotification = intent.hasExtra(NotificationActions.EXTRA_NOTIFICATION_ID)
        val notificationId = intent.getIntExtra(NotificationActions.EXTRA_NOTIFICATION_ID, 0)
        val tap = NotificationActions.parseTap(
            intent.action,
            intent.getLongExtra(NotificationActions.EXTRA_ID, -1L),
            notificationId,
        ) ?: run {
            if (hasNotification) manager?.cancel(notificationId)
            return
        }
        if (tap.action == NotificationAction.ALARM_DISABLE || tap.action == NotificationAction.ALARM_SNOOZE) {
            AlarmRingService.stop(context)
        }
        val pending = goAsync()
        Thread {
            try {
                try {
                    val database = JarvisDatabase.build(context)
                    try {
                        val store = RoomLocalStore(database.dao())
                        val scheduler = SystemAlarmScheduler(context)
                        runBlocking {
                            NotificationActions(store, scheduler).perform(tap.action, tap.recordId)
                        }
                    } finally {
                        database.close()
                    }
                } catch (e: Exception) {
                    // До разблокировки база недоступна: звонок уже остановлен,
                    // а состояние разового будильника синхронизирует BootReceiver.
                }
            } finally {
                if (hasNotification) manager?.cancel(notificationId)
                pending.finish()
            }
        }.start()
    }
}

/**
 * Восстановление расписания после перезагрузки (блок 17).
 * LOCKED_BOOT_COMPLETED приходит до разблокировки: база в credential storage
 * ещё закрыта, поэтому будильники поднимаются из копии расписания в
 * защищённом хранилище устройства. BOOT_COMPLETED после разблокировки
 * восстанавливает всё из базы и попутно выключает просроченные разовые.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_LOCKED_BOOT_COMPLETED) return
        val pending = goAsync()
        Thread {
            try {
                val scheduler = SystemAlarmScheduler(context)
                if (action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
                    restoreAlarmsFromCache(context, scheduler)
                } else {
                    try {
                        runBlocking { restoreFromDatabase(context, scheduler) }
                    } catch (e: Exception) {
                        restoreAlarmsFromCache(context, scheduler)
                    }
                }
            } finally {
                pending.finish()
            }
        }.start()
    }

    private fun restoreAlarmsFromCache(context: Context, scheduler: SystemAlarmScheduler) {
        val now = LocalDateTime.now()
        val cache = DeviceProtectedAlarmCache(context)
        val alarms = cache.alarms()
        val due = AlarmBootRestore.due(alarms, now)
        val dueIds = due.map { it.id }.toSet()
        for (alarm in alarms) {
            if (alarm.id !in dueIds) cache.remove(alarm.id)
        }
        for (alarm in due) scheduler.scheduleAlarm(alarm)
    }

    private suspend fun restoreFromDatabase(context: Context, scheduler: SystemAlarmScheduler) {
        val database = JarvisDatabase.build(context)
        try {
            val store = RoomLocalStore(database.dao())
            val now = LocalDateTime.now()
            // Просроченные разовые будильники (сработали, пока телефон был
            // выключен или до разблокировки) выключаем, чтобы не висели включёнными.
            for (alarm in store.alarms()) {
                if (!alarm.enabled) continue
                if (alarm.dateEpochDay != null && AlarmRules.nextOccurrence(alarm, now) == null) {
                    store.updateAlarm(alarm.copy(enabled = false))
                }
            }
            val alarms = store.alarms().filter { alarm ->
                alarm.enabled && AlarmRules.nextOccurrence(alarm, now) != null
            }
            scheduler.rescheduleAll(
                alarms = alarms,
                timers = store.timers().filter { it.active },
                reminders = store.reminders().filter { !it.done },
            )
        } finally {
            database.close()
        }
    }
}
