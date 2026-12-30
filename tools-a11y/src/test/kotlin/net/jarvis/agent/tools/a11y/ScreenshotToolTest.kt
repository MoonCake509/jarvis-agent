package net.jarvis.agent.tools.a11y

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FakeCapture(
    var result: CaptureResult = CaptureResult.ServiceUnavailable,
    private val storeLast: Boolean = true,
) : ScreenCapture {
    var calls = 0
    private var last: CaptureResult.Frame? = null

    override suspend fun capture(): CaptureResult {
        calls++
        val current = result
        if (storeLast && current is CaptureResult.Frame) last = current
        return current
    }

    override fun lastFrame(): CaptureResult.Frame? = last
}

class ScreenshotToolTest {

    private fun frame(path: String, bytes: Long = 1024L) =
        CaptureResult.Frame(path = path, width = 1080, height = 2400, bytes = bytes)

    @Test
    fun frameIsReportedWithPath() {
        runBlocking {
            val file = File.createTempFile("jarvis-shot", ".png")
            file.writeBytes(ByteArray(2048))
            try {
                val capture = FakeCapture(frame(file.absolutePath, file.length()))
                val tool = ScreenshotTool(capture)

                val result = tool.execute(Args.EMPTY, "u1")

                assertTrue(result.ok)
                assertEquals("Скриншот сделан.", result.message)
                assertEquals(file.absolutePath, result.data["path"])
                assertEquals("1080", result.data["width"])
                assertTrue(tool.verify(Args.EMPTY))
                assertEquals(1, capture.calls)
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun blankFrameIsReportedHonestly() {
        runBlocking {
            val tool = ScreenshotTool(FakeCapture(CaptureResult.Blank))

            val result = tool.execute(Args.EMPTY, "u1")

            assertFalse(result.ok)
            assertTrue(result.message.contains("пустым"))
            assertTrue(result.message.contains("не выдумываю"))
            assertEquals("blank_frame", result.failure)
            assertFalse(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun serviceUnavailableExplainsWhatToDo() {
        runBlocking {
            val tool = ScreenshotTool(FakeCapture(CaptureResult.ServiceUnavailable))

            val result = tool.execute(Args.EMPTY, "u1")

            assertFalse(result.ok)
            assertTrue(result.message.contains("Служба доступности не включена"))
        }
    }

    @Test
    fun failureKeepsReason() {
        runBlocking {
            val tool = ScreenshotTool(FakeCapture(CaptureResult.Failed("система не отдала кадр")))

            val result = tool.execute(Args.EMPTY, "u1")

            assertFalse(result.ok)
            assertTrue(result.message.contains("система не отдала кадр"))
        }
    }

    @Test
    fun verifyFailsWhenFileDisappeared() {
        runBlocking {
            val file = File.createTempFile("jarvis-shot", ".png")
            file.writeBytes(ByteArray(16))
            val tool = ScreenshotTool(FakeCapture(frame(file.absolutePath, file.length())))
            tool.execute(Args.EMPTY, "u1")
            file.delete()

            assertFalse(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun verifyFailsWithoutCapture() {
        runBlocking {
            assertFalse(ScreenshotTool(FakeCapture()).verify(Args.EMPTY))
        }
    }

    @Test
    fun screenshotIsReadOnlyLevelZero() {
        val tool = ScreenshotTool(FakeCapture())
        assertEquals("screen.screenshot", tool.spec.id)
        assertEquals(0, tool.spec.level(Args.EMPTY, DeviceState()))
        assertTrue(tool.spec.offline)
        assertFalse(tool.spec.allowedWhenLocked)
    }

    @Test
    fun uniformFrameIsDetected() {
        val width = 100
        val height = 200
        assertTrue(FrameInspector.isUniform(width, height) { _, _ -> 0xFF000000.toInt() })
        assertTrue(FrameInspector.isUniform(1, 1) { _, _ -> 0 })
        assertTrue(FrameInspector.isUniform(0, 0) { _, _ -> 0 })
    }

    @Test
    fun frameWithContentIsNotUniform() {
        val width = 64
        val height = 64
        val pixels = IntArray(width * height) { 0xFF101010.toInt() }
        pixels[(height / 2) * width + (width / 2)] = 0xFFFFFFFF.toInt()

        val uniform = FrameInspector.isUniform(width, height) { x, y -> pixels[y * width + x] }

        assertFalse(uniform)
    }

    @Test
    fun cornerDifferenceIsEnoughToReject() {
        val width = 40
        val height = 80
        val pixels = IntArray(width * height) { 0xFF000000.toInt() }
        pixels[(height - 1) * width + (width - 1)] = 0xFF00FF00.toInt()

        assertFalse(FrameInspector.isUniform(width, height) { x, y -> pixels[y * width + x] })
    }
}
