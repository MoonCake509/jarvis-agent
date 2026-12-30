package net.jarvis.agent.tools.system.android

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import net.jarvis.agent.tools.system.DeviceInfoReader
import net.jarvis.agent.tools.system.MemoryStatus

/** Память и версия Android: всё из системных сервисов, без разрешений. */
class AndroidDeviceInfo(context: Context) : DeviceInfoReader {

    private val appContext = context.applicationContext

    override fun memory(): MemoryStatus? = try {
        val activity = appContext.getSystemService(ActivityManager::class.java) ?: return null
        val info = ActivityManager.MemoryInfo()
        activity.getMemoryInfo(info)
        val stat = StatFs(Environment.getDataDirectory().absolutePath)
        MemoryStatus(
            freeRamBytes = info.availMem,
            totalRamBytes = info.totalMem,
            freeStorageBytes = stat.availableBytes,
            totalStorageBytes = stat.totalBytes,
        )
    } catch (e: Exception) {
        null
    }

    override fun androidVersion(): String = Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"
}
