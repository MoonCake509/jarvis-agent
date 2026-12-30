package net.jarvis.agent.tools.system

/**
 * Последние уведомления: держим в памяти, на диск не пишем.
 * В список попадают только сообщения (мессенджеры, SMS, почта);
 * системные уведомления агента не касаются.
 */
class NotificationStore(private val capacity: Int = 200) {

    private val items = LinkedHashMap<String, NotificationItem>()

    @Volatile
    var nowPlaying: String? = null
        private set

    @Synchronized
    fun put(item: NotificationItem) {
        items.remove(item.key)
        items[item.key] = item
        while (items.size > capacity) {
            val oldest = items.keys.first()
            items.remove(oldest)
        }
    }

    @Synchronized
    fun remove(key: String) {
        items.remove(key)
    }

    @Synchronized
    fun clear() {
        items.clear()
        nowPlaying = null
    }

    fun setNowPlaying(track: String?) {
        nowPlaying = track
    }

    @Synchronized
    fun messages(limit: Int, sinceMillis: Long): List<NotificationItem> =
        items.values
            .filter { it.postedAtMillis >= sinceMillis }
            .sortedByDescending { it.postedAtMillis }
            .take(limit)

    /** Сколько непрочитанных сообщений от контакта; null — от любого. */
    @Synchronized
    fun unreadCount(sender: String?): Int = items.values.count { item ->
        sender == null || item.sender.contains(sender, ignoreCase = true)
    }

    @Synchronized
    fun size(): Int = items.size
}
