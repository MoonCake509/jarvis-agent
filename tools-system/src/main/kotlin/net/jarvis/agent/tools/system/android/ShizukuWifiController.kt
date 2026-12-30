package net.jarvis.agent.tools.system.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.ParcelFileDescriptor
import android.provider.Settings
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import net.jarvis.agent.tools.system.SystemResult
import net.jarvis.agent.tools.system.WifiController
import rikka.shizuku.Shizuku
import java.io.FileInputStream

/** Готов ли Shizuku выдавать команды уровня adb. */
object ShizukuAccess {

    const val REQUEST_CODE = 4101

    fun isReady(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) {
        false
    }

    /** Запрос прав у владельца: показывается диалог Shizuku. */
    fun request() {
        try {
            if (Shizuku.pingBinder()) Shizuku.requestPermission(REQUEST_CODE)
        } catch (e: Throwable) {
            // Shizuku не запущен — кнопка в приложении скажет об этом честно
        }
    }

    fun addListener(listener: Shizuku.OnRequestPermissionResultListener) {
        try {
            Shizuku.addRequestPermissionResultListener(listener)
        } catch (e: Throwable) {
            // без Shizuku слушатель не нужен
        }
    }

    fun removeListener(listener: Shizuku.OnRequestPermissionResultListener) {
        try {
            Shizuku.removeRequestPermissionResultListener(listener)
        } catch (e: Throwable) {
            // см. addListener
        }
    }
}

/**
 * Wi-Fi через Shizuku: команда `cmd wifi set-wifi-enabled` в процессе уровня adb.
 *
 * Вспомогательный метод Shizuku.newProcess в API 13.1.5 приватный, поэтому
 * вызываем опубликованный метод AIDL-интерфейса IShizukuService.newProcess —
 * тот же вызов, который библиотека делает внутри себя.
 * Если прав нет или команда не сработала — открываем панель Wi-Fi
 * и честно говорим, что переключатель недоступен.
 */
class ShizukuWifiController(context: Context) : WifiController {

    private val appContext = context.applicationContext
    private val wifi: WifiManager? = appContext.getSystemService(WifiManager::class.java)

    override fun setEnabled(on: Boolean): SystemResult {
        if (!ShizukuAccess.isReady()) {
            openPanel()
            return SystemResult.Manual("Shizuku не выдал права")
        }
        val command = arrayOf("cmd", "wifi", "set-wifi-enabled", if (on) "enabled" else "disabled")
        val code = run(command)
        if (code == 0) return SystemResult.Applied
        openPanel()
        return SystemResult.Manual("команда через Shizuku не сработала")
    }

    @Suppress("DEPRECATION")
    override fun isEnabled(): Boolean = try {
        wifi?.isWifiEnabled == true
    } catch (e: Exception) {
        false
    }

    private fun run(command: Array<String>): Int = try {
        val service = IShizukuService.Stub.asInterface(Shizuku.getBinder()) ?: return -1
        val process: IRemoteProcess = service.newProcess(command, null, null)
        drain(process.inputStream)
        drain(process.errorStream)
        val code = process.waitFor()
        process.destroy()
        code
    } catch (e: Throwable) {
        -1
    }

    /** Вычитываем потоки до конца, чтобы команда не зависла на полном буфере. */
    private fun drain(descriptor: ParcelFileDescriptor?) {
        if (descriptor == null) return
        try {
            FileInputStream(descriptor.fileDescriptor).use { stream ->
                val buffer = ByteArray(1024)
                while (stream.read(buffer) > 0) {
                    // содержимое нам не нужно, нужен только код возврата
                }
            }
        } catch (e: Throwable) {
            // поток закрыт — код возврата всё равно прочитаем
        }
    }

    private fun openPanel() {
        val intent = Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            appContext.startActivity(intent)
        } catch (e: Exception) {
            // панели нет — сообщение «переключи вручную» остаётся честным
        }
    }
}
