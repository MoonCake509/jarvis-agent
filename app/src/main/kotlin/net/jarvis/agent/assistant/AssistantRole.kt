package net.jarvis.agent.assistant

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import net.jarvis.agent.settings.AssistantRoleStatus

/**
 * Роль ассистента Android (блок 18): долгое нажатие кнопки питания и системный
 * вызов ассистента открывают голосовой ввод Джарвиса. Роль запрашивается через
 * RoleManager; на устройствах без роли остаётся честное сообщение.
 */
object AssistantRole {

    const val ROLE_ASSISTANT = "android.app.role.ASSISTANT"

    private fun manager(context: Context): RoleManager? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return context.getSystemService(RoleManager::class.java)
    }

    fun available(context: Context): Boolean {
        val role = manager(context) ?: return false
        return runCatching { role.isRoleAvailable(ROLE_ASSISTANT) }.getOrDefault(false)
    }

    fun held(context: Context): Boolean {
        val role = manager(context) ?: return false
        return runCatching { role.isRoleHeld(ROLE_ASSISTANT) }.getOrDefault(false)
    }

    /** Запрос роли у системы; null — роль на устройстве недоступна. */
    fun requestIntent(context: Context): Intent? {
        val role = manager(context) ?: return null
        if (!available(context)) return null
        return runCatching { role.createRequestRoleIntent(ROLE_ASSISTANT) }.getOrNull()
    }

    /** Какой пакет система считает ассистентом (для проверки). */
    fun currentAssistant(context: Context): String? =
        Settings.Secure.getString(context.contentResolver, "assistant")
}

/** Тексты статуса роли: без обещаний, которых устройство не даёт. */
object AssistantRoleText {
    const val UNAVAILABLE =
        "На этом устройстве роль ассистента недоступна: выбери «Ассистент» " +
            "в настройках системы вручную."
    const val HELD =
        "Джарвис назначен ассистентом: долгое нажатие кнопки питания открывает голосовой ввод."
    const val NOT_HELD =
        "Джарвис не назначен ассистентом: нажми «Назначить ассистентом»."

    fun status(available: Boolean, held: Boolean): String = when {
        !available -> UNAVAILABLE
        held -> HELD
        else -> NOT_HELD
    }
}

/** Статус роли для экрана настроек. */
class AndroidAssistantRoleStatus(private val context: Context) : AssistantRoleStatus {
    override fun available(): Boolean = AssistantRole.available(context)
    override fun held(): Boolean = AssistantRole.held(context)
}
