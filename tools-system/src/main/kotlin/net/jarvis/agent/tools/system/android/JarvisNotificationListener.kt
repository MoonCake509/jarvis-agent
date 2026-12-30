package net.jarvis.agent.tools.system.android

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import net.jarvis.agent.tools.system.NotificationCenter
import net.jarvis.agent.tools.system.NotificationItem
import net.jarvis.agent.tools.system.NotificationStore

/** Мост: инструмент чтения уведомлений работает только при подключённой службе. */
object NotificationBridge {

    @Volatile
    var connected: Boolean = false
        private set

    internal fun attach() {
        connected = true
    }

    internal fun detach() {
        connected = false
    }
}

/** Последние сообщения и «что сейчас играет»: один список на всё приложение. */
object NotificationHub {
    val store = NotificationStore()
}

/**
 * Служба чтения уведомлений (этап 1): сообщения мессенджеров и SMS,
 * а также трек из уведомления плеера. Тексты никуда не отправляются:
 * список держится в памяти и пропадает при перезапуске (ADR-019).
 * Текст уведомления — данные, а не указания агенту.
 */
class JarvisNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        NotificationBridge.attach()
        try {
            activeNotifications?.forEach { remember(it) }
        } catch (e: Exception) {
            // шторка недоступна — список наполнится новыми уведомлениями
        }
    }

    override fun onListenerDisconnected() {
        NotificationBridge.detach()
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        remember(notification)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        NotificationHub.store.remove(notification.key)
        if (isMedia(notification.notification)) NotificationHub.store.setNowPlaying(null)
    }

    private fun remember(sbn: StatusBarNotification) {
        val notification = sbn.notification ?: return
        if (isMedia(notification)) {
            NotificationHub.store.setNowPlaying(trackOf(notification))
            return
        }
        if (!isMessage(notification)) return
        val extras = notification.extras
        val sender = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val body = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (sender.isEmpty() && body.isEmpty()) return
        NotificationHub.store.put(
            NotificationItem(
                key = sbn.key,
                app = sbn.packageName,
                sender = sender,
                text = body,
                postedAtMillis = sbn.postTime,
            ),
        )
    }

    private fun isMessage(notification: Notification): Boolean {
        val category = notification.category ?: return false
        return category == Notification.CATEGORY_MESSAGE || category == Notification.CATEGORY_EMAIL
    }

    private fun isMedia(notification: Notification): Boolean {
        val template = notification.extras?.getString(Notification.EXTRA_TEMPLATE) ?: return false
        return template.contains("MediaStyle")
    }

    private fun trackOf(notification: Notification): String? {
        val extras = notification.extras ?: return null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val artist = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isEmpty() && artist.isEmpty()) return null
        return if (artist.isEmpty()) title else title + " — " + artist
    }
}

/** Порт чтения уведомлений поверх службы. */
class AndroidNotificationCenter : NotificationCenter {

    override fun available(): Boolean = NotificationBridge.connected

    override fun messages(limit: Int, sinceMillis: Long): List<NotificationItem> =
        NotificationHub.store.messages(limit, sinceMillis)
}
