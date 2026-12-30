package net.jarvis.agent.tools.system.android

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import net.jarvis.agent.tools.system.GeofenceTransition

/**
 * Срабатывание геозоны: система присылает broadcast из PendingIntent,
 * который зарегистрировал AndroidGeofenceRegistrar. Показываем уведомление
 * с текстом напоминания; канал создаётся при первой необходимости.
 *
 * В манифесте объявляется с android:exported="false": снаружи его вызывает
 * только системный LocationManager через наш PendingIntent.
 */
class GeofenceAlertReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        if (intent.action != ACTION_ALERT) return
        val text = intent.getStringExtra(EXTRA_TEXT)?.trim().orEmpty()
        if (text.isEmpty()) return
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(manager)
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val heading = if (title.isEmpty()) "Напоминание по геозоне" else "Напоминание по геозоне: " + title
        val transition = GeofenceTransition.byKey(intent.getStringExtra(EXTRA_TRANSITION))
        val details = when (transition) {
            GeofenceTransition.ENTER -> text + " (ты пришёл)"
            GeofenceTransition.EXIT -> text + " (ты вышел)"
            null -> text
        }
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setContentTitle(heading)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(details))
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .build()
        manager.notify(notificationId(intent.getLongExtra(EXTRA_ZONE_ID, 0L)), notification)
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, "Напоминания по геозонам", NotificationManager.IMPORTANCE_HIGH)
        channel.description = "Напоминания, когда я прихожу или ухожу из памятного места"
        manager.createNotificationChannel(channel)
    }

    private fun notificationId(zoneId: Long): Int = NOTIFY_ID + (zoneId % NOTIFY_ID_RANGE).toInt()

    companion object {
        const val ACTION_ALERT = "net.jarvis.agent.action.GEOFENCE_ALERT"
        const val EXTRA_ZONE_ID = "zone_id"
        const val EXTRA_TITLE = "zone_title"
        const val EXTRA_TEXT = "zone_text"
        const val EXTRA_TRANSITION = "zone_transition"
        const val CHANNEL_ID = "jarvis_geofence"
        private const val NOTIFY_ID = 7300
        private const val NOTIFY_ID_RANGE = 1000L
    }
}
