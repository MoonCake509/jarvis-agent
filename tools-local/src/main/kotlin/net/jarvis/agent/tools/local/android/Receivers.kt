package net.jarvis.agent.tools.local.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.runBlocking
import net.jarvis.agent.tools.local.db.JarvisDatabase
import net.jarvis.agent.tools.local.db.RoomLocalStore

/** Срабатывание будильника, таймера или напоминания: уведомление со звуком. */
class JarvisAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra(SystemAlarmScheduler.EXTRA_TITLE) ?: "Джарвис"
        val text = intent.getStringExtra(SystemAlarmScheduler.EXTRA_TEXT) ?: ""
        NotificationHelper.show(context, title, text)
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
