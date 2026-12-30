package net.jarvis.agent.tools.a11y.android

import android.accessibilityservice.AccessibilityService
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Мост: инструмент скриншота работает только при подключённой службе доступности. */
object A11yBridge {

    @Volatile
    var service: JarvisAccessibilityService? = null
        private set

    fun isConnected(): Boolean = service != null

    internal fun attach(service: JarvisAccessibilityService) {
        this.service = service
    }

    internal fun detach() {
        service = null
    }
}

/**
 * Служба доступности: снимок экрана, чтение видимого текста, блокировка
 * экрана и убирание приложения с экрана. Текст окна читается только по
 * запросу владельца и никуда не отправляется.
 */
class JarvisAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        A11yBridge.attach(this)
    }

    override fun onDestroy() {
        A11yBridge.detach()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // события не нужны: служба используется только ради снимка экрана
    }

    override fun onInterrupt() {
        // прерывать нечего
    }

    /** Снимок экрана через AccessibilityService.takeScreenshot; null — система отказала. */
    suspend fun awaitScreenshot(): ScreenshotResult? = suspendCancellableCoroutine { continuation ->
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                applicationContext.mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        if (continuation.isActive) continuation.resume(screenshot)
                    }

                    override fun onFailure(errorCode: Int) {
                        if (continuation.isActive) continuation.resume(null)
                    }
                },
            )
        } catch (e: Exception) {
            if (continuation.isActive) continuation.resume(null)
        }
    }
}
