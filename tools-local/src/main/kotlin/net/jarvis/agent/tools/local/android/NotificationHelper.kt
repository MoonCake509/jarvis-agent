package net.jarvis.agent.tools.local.android

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.RingtoneManager
import net.jarvis.agent.tools.local.NotificationAction
import net.jarvis.agent.tools.local.NotificationActions
import net.jarvis.agent.tools.local.NotificationKind
import net.jarvis.agent.tools.local.NotificationTap

object NotificationHelper {

    const val CHANNEL_ID = "jarvis_alarms"

    /**
     * Уведомление о срабатывании. Если известны тип срабатывания и id записи,
     * в шторке появляются кнопки действий (ADR-081). Свайп уведомления
     * состояние в базе не меняет: уведомление можно просто убрать.
     */
    fun show(
        context: Context,
        title: String,
        text: String,
        kind: NotificationKind? = null,
        recordId: Long = -1L,
    ) {
        val granted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return

        val manager = context.getSystemService(NotificationManager::class.java)
        ensureChannel(manager)
        val notificationId = NotificationActions.notificationId(kind, recordId, title, text)
        val builder = Notification.Builder(context, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setCategory(Notification.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setOngoing(false)
        if (kind != null && recordId >= 0L) {
            for (action in kind.buttons) {
                val tap = NotificationTap(action, recordId, notificationId)
                val pending = PendingIntent.getBroadcast(
                    context,
                    NotificationActions.requestCode(action, recordId),
                    actionIntent(context, tap),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                builder.addAction(
                    Notification.Action.Builder(
                        Icon.createWithResource(context, icon(action)),
                        action.label,
                        pending,
                    ).build(),
                )
            }
        }
        manager.notify(notificationId, builder.build())
    }

    internal fun actionIntent(context: Context, tap: NotificationTap): Intent =
        Intent(context, NotificationActionReceiver::class.java).apply {
            action = tap.action.wire
            putExtra(NotificationActions.EXTRA_ID, tap.recordId)
            putExtra(NotificationActions.EXTRA_NOTIFICATION_ID, tap.notificationId)
        }

    /** Иконки кнопок — встроенные android.R.drawable, своих ресурсов не заводим. */
    private fun icon(action: NotificationAction): Int = when (action) {
        NotificationAction.ALARM_DISABLE -> android.R.drawable.ic_lock_idle_alarm
        NotificationAction.ALARM_SNOOZE -> android.R.drawable.ic_menu_recent_history
        NotificationAction.TIMER_CANCEL -> android.R.drawable.ic_menu_close_clear_cancel
        NotificationAction.REMINDER_DONE -> android.R.drawable.ic_menu_agenda
        NotificationAction.REMINDER_SNOOZE -> android.R.drawable.ic_menu_recent_history
    }

    const val RING_CHANNEL_ID = "jarvis_alarm_ring"

    /**
     * Канал звонящего будильника: важность HIGH нужна для полноэкранного
     * уведомления, а звук играет служба звонка по кругу, поэтому сам канал
     * молчит (иначе сигнал прозвучал бы дважды).
     */
    fun ensureRingChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(RING_CHANNEL_ID) != null) return
        val channel = NotificationChannel(RING_CHANNEL_ID, "Звонок будильника", NotificationManager.IMPORTANCE_HIGH)
        channel.setSound(null, null)
        channel.enableVibration(false)
        channel.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        manager.createNotificationChannel(channel)
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, "Будильники и таймеры", NotificationManager.IMPORTANCE_HIGH)
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        channel.setSound(sound, attributes)
        manager.createNotificationChannel(channel)
    }
}
