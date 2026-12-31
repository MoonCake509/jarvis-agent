package net.jarvis.agent.tools.local.android

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.runBlocking
import net.jarvis.agent.tools.local.NotificationActions
import net.jarvis.agent.tools.local.NotificationKind
import net.jarvis.agent.tools.local.db.JarvisDatabase
import net.jarvis.agent.tools.local.db.RoomLocalStore

/** Срабатывание будильника, таймера или напоминания: уведомление со звуком и кнопками действий. */
class JarvisAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val kind = NotificationKind.byTrigger(intent.action)
        val title = intent.getStringExtra(SystemAlarmScheduler.EXTRA_TITLE) ?: kind?.title ?: "Джарвис"
        val text = intent.getStringExtra(SystemAlarmScheduler.EXTRA_TEXT) ?: ""
        val recordId = intent.getLongExtra(SystemAlarmScheduler.EXTRA_ID, -1L)
        NotificationHelper.show(context, title, text, kind, recordId)
    }
}

/**
 * Нажатие кнопки в уведомлении о срабатывании (ADR-081): выполняет действие
 * через хранилище и существующие инструменты и закрывает уведомление.
 * Запись уже удалена или действие уже выполнено — просто закрывает уведомление.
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
        val pending = goAsync()
        Thread {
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
            } finally {
                if (hasNotification) manager?.cancel(notificationId)
                pending.finish()
            }
        }.start()
    }
}

/** Восстановление расписания после перезагрузки телефона. */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        Thread {
            try {
                val database = JarvisDatabase.build(context)
                try {
                    val store = RoomLocalStore(database.dao())
                    val scheduler = SystemAlarmScheduler(context)
                    runBlocking {
                        scheduler.rescheduleAll(
                            alarms = store.alarms(),
                            timers = store.timers().filter { it.active },
                            reminders = store.reminders().filter { !it.done },
                        )
                    }
                } finally {
                    database.close()
                }
            } finally {
                pending.finish()
            }
        }.start()
    }
}
