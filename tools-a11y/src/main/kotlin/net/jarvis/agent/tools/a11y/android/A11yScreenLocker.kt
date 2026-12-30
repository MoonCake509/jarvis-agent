package net.jarvis.agent.tools.a11y.android

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.tools.a11y.LockResult
import net.jarvis.agent.tools.a11y.ScreenLocker

/** Блокировка экрана через службу доступности; проверка — по KeyguardManager. */
class A11yScreenLocker(context: Context) : ScreenLocker {

    private val appContext = context.applicationContext

    override suspend fun lock(): LockResult = withContext(Dispatchers.IO) {
        val service = A11yBridge.service ?: return@withContext LockResult.ServiceUnavailable
        try {
            if (service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)) {
                LockResult.Locked
            } else {
                LockResult.Unsupported("система не дала заблокировать экран")
            }
        } catch (e: Exception) {
            LockResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override fun isLocked(): Boolean? = try {
        appContext.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked
    } catch (e: Exception) {
        null
    }
}
