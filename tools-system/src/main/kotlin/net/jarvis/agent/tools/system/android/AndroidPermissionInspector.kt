package net.jarvis.agent.tools.system.android

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import net.jarvis.agent.tools.system.PermissionInspector
import net.jarvis.agent.tools.system.PermissionState

/**
 * Разрешения приложения: берём те, что запрошены в манифесте, и называем
 * их по-русски. Особые доступы (не беспокоить, системные настройки, чтение
 * уведомлений) проверяются не через checkSelfPermission, а по своему признаку.
 */
class AndroidPermissionInspector(context: Context) : PermissionInspector {

    private val appContext = context.applicationContext
    private val notifications: NotificationManager? =
        appContext.getSystemService(NotificationManager::class.java)

    override fun runtime(): List<PermissionState> {
        val declared = try {
            appContext.packageManager
                .getPackageInfo(appContext.packageName, PackageManager.GET_PERMISSIONS)
                .requestedPermissions
        } catch (e: Exception) {
            null
        } ?: return emptyList()
        return declared.mapNotNull { name ->
            TITLES[name]?.let { title -> PermissionState(title, granted(name)) }
        }
    }

    private fun granted(name: String): Boolean = when (name) {
        Manifest.permission.ACCESS_NOTIFICATION_POLICY ->
            notifications?.isNotificationPolicyAccessGranted == true
        Manifest.permission.WRITE_SETTINGS -> Settings.System.canWrite(appContext)
        BIND_NOTIFICATION_LISTENER -> NotificationBridge.connected
        else -> appContext.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED
    }

    private companion object {

        const val BIND_NOTIFICATION_LISTENER = "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"

        val TITLES: Map<String, String> = mapOf(
            Manifest.permission.RECORD_AUDIO to "микрофон",
            Manifest.permission.CAMERA to "камера",
            Manifest.permission.ACCESS_FINE_LOCATION to "точная геолокация",
            Manifest.permission.ACCESS_COARSE_LOCATION to "примерная геолокация",
            Manifest.permission.READ_CONTACTS to "контакты",
            Manifest.permission.WRITE_CONTACTS to "изменение контактов",
            Manifest.permission.READ_CALENDAR to "календарь",
            Manifest.permission.WRITE_CALENDAR to "изменение календаря",
            Manifest.permission.READ_PHONE_STATE to "состояние телефона",
            Manifest.permission.CALL_PHONE to "звонки",
            Manifest.permission.READ_CALL_LOG to "журнал звонков",
            Manifest.permission.READ_MEDIA_IMAGES to "фотографии",
            Manifest.permission.READ_EXTERNAL_STORAGE to "файлы",
            Manifest.permission.POST_NOTIFICATIONS to "уведомления",
            Manifest.permission.ACCESS_NOTIFICATION_POLICY to "режим «не беспокоить»",
            Manifest.permission.WRITE_SETTINGS to "изменение системных настроек",
            BIND_NOTIFICATION_LISTENER to "чтение уведомлений",
        )
    }
}
