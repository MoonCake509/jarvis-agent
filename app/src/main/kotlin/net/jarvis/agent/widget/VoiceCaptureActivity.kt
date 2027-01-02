package net.jarvis.agent.widget

import android.Manifest
import android.app.Activity
import android.app.AppOpsManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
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
import net.jarvis.agent.assistant.AssistantRole
import net.jarvis.agent.core.JarvisLog
import net.jarvis.agent.voice.ListeningSession

/**
 * Прозрачная activity виджета: даёт приложению передний план для RECORD_AUDIO,
 * запускает существующую голосовую петлю и закрывается после первого ответа.
 * Главный экран приложения при этом не открывается.
 *
 * Блок 15: activity переключает видимое состояние виджета — «слушаю» (акцентная плитка)
 * до старта распознавания, «ошибка» (красная вспышка) при отказе и обратно в обычное
 * при завершении или в onDestroy, если activity закрыли посреди захвата.
 */
class VoiceCaptureActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateJob: Job? = null
    private var timeoutJob: Job? = null
    private var started = false
    private var completed = false
    private var blocked = false

    private val container get() = (application as JarvisApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Блок 21 (H2): инициатор проверяется до микрофона, звука и тоста.
        if (!allowedByInitiator(intent)) {
            refuse()
            return
        }
        setContentView(FrameLayout(this))
        startCapture()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!allowedByInitiator(intent)) {
            refuse()
            return
        }
        if (!completed) {
            stateJob?.cancel()
            timeoutJob?.cancel()
            container.controller.stopVoice()
            startCapture()
        }
    }

    /** Кто открыл захват: свой пакет, система, нераскрытая личность или чужой пакет. */
    private fun resolveCaller(): String? {
        callingPackage?.let { return it }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            return VoiceCaptureGate.UNDISCLOSED_CALLER
        }
        val uid = runCatching { getLaunchedFromUid() }.getOrDefault(Process.INVALID_UID)
        return when {
            uid == Process.INVALID_UID -> VoiceCaptureGate.UNDISCLOSED_CALLER
            uid == Process.myUid() -> packageName
            uid == Process.SYSTEM_UID || uid == Process.ROOT_UID -> VoiceCaptureGate.SYSTEM_CALLER
            else -> {
                // У SystemUI общий uid с другими системными пакетами: пакет
                // SystemUI мог оказаться в списке не первым (блок 22, ADR-129).
                val packages = packageManager.getPackagesForUid(uid)
                when {
                    packages == null -> VoiceCaptureGate.UNKNOWN_CALLER
                    VoiceCaptureGate.SYSTEMUI_PACKAGE in packages -> VoiceCaptureGate.SYSTEMUI_PACKAGE
                    else -> packages.firstOrNull() ?: VoiceCaptureGate.UNKNOWN_CALLER
                }
            }
        }
    }

    private fun allowedByInitiator(intent: Intent): Boolean =
        VoiceCaptureGate.allow(
            action = intent.action,
            callingPackage = resolveCaller(),
            ownPackage = packageName,
            roleHeld = AssistantRole.held(this),
        )

    /** Чужой вызов: закрыться сразу — без микрофона, звука и тоста. */
    private fun refuse() {
        stateJob?.cancel()
        timeoutJob?.cancel()
        if (started && !completed) {
            container.controller.stopVoice()
            MicWidgetController.showIdle(this)
        }
        started = false
        completed = true
        JarvisLog.w("widget", "запуск отклонён: инициатор не наш и не системный ассистент")
        finish()
    }

    private fun startCapture() {
        started = true
        completed = false
        blocked = false
        val decision = MicCaptureGuard.decide(
            hasRecordAudioPermission = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
            microphoneAllowedByOs = microphoneAllowedByOs(),
            recognitionAvailable = SpeechRecognizer.isRecognitionAvailable(this),
            offlineRecognitionAvailable = container.tinyAsr.ready(),
        )
        if (decision is MicCaptureDecision.Blocked) {
            blocked = true
            val messageRes = when (decision.reason) {
                MicCaptureBlock.STT_UNAVAILABLE -> R.string.widget_stt_unavailable
                else -> R.string.widget_mic_unavailable
            }
            JarvisLog.i("widget", "захват остановлен: " + decision.reason.name)
            MicWidgetController.showError(this)
            complete(getString(messageRes))
            return
        }
        // Цвет меняется в момент обработки нажатия — до старта распознавания, а не после ответа.
        MicWidgetController.showListening(this)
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
        // Блок 21 (M7): у виджета, плитки и ассистента кнопки «отпустил» нет —
        // запись заканчивается сама по тишине.
        controller.startListening(hold = false)
    }

    private fun complete(message: String) {
        if (completed) return
        completed = true
        timeoutJob?.cancel()
        if (!blocked) MicWidgetController.showIdle(this)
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
            MicWidgetController.showIdle(this)
        }
        timeoutJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }
}
