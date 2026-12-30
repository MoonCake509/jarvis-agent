package net.jarvis.agent.tools.a11y.android

import android.content.Context
import android.graphics.Bitmap
import net.jarvis.agent.tools.a11y.CaptureResult
import net.jarvis.agent.tools.a11y.FrameInspector
import net.jarvis.agent.tools.a11y.ScreenCapture
import java.io.File
import java.io.FileOutputStream

/**
 * Снимок экрана через службу доступности. Кадр сохраняется в приватную папку
 * приложения; пустой кадр (защищённое окно) не сохраняется и не выдумывается.
 */
class AccessibilityScreenCapture(context: Context) : ScreenCapture {

    private val appContext = context.applicationContext

    @Volatile
    private var last: CaptureResult.Frame? = null

    override fun lastFrame(): CaptureResult.Frame? = last

    override suspend fun capture(): CaptureResult {
        val service = A11yBridge.service ?: return CaptureResult.ServiceUnavailable
        val screenshot = service.awaitScreenshot()
            ?: return CaptureResult.Failed("система не отдала кадр")
        val buffer = screenshot.hardwareBuffer
        try {
            val hardware = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                ?: return CaptureResult.Failed("не удалось прочитать кадр")
            val bitmap = hardware.copy(Bitmap.Config.ARGB_8888, false)
            hardware.recycle()
            if (bitmap == null) return CaptureResult.Failed("не удалось преобразовать кадр")
            try {
                if (FrameInspector.isUniform(bitmap.width, bitmap.height) { x, y -> bitmap.getPixel(x, y) }) {
                    return CaptureResult.Blank
                }
                val file = write(bitmap)
                val frame = CaptureResult.Frame(
                    path = file.absolutePath,
                    width = bitmap.width,
                    height = bitmap.height,
                    bytes = file.length(),
                )
                last = frame
                return frame
            } finally {
                bitmap.recycle()
            }
        } catch (e: Exception) {
            return CaptureResult.Failed(e.message ?: e.javaClass.simpleName)
        } finally {
            buffer.close()
        }
    }

    private fun write(bitmap: Bitmap): File {
        val directory = File(appContext.filesDir, "screenshots")
        if (!directory.exists()) directory.mkdirs()
        val file = File(directory, "jarvis-" + System.currentTimeMillis() + ".png")
        FileOutputStream(file).use { stream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        }
        return file
    }
}
