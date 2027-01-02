package net.jarvis.agent.widget

enum class MicCaptureBlock {
    NO_PERMISSION,
    MIC_BLOCKED_BY_OS,
    STT_UNAVAILABLE,
}

sealed class MicCaptureDecision {
    object Start : MicCaptureDecision()
    data class Blocked(val reason: MicCaptureBlock) : MicCaptureDecision()
}

/** Решает до запуска записи, можно ли начинать голосовой захват, и называет честную причину отказа. */
object MicCaptureGuard {

    fun decide(
        hasRecordAudioPermission: Boolean,
        microphoneAllowedByOs: Boolean,
        recognitionAvailable: Boolean,
        /** Офлайн-распознавание (tinyasr) готово: системного движка может не быть. */
        offlineRecognitionAvailable: Boolean = false,
    ): MicCaptureDecision = when {
        !hasRecordAudioPermission -> MicCaptureDecision.Blocked(MicCaptureBlock.NO_PERMISSION)
        !microphoneAllowedByOs -> MicCaptureDecision.Blocked(MicCaptureBlock.MIC_BLOCKED_BY_OS)
        !recognitionAvailable && !offlineRecognitionAvailable ->
            MicCaptureDecision.Blocked(MicCaptureBlock.STT_UNAVAILABLE)
        else -> MicCaptureDecision.Start
    }

    /**
     * AppOps-режим микрофона: запрещают только MODE_IGNORED (1) и MODE_ERRORED (2).
     * MODE_ALLOWED (0), MODE_FOREGROUND (3) и MODE_DEFAULT (-1) запись разрешают.
     */
    fun opModeAllowsRecording(mode: Int): Boolean = mode != 1 && mode != 2
}
