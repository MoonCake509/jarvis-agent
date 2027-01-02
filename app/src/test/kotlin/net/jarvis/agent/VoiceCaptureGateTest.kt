package net.jarvis.agent

import android.content.Intent
import net.jarvis.agent.widget.MicWidgetContract
import net.jarvis.agent.widget.VoiceCaptureGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Блок 21 (H2): кто может открыть голосовой захват. Активность экспортирована
 * ради роли ассистента, поэтому решение вынесено в чистую функцию и проверяется
 * без устройства.
 */
class VoiceCaptureGateTest {

    private val own = "net.jarvis.agent"
    private val foreign = "com.other.app"

    @Test
    fun ownPackageIsAlwaysAllowed() {
        assertTrue(VoiceCaptureGate.allow(MicWidgetContract.CAPTURE_ACTION, own, own, roleHeld = false))
        assertTrue(VoiceCaptureGate.allow(Intent.ACTION_ASSIST, own, own, roleHeld = false))
        assertTrue(VoiceCaptureGate.allow(null, own, own, roleHeld = false))
        assertTrue(VoiceCaptureGate.allow("android.intent.action.VIEW", own, own, roleHeld = true))
    }

    @Test
    fun widgetAndTileActionIsAllowedWhenIdentityIsNotDisclosed() {
        assertTrue(
            VoiceCaptureGate.allow(
                MicWidgetContract.CAPTURE_ACTION,
                VoiceCaptureGate.UNDISCLOSED_CALLER,
                own,
                roleHeld = false,
            ),
        )
    }

    @Test
    fun systemAssistRequiresAssistantRole() {
        assertTrue(
            VoiceCaptureGate.allow(Intent.ACTION_ASSIST, VoiceCaptureGate.SYSTEM_CALLER, own, roleHeld = true),
        )
        assertFalse(
            VoiceCaptureGate.allow(Intent.ACTION_ASSIST, VoiceCaptureGate.SYSTEM_CALLER, own, roleHeld = false),
        )
        assertTrue(
            VoiceCaptureGate.allow(
                Intent.ACTION_ASSIST,
                VoiceCaptureGate.UNDISCLOSED_CALLER,
                own,
                roleHeld = true,
            ),
        )
        assertFalse(
            VoiceCaptureGate.allow(
                Intent.ACTION_ASSIST,
                VoiceCaptureGate.UNDISCLOSED_CALLER,
                own,
                roleHeld = false,
            ),
        )
    }

    @Test
    fun anythingButAssistIsRefusedForNonOwnCallers() {
        assertFalse(VoiceCaptureGate.allow(null, VoiceCaptureGate.SYSTEM_CALLER, own, roleHeld = true))
        assertFalse(VoiceCaptureGate.allow(null, VoiceCaptureGate.UNDISCLOSED_CALLER, own, roleHeld = true))
        assertFalse(
            VoiceCaptureGate.allow(
                "android.intent.action.MAIN",
                VoiceCaptureGate.SYSTEM_CALLER,
                own,
                roleHeld = true,
            ),
        )
        assertFalse(
            VoiceCaptureGate.allow(
                MicWidgetContract.CAPTURE_ACTION,
                VoiceCaptureGate.SYSTEM_CALLER,
                own,
                roleHeld = true,
            ),
        )
    }

    @Test
    fun foreignPackageIsRefusedEvenWithAssistantRole() {
        assertFalse(VoiceCaptureGate.allow(Intent.ACTION_ASSIST, foreign, own, roleHeld = true))
        assertFalse(VoiceCaptureGate.allow(MicWidgetContract.CAPTURE_ACTION, foreign, own, roleHeld = true))
        assertFalse(VoiceCaptureGate.allow(null, foreign, own, roleHeld = true))
    }

    @Test
    fun unknownAndMissingCallerAreRefused() {
        assertFalse(VoiceCaptureGate.allow(Intent.ACTION_ASSIST, null, own, roleHeld = true))
        assertFalse(VoiceCaptureGate.allow(MicWidgetContract.CAPTURE_ACTION, null, own, roleHeld = true))
        assertFalse(
            VoiceCaptureGate.allow(Intent.ACTION_ASSIST, VoiceCaptureGate.UNKNOWN_CALLER, own, roleHeld = true),
        )
    }

    @Test
    fun gateUsesTheSameActionAsTheWidget() {
        assertEquals(MicWidgetContract.CAPTURE_ACTION, VoiceCaptureGate.OWN_CAPTURE_ACTION)
        assertEquals("net.jarvis.agent.action.WIDGET_VOICE_CAPTURE", VoiceCaptureGate.OWN_CAPTURE_ACTION)
    }
}
