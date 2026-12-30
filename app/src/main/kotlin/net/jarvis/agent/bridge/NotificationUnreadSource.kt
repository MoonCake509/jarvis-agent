package net.jarvis.agent.bridge

import net.jarvis.agent.tools.a11y.UnreadSource
import net.jarvis.agent.tools.system.android.NotificationBridge
import net.jarvis.agent.tools.system.android.NotificationHub

/**
 * Непрочитанные сообщения от контакта: список держится в памяти службы
 * уведомлений. Если служба не подключена, узнать нельзя — и агент спрашивает
 * подтверждение, а не делает вид, что сообщений нет (ADR-019).
 */
class NotificationUnreadSource : UnreadSource {

    override fun unreadCount(contact: String): Int? =
        if (NotificationBridge.connected) NotificationHub.store.unreadCount(contact) else null
}
