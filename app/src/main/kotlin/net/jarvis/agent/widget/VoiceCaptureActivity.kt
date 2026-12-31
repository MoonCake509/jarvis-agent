package net.jarvis.agent.widget

import android.Manifest
import android.app.Activity
import android.app.AppOpsManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Process
import android.speech.SpeechRecognizer
import android.widget.FrameLayout
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.jarvis.agent.JarvisApp
import net.jarvis.agent.R
import net.jarvis.agent.core.JarvisLog
import net.jarvis.agent.voice.ListeningSession

/**
 * Прозрачная activity виджета: даёт приложению передний план для RECORD_AUDIO,
 * запускает существующую голосовую петлю и закрывается после первого ответа.
 * Главный экран приложения при этом не открывается.
 */
class VoiceCaptureActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateJob: Job? = null
    private var timeoutJob: Job? = null
    private var started = false
    private var completed = false

    private val container get() = (application as JarvisApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(FrameLayout(this))
        startCapture()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!completed) {
            stateJob?.cancel()
            timeoutJob?.cancel()
            container.controller.stopVoice()
            startCapture()
        }
    }

    private fun startCapture() {
        started = true
        completed = false
        val decision = MicCaptureGuard.decide(
            hasRecordAudioPermission = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
            microphoneAllowedByOs = microphoneAllowedByOs(),
            recognitionAvailable = SpeechRecognizer.isRecognitionAvailable(this),
        )
        if (decision is MicCaptureDecision.Blocked) {
            val messageRes = when (decision.reason) {
                MicCaptureBlock.STT_UNAVAILABLE -> R.string.widget_stt_unavailable
                else -> R.string.widget_mic_unavailable
            }
            JarvisLog.i("widget", "захват остановлен: " + decision.reason.name)
            complete(getString(messageRes))
            return
        }
        val controller = container.controller
        val session = WidgetCaptureSession(WidgetCaptureSnapshot.from(controller.state.value))
        stateJob = scope.launch {
            controller.state.collect { state ->
                val reply = session.onState(WidgetCaptureSnapshot.from(state))
                if (reply != null) complete(reply)
            }
        }
        timeoutJob = scope.launch {
            delay(MicWidgetContract.CAPTURE_TIMEOUT_MILLIS)
            if (!completed) {
                controller.stopVoice()
                container.tts.speak(ListeningSession.NO_SPEECH)
                complete(ListeningSession.NO_SPEECH)
            }
        }
        JarvisLog.i("widget", "голосовой захват: старт")
        controller.startListening()
    }

    private fun complete(message: String) {
        if (completed) return
        completed = true
        timeoutJob?.cancel()
        JarvisLog.i("widget", "голосовой захват: ответ")
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }

    private fun microphoneAllowedByOs(): Boolean = try {
        val ops = getSystemService(AppOpsManager::class.java) ?: return true
        val mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_RECORD_AUDIO, Process.myUid(), packageName)
        MicCaptureGuard.opModeAllowsRecording(mode)
    } catch (e: Exception) {
        true
    }

    override fun onDestroy() {
        if (started && !completed) {
            container.controller.stopVoice()
        }
        timeoutJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }
}
