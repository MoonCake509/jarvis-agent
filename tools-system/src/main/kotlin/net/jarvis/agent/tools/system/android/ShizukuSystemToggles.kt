package net.jarvis.agent.tools.system.android

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.location.LocationManager
import android.nfc.NfcAdapter
import android.provider.Settings
import net.jarvis.agent.tools.system.SystemResult
import net.jarvis.agent.tools.system.SystemToggle
import net.jarvis.agent.tools.system.SystemTogglePort

/**
 * Переключатели системы через Shizuku: команды уровня adb.
 * Если прав нет или команда не сработала — открывается экран настроек,
 * а инструмент честно говорит, что сам не переключил.
 * Точку доступа командой включить нельзя: для неё всегда открывается экран.
 */
class ShizukuSystemToggles(context: Context) : SystemTogglePort {

    private val appContext = context.applicationContext

    override fun isEnabled(toggle: SystemToggle): Boolean? = try {
        when (toggle) {
            SystemToggle.BLUETOOTH ->
                appContext.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled
            SystemToggle.AIRPLANE ->
                Settings.Global.getInt(appContext.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
            SystemToggle.HOTSPOT -> null
            SystemToggle.NFC -> NfcAdapter.getDefaultAdapter(appContext)?.isEnabled
            SystemToggle.LOCATION ->
                appContext.getSystemService(LocationManager::class.java)?.isLocationEnabled
            SystemToggle.BATTERY_SAVER ->
                Settings.Global.getInt(appContext.contentResolver, "low_power", 0) == 1
            SystemToggle.DARK_THEME ->
                (appContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
        }
    } catch (e: Exception) {
        null
    }

    override fun setEnabled(toggle: SystemToggle, on: Boolean): SystemResult {
        if (toggle == SystemToggle.HOTSPOT) {
            openSettings(toggle)
            return SystemResult.Manual("точку доступа нельзя включить командой")
        }
        if (!ShizukuAccess.isReady()) {
            openSettings(toggle)
            return SystemResult.Manual("Shizuku не выдал права")
        }
        val code = ShizukuShell.run(command(toggle, on))
        if (code == 0) return SystemResult.Applied
        openSettings(toggle)
        return SystemResult.Manual("команда через Shizuku не сработала")
    }

    private fun command(toggle: SystemToggle, on: Boolean): Array<String> = when (toggle) {
        SystemToggle.BLUETOOTH -> arrayOf("svc", "bluetooth", if (on) "enable" else "disable")
        SystemToggle.AIRPLANE -> arrayOf("cmd", "connectivity", "airplane-mode", if (on) "enable" else "disable")
        SystemToggle.NFC -> arrayOf("svc", "nfc", if (on) "enable" else "disable")
        SystemToggle.LOCATION -> arrayOf("cmd", "location", "set-location-enabled", if (on) "true" else "false")
        SystemToggle.BATTERY_SAVER -> arrayOf("settings", "put", "global", "low_power", if (on) "1" else "0")
        SystemToggle.DARK_THEME -> arrayOf("cmd", "uimode", "night", if (on) "yes" else "no")
        SystemToggle.HOTSPOT -> arrayOf("true")
    }

    private fun openSettings(toggle: SystemToggle) {
        val action = when (toggle) {
            SystemToggle.BLUETOOTH -> Settings.ACTION_BLUETOOTH_SETTINGS
            SystemToggle.AIRPLANE -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            SystemToggle.NFC -> Settings.ACTION_NFC_SETTINGS
            SystemToggle.LOCATION -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            SystemToggle.BATTERY_SAVER -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            SystemToggle.DARK_THEME -> Settings.ACTION_DISPLAY_SETTINGS
            SystemToggle.HOTSPOT -> Settings.ACTION_WIRELESS_SETTINGS
        }
        start(Intent(action))
    }

    private fun start(intent: Intent) {
        try {
            appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            // экрана нет — сообщение «переключи вручную» остаётся честным
        }
    }
}
