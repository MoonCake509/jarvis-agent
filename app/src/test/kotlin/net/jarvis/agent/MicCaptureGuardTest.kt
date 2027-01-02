package net.jarvis.agent

import net.jarvis.agent.widget.MicCaptureBlock
import net.jarvis.agent.widget.MicCaptureDecision
import net.jarvis.agent.widget.MicCaptureGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Блок 14: честный отказ виджета до запуска записи. */
class MicCaptureGuardTest {

    @Test
    fun startsOnlyWhenPermissionOsModeAndRecognizerAreReady() {
        assertEquals(
            MicCaptureDecision.Start,
            MicCaptureGuard.decide(
                hasRecordAudioPermission = true,
                microphoneAllowedByOs = true,
                recognitionAvailable = true,
            ),
        )
    }

    @Test
    fun missingPermissionBlocksWithHonestReason() {
        assertEquals(
            MicCaptureDecision.Blocked(MicCaptureBlock.NO_PERMISSION),
            MicCaptureGuard.decide(
                hasRecordAudioPermission = false,
                microphoneAllowedByOs = true,
                recognitionAvailable = true,
            ),
        )
    }

    @Test
    fun osMicrophoneBlockBlocksEvenWithPermission() {
        assertEquals(
            MicCaptureDecision.Blocked(MicCaptureBlock.MIC_BLOCKED_BY_OS),
            MicCaptureGuard.decide(
                hasRecordAudioPermission = true,
                microphoneAllowedByOs = false,
                recognitionAvailable = true,
            ),
        )
    }

    @Test
    fun unavailableRecognizerBlocksWithHonestReason() {
        assertEquals(
            MicCaptureDecision.Blocked(MicCaptureBlock.STT_UNAVAILABLE),
            MicCaptureGuard.decide(
                hasRecordAudioPermission = true,
                microphoneAllowedByOs = true,
                recognitionAvailable = false,
            ),
        )
    }

    @Test
    fun offlineRecognizerAllowsCaptureWithoutSystemOne() {
        assertEquals(
            MicCaptureDecision.Start,
            MicCaptureGuard.decide(
                hasRecordAudioPermission = true,
                microphoneAllowedByOs = true,
                recognitionAvailable = false,
                offlineRecognitionAvailable = true,
            ),
        )
        assertEquals(
            MicCaptureDecision.Blocked(MicCaptureBlock.STT_UNAVAILABLE),
            MicCaptureGuard.decide(
                hasRecordAudioPermission = true,
                microphoneAllowedByOs = true,
                recognitionAvailable = false,
                offlineRecognitionAvailable = false,
            ),
        )
    }

    @Test
    fun opModeAllowsRecordingUnlessIgnoredOrErrored() {
        assertTrue(MicCaptureGuard.opModeAllowsRecording(0))
        assertTrue(MicCaptureGuard.opModeAllowsRecording(3))
        assertTrue(MicCaptureGuard.opModeAllowsRecording(-1))
        assertFalse(MicCaptureGuard.opModeAllowsRecording(1))
        assertFalse(MicCaptureGuard.opModeAllowsRecording(2))
    }
}
