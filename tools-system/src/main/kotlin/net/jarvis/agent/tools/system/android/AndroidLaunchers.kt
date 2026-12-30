package net.jarvis.agent.tools.system.android

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import android.provider.Settings
import net.jarvis.agent.tools.system.AppLauncher
import net.jarvis.agent.tools.system.AppTargets
import net.jarvis.agent.tools.system.LaunchResult
import net.jarvis.agent.tools.system.SettingsLauncher
import net.jarvis.agent.tools.system.SettingsScreens

/** Экраны настроек: открыл — значит, показал; состояния у них нет. */
class AndroidSettingsLauncher(context: Context) : SettingsLauncher {

    private val appContext = context.applicationContext

    override fun open(screen: String): LaunchResult {
        val intent = intent(screen) ?: return LaunchResult.Failed("неизвестный экран настроек")
        return try {
            appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            LaunchResult.Opened
        } catch (e: Exception) {
            LaunchResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun intent(screen: String): Intent? = when (screen) {
        SettingsScreens.MAIN -> Intent(Settings.ACTION_SETTINGS)
        SettingsScreens.DISPLAY -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
        SettingsScreens.WIFI -> Intent(Settings.ACTION_WIFI_SETTINGS)
        SettingsScreens.BLUETOOTH -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        SettingsScreens.SOUND -> Intent(Settings.ACTION_SOUND_SETTINGS)
        SettingsScreens.APPS -> Intent(Settings.ACTION_APPLICATION_SETTINGS)
        SettingsScreens.ACCESSIBILITY -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        SettingsScreens.NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, appContext.packageName)
        SettingsScreens.LISTENER -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        SettingsScreens.BATTERY -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
        SettingsScreens.LOCATION -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        SettingsScreens.HOTSPOT -> Intent(Settings.ACTION_WIRELESS_SETTINGS)
        else -> null
    }
}

/**
 * Приложения: камера и калькулятор — по системной категории, остальные — по
 * названию из списка установленных. Название ищется без учёта регистра,
 * сначала точное совпадение, потом вхождение.
 */
class AndroidAppLauncher(context: Context) : AppLauncher {

    private val appContext = context.applicationContext

    override fun open(target: String): LaunchResult {
        val intent = when (target) {
            // публичной категории «камера» в Intent нет: только действие съёмки
            AppTargets.CAMERA -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            AppTargets.CALCULATOR -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR)
            else -> findByName(target) ?: return LaunchResult.Manual("приложение не найдено")
        }
        return try {
            appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            LaunchResult.Opened
        } catch (e: Exception) {
            LaunchResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun findByName(name: String): Intent? {
        val key = name.trim().lowercase()
        if (key.isEmpty()) return null
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val matches = try {
            appContext.packageManager.queryIntentActivities(launcher, 0)
        } catch (e: Exception) {
            return null
        }
        val labelled = matches.mapNotNull { info ->
            val label = info.loadLabel(appContext.packageManager)?.toString()?.lowercase() ?: return@mapNotNull null
            label to info
        }
        val best = labelled.firstOrNull { it.first == key } ?: labelled.firstOrNull { it.first.contains(key) } ?: return null
        return Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(ComponentName(best.second.activityInfo.packageName, best.second.activityInfo.name))
    }
}
