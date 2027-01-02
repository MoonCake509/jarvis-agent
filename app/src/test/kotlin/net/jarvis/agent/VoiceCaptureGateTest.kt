package net.jarvis.agent

import android.content.Intent
import net.jarvis.agent.widget.MicWidgetContract
import net.jarvis.agent.widget.VoiceCaptureGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Блок 21 (H2), блок 22 (ADR-129): кто может открыть голосовой захват.
 * Активность экспортирована ради роли ассистента, поэтому решение вынесено
 * в чистую функцию и проверяется без устройства.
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
    fun systemUiAssistIsAllowed() {
        assertTrue(
            VoiceCaptureGate.allow(
                Intent.ACTION_ASSIST,
                VoiceCaptureGate.SYSTEMUI_PACKAGE,
                own,
                roleHeld = true,
            ),
        )
        assertTrue(
            "SystemUI открывает ассистента и без отдельной проверки роли в предикате",
            VoiceCaptureGate.allow(
                Intent.ACTION_ASSIST,
                VoiceCaptureGate.SYSTEMUI_PACKAGE,
                own,
                roleHeld = false,
            ),
        )
        assertFalse(
            "SystemUI с другим действием не открывает захват",
            VoiceCaptureGate.allow(
                MicWidgetContract.CAPTURE_ACTION,
                VoiceCaptureGate.SYSTEMUI_PACKAGE,
                own,
                roleHeld = true,
            ),
        )
        assertFalse(
            VoiceCaptureGate.allow(null, VoiceCaptureGate.SYSTEMUI_PACKAGE, own, roleHeld = true),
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
    fun assistWithHeldRoleIsAllowedForDisclosedCaller() {
        assertTrue(
            "при активной роли ассистента ACTION_ASSIST открывает захват",
            VoiceCaptureGate.allow(Intent.ACTION_ASSIST, foreign, own, roleHeld = true),
        )
        assertFalse(
            "сторонний пакет с ACTION_ASSIST без роли получает отказ",
            VoiceCaptureGate.allow(Intent.ACTION_ASSIST, foreign, own, roleHeld = false),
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
    fun foreignPackageWithoutAssistIsRefusedEvenWithAssistantRole() {
        assertFalse(VoiceCaptureGate.allow(MicWidgetContract.CAPTURE_ACTION, foreign, own, roleHeld = true))
        assertFalse(VoiceCaptureGate.allow("android.intent.action.VIEW", foreign, own, roleHeld = true))
        assertFalse(VoiceCaptureGate.allow(null, foreign, own, roleHeld = true))
    }

    @Test
    fun unknownAndMissingCallerAreRefused() {
        assertFalse(VoiceCaptureGate.allow(Intent.ACTION_ASSIST, null, own, roleHeld = true))
        assertFalse(VoiceCaptureGate.allow(MicWidgetContract.CAPTURE_ACTION, null, own, roleHeld = true))
        assertFalse(
            VoiceCaptureGate.allow(Intent.ACTION_ASSIST, VoiceCaptureGate.UNKNOWN_CALLER, own, roleHeld = true),
        )
        assertFalse(
            VoiceCaptureGate.allow(
                MicWidgetContract.CAPTURE_ACTION,
                VoiceCaptureGate.UNKNOWN_CALLER,
                own,
                roleHeld = true,
            ),
        )
    }

    @Test
    fun gateUsesTheSameActionAsTheWidget() {
        assertEquals(MicWidgetContract.CAPTURE_ACTION, VoiceCaptureGate.OWN_CAPTURE_ACTION)
        assertEquals("net.jarvis.agent.action.WIDGET_VOICE_CAPTURE", VoiceCaptureGate.OWN_CAPTURE_ACTION)
    }
}
