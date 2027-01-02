package net.jarvis.agent.tools.local.android

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.JarvisLog
import net.jarvis.agent.tools.local.AlarmBootRestore
import net.jarvis.agent.tools.local.AlarmFiring
import net.jarvis.agent.tools.local.AlarmRules
import net.jarvis.agent.tools.local.NotificationAction
import net.jarvis.agent.tools.local.NotificationActionResult
import net.jarvis.agent.tools.local.NotificationActions
import net.jarvis.agent.tools.local.NotificationKind
import net.jarvis.agent.tools.local.db.EncryptedDatabaseOpener
import net.jarvis.agent.tools.local.db.RoomLocalStore
import java.time.LocalDateTime

/**
 * Срабатывание будильника, таймера или напоминания.
 * Будильник — полноценный звонок: запускает службу звонка (сигнал по кругу
 * и полноэкранное уведомление), а затем переставляет повторяющийся будильник
 * на следующее срабатывание или выключает разовый. Таймер и напоминание —
 * уведомление со звуком и кнопками действий.
 *
 * Блок 19: база открывается только через EncryptedDatabaseOpener.openExisting.
 * В 1.1.0 здесь был вызов JarvisDatabase.build(context) без ключа — зашифрованный
 * файл читался как обычный SQLite, Android считал его повреждённым и создавал
 * пустую базу. Теперь без ключа база не открывается и не создаётся вовсе:
 * звонок и уведомление показываются в любом случае, а расписание решается по
 * копии в защищённом хранилище устройства.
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
                val opened = EncryptedDatabaseOpener.openExisting(context)
                if (opened == null) {
                    // Ключ недоступен (до разблокировки) или базы ещё нет: базу не
                    // открываем и не создаём, повторяемость решаем по копии расписания.
                    JarvisLog.w("alarm", "после срабатывания база не открыта: расписание по копии")
                    SystemAlarmScheduler.rescheduleAfterFireFromCache(context, recordId)
                } else {
                    try {
                        val store = RoomLocalStore(opened.database.dao())
                        val scheduler = SystemAlarmScheduler(context)
                        runBlocking { AlarmFiring.persist(recordId, store, scheduler) }
                    } finally {
                        opened.database.close()
                    }
                }
            } catch (e: Exception) {
                // База не открылась: переставляем или снимаем срабатывание по копии
                // расписания в защищённом хранилище устройства. Причина — только
                // класс исключения: текст будильника в лог не попадает (H1).
                JarvisLog.w("alarm", "после срабатывания база недоступна: " + e.javaClass.simpleName)
                SystemAlarmScheduler.rescheduleAfterFireFromCache(context, recordId)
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
 *
 * Блок 19: база открывается только с ключом и только через EncryptedDatabaseOpener.
 * Если ключ недоступен, действие не выполняется и уведомление не гасится —
 * владелец может повторить его после разблокировки. «Отключить» будильник
 * снимается с расписания по копии в защищённом хранилище устройства.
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
            // Кнопку нажал владелец: звонок останавливаем сразу, база тут ни при чём.
            AlarmRingService.stop(context)
        }
        val pending = goAsync()
        Thread {
            var applied = false
            try {
                val opened = EncryptedDatabaseOpener.openExisting(context)
                if (opened != null) {
                    try {
                        val store = RoomLocalStore(opened.database.dao())
                        val scheduler = SystemAlarmScheduler(context)
                        val result = runBlocking {
                            NotificationActions(store, scheduler).perform(tap.action, tap.recordId)
                        }
                        applied = result != NotificationActionResult.FAILED
                    } finally {
                        opened.database.close()
                    }
                } else if (tap.action == NotificationAction.ALARM_DISABLE) {
                    // Ключ недоступен: базу не открываем и не создаём. Будильник
                    // снимаем с расписания по копии в защищённом хранилище;
                    // состояние разового будильника синхронизирует BootReceiver
                    // после разблокировки.
                    SystemAlarmScheduler.disableFromCache(context, tap.recordId)
                    applied = true
                }
            } catch (e: Exception) {
                JarvisLog.w("alarm", "действие уведомления не выполнено: " + e.javaClass.simpleName)
                applied = false
            } finally {
                if (hasNotification && applied) manager?.cancel(notificationId)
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
 *
 * Блок 19: база открывается только через EncryptedDatabaseOpener.openExisting —
 * без ключа она не открывается и не создаётся, расписание берётся из копии.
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
                    // До разблокировки ключ базы недоступен — только копия расписания.
                    restoreAlarmsFromCache(context, scheduler)
                } else {
                    val restored = try {
                        runBlocking { restoreFromDatabase(context, scheduler) }
                    } catch (e: Exception) {
                        false
                    }
                    if (!restored) restoreAlarmsFromCache(context, scheduler)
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

    /** true — расписание восстановлено из базы; false — база недоступна. */
    private suspend fun restoreFromDatabase(context: Context, scheduler: SystemAlarmScheduler): Boolean {
        val opened = EncryptedDatabaseOpener.openExisting(context) ?: return false
        try {
            val store = RoomLocalStore(opened.database.dao())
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
            opened.database.close()
        }
        return true
    }
}
