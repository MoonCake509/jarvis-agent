package net.jarvis.agent

import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.jarvis.agent.widget.MicWidgetContract
import net.jarvis.agent.widget.MicWidgetController
import net.jarvis.agent.widget.MicWidgetState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Блок 21 (H2), блок 22 (ADR-129) на устройстве: чужой вызов (adb shell,
 * com.android.shell) без действия ASSIST закрывает активность сразу — микрофон
 * не включается, виджет не показывает «слушаю». Свой пакет по-прежнему проходит
 * гейт по действию виджета (второй тест).
 */
@RunWith(AndroidJUnit4::class)
class Block21CaptureGateTest {

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun shell(command: String): String {
        val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
    }

    private fun captureIsRunning(): Boolean =
        shell("dumpsys activity activities").contains("VoiceCaptureActivity")

    @Test
    fun launchWithoutOurActionIsRefusedWithoutMicrophone() {
        MicWidgetController.showIdle(context)
        // Запуск от чужого пакета: оболочка adb открывает activity без action.
        shell(
            "am start -n " + context.packageName +
                "/net.jarvis.agent.widget.VoiceCaptureActivity",
        )
        val deadline = System.currentTimeMillis() + 30_000L
        while (System.currentTimeMillis() < deadline && captureIsRunning()) {
            Thread.sleep(200L)
        }
        Thread.sleep(1_000L)

        if (captureIsRunning()) {
            Log.i(
                TAG,
                "stillRunningLines=" + shell("dumpsys activity activities")
                    .lines()
                    .filter { it.contains("VoiceCaptureActivity") }
                    .joinToString(" | "),
            )
        }
        assertFalse("активность захвата должна закрыться", captureIsRunning())
        assertEquals(
            "виджет не должен показывать слушание или ошибку",
            MicWidgetState.IDLE,
            MicWidgetController.read(context).state,
        )
        Log.i(TAG, "refused=true state=" + MicWidgetController.read(context).state)
    }

    @Test
    fun ownWidgetActionPassesTheGate() {
        shell("pm grant " + context.packageName + " android.permission.RECORD_AUDIO")
        MicWidgetController.showIdle(context)
        try {
            context.startActivity(
                Intent(MicWidgetContract.CAPTURE_ACTION)
                    .setClassName(context.packageName, "net.jarvis.agent.widget.VoiceCaptureActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            var seen: MicWidgetState? = null
            val deadline = System.currentTimeMillis() + 15_000L
            while (System.currentTimeMillis() < deadline && seen == null) {
                val state = MicWidgetController.read(context).state
                if (state != MicWidgetState.IDLE) seen = state else Thread.sleep(200L)
            }
            assertTrue("свой запуск должен пройти гейт и дойти до захвата", seen != null)
            Log.i(TAG, "ownLaunchState=" + seen)
        } finally {
            (context.applicationContext as JarvisApp).container.controller.stopVoice()
            MicWidgetController.showIdle(context)
        }
    }

    private companion object {
        const val TAG = "Jarvis.block21"
    }
}
