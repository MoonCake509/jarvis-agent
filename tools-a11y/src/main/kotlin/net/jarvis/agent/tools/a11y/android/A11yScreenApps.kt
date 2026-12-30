package net.jarvis.agent.tools.a11y.android

import android.accessibilityservice.AccessibilityService
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.tools.a11y.AppActionResult
import net.jarvis.agent.tools.a11y.ScreenApps

/**
 * Приложения на экране: «закрыть» — домой через службу доступности,
 * «предыдущее» — по истории запусков с запуском найденного приложения.
 * Убить процесс агент не может: это делает система.
 */
class A11yScreenApps(context: Context) : ScreenApps {

    private val appContext = context.applicationContext
    private val usage: UsageStatsManager? = appContext.getSystemService(UsageStatsManager::class.java)

    override fun foreground(): String? {
        val service = A11yBridge.service ?: return null
        val packageName = try {
            service.rootInActiveWindow?.packageName?.toString()
        } catch (e: Exception) {
            null
        }
        return packageName?.takeIf { it.isNotEmpty() }?.let { appLabel(appContext, it) }
    }

    override suspend fun close(): AppActionResult = withContext(Dispatchers.IO) {
        val service = A11yBridge.service ?: return@withContext AppActionResult.ServiceUnavailable
        try {
            if (service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)) {
                AppActionResult.Done
            } else {
                AppActionResult.Failed("система не отреагировала")
            }
        } catch (e: Exception) {
            AppActionResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override suspend fun previous(): AppActionResult = withContext(Dispatchers.IO) {
        val manager = usage ?: return@withContext AppActionResult.Failed("история приложений недоступна")
        if (!usageAllowed()) {
            openUsageSettings()
            return@withContext AppActionResult.NeedsPermission
        }
        val previous = previousPackage(manager) ?: return@withContext AppActionResult.NothingFound
        val intent = try {
            appContext.packageManager.getLaunchIntentForPackage(previous)
        } catch (e: Exception) {
            null
        } ?: return@withContext AppActionResult.NothingFound
        try {
            appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            AppActionResult.Done
        } catch (e: Exception) {
            AppActionResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Предыдущее приложение: последний переход на передний план до текущего. */
    private fun previousPackage(manager: UsageStatsManager): String? {
        val now = System.currentTimeMillis()
        val events = try {
            manager.queryEvents(now - WINDOW_MILLIS, now)
        } catch (e: Exception) {
            return null
        }
        val order = ArrayList<String>()
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType != UsageEvents.Event.MOVE_TO_FOREGROUND) continue
            val packageName = event.packageName ?: continue
            if (packageName == appContext.packageName) continue
            if (order.lastOrNull() != packageName) order += packageName
        }
        return if (order.size >= 2) order[order.size - 2] else null
    }

    private fun usageAllowed(): Boolean {
        return try {
            val ops = appContext.getSystemService(AppOpsManager::class.java)
            ops != null && ops.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                appContext.packageName,
            ) == AppOpsManager.MODE_ALLOWED
        } catch (e: Exception) {
            false
        }
    }

    private fun openUsageSettings() {
        try {
            appContext.startActivity(
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (e: Exception) {
            // экрана нет — сообщение об отсутствии доступа всё равно честное
        }
    }

    private companion object {
        const val WINDOW_MILLIS = 12 * 3_600_000L
    }
}
