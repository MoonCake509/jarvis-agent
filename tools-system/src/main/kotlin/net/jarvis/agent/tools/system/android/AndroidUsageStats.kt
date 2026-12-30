package net.jarvis.agent.tools.system.android

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.tools.system.AppUsage
import net.jarvis.agent.tools.system.AppUsageReader
import net.jarvis.agent.tools.system.AppUsageResult

/**
 * Время в приложениях за последние 7 дней через UsageStatsManager.
 * Доступ выдаётся вручную в настройках (PACKAGE_USAGE_STATS), поэтому
 * без него адаптер честно отвечает NoPermission.
 */
class AndroidUsageStats(context: Context) : AppUsageReader {

    private val appContext = context.applicationContext

    override suspend fun lastWeek(): AppUsageResult = withContext(Dispatchers.IO) {
        if (!allowed()) return@withContext AppUsageResult.NoPermission
        val manager = appContext.getSystemService(UsageStatsManager::class.java)
            ?: return@withContext AppUsageResult.Failed("статистика приложений недоступна")
        val end = System.currentTimeMillis()
        val start = end - WINDOW_MILLIS
        return@withContext try {
            val stats = manager.queryAndAggregateUsageStats(start, end)
            val packageManager = appContext.packageManager
            val apps = stats.entries.mapNotNull { (packageName, usage) ->
                val time = usage.totalTimeInForeground
                if (time <= 0L) return@mapNotNull null
                AppUsage(packageName, label(packageManager, packageName), time)
            }.sortedByDescending { it.totalMillis }
            AppUsageResult.Apps(apps)
        } catch (e: Exception) {
            AppUsageResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun allowed(): Boolean = try {
        val ops = appContext.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = ops.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            appContext.packageName,
        )
        mode == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) {
        false
    }

    private fun label(packageManager: PackageManager, packageName: String): String = try {
        val info = packageManager.getApplicationInfo(packageName, 0)
        packageManager.getApplicationLabel(info).toString().ifBlank { packageName }
    } catch (e: Exception) {
        packageName
    }

    private companion object {
        const val WINDOW_MILLIS = 7L * 24L * 60L * 60L * 1000L
    }
}
