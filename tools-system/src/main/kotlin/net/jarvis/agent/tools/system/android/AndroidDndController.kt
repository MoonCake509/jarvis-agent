package net.jarvis.agent.tools.system.android

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import net.jarvis.agent.tools.system.DndController
import net.jarvis.agent.tools.system.SystemResult

/**
 * Режим «не беспокоить» через NotificationManager: нужен доступ
 * ACCESS_NOTIFICATION_POLICY, его выдаёт владелец в настройках.
 * «На час» агент выполняет сам: ставит будильник, который выключит режим.
 */
class AndroidDndController(context: Context) : DndController {

    private val appContext = context.applicationContext
    private val manager: NotificationManager? = appContext.getSystemService(NotificationManager::class.java)

    override fun isEnabled(): Boolean? {
        val notifications = manager ?: return null
        if (!notifications.isNotificationPolicyAccessGranted) return null
        return try {
            notifications.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        } catch (e: Exception) {
            null
        }
    }

    override fun setEnabled(on: Boolean, minutes: Long): SystemResult {
        val notifications = manager ?: return SystemResult.Failed("служба уведомлений недоступна")
        if (!notifications.isNotificationPolicyAccessGranted) {
            openPolicySettings()
            return SystemResult.NeedsPermission(Manifest.permission.ACCESS_NOTIFICATION_POLICY)
        }
        return try {
            notifications.setInterruptionFilter(
                if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                else NotificationManager.INTERRUPTION_FILTER_ALL,
            )
            scheduleOff(if (on) minutes else 0L)
            SystemResult.Applied
        } catch (e: Exception) {
            SystemResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun scheduleOff(minutes: Long) {
        val alarm = appContext.getSystemService(AlarmManager::class.java) ?: return
        val pending = PendingIntent.getBroadcast(
            appContext,
            REQUEST_CODE,
            Intent(appContext, DndOffReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (minutes > 0L) {
            alarm.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + minutes * 60_000L, pending)
        } else {
            alarm.cancel(pending)
        }
    }

    private fun openPolicySettings() {
        try {
            appContext.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (e: Exception) {
            // экрана нет — сообщение об отсутствии доступа всё равно честное
        }
    }

    private companion object {
        const val REQUEST_CODE = 4102
    }
}

/** Будильник «на час»: выключает режим «не беспокоить», если доступ ещё есть. */
class DndOffReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.isNotificationPolicyAccessGranted) return
        try {
            manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        } catch (e: Exception) {
            // режим уже выключен или доступ отозван
        }
    }
}
