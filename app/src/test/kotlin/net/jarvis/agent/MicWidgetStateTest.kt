package net.jarvis.agent

import net.jarvis.agent.widget.MicWidgetContract
import net.jarvis.agent.widget.MicWidgetLogic
import net.jarvis.agent.widget.MicWidgetSnapshot
import net.jarvis.agent.widget.MicWidgetState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Блок 15: переходы состояний виджета «Джарвис — микрофон» на чистой логике. */
class MicWidgetStateTest {

    @Test
    fun updateAlwaysReturnsIdle() {
        val after = MicWidgetLogic.onUpdate()

        assertEquals(MicWidgetSnapshot.IDLE, after)
        assertEquals(MicWidgetState.IDLE, after.state)
        assertEquals(MicWidgetSnapshot.NO_DEADLINE, after.deadlineMillis)
    }

    @Test
    fun tapMovesToListeningWithSafetyDeadline() {
        val after = MicWidgetLogic.onTap(nowMillis = 1_000L)

        assertEquals(MicWidgetState.LISTENING, after.state)
        assertEquals(1_000L + MicWidgetLogic.LISTENING_TIMEOUT_MILLIS, after.deadlineMillis)
    }

    @Test
    fun safetyTimeoutIsLongerThanCaptureTimeout() {
        assertTrue(
            "Страховка виджета не должна гасить цвет раньше 20-секундного таймаута захвата",
            MicWidgetLogic.LISTENING_TIMEOUT_MILLIS > MicWidgetContract.CAPTURE_TIMEOUT_MILLIS,
        )
    }

    @Test
    fun captureFinishedReturnsToIdle() {
        val listening = MicWidgetLogic.onTap(nowMillis = 1_000L)
        assertEquals(MicWidgetState.LISTENING, listening.state)

        val finished = MicWidgetLogic.onCaptureFinished()

        assertEquals(MicWidgetState.IDLE, finished.state)
        assertEquals(MicWidgetSnapshot.NO_DEADLINE, finished.deadlineMillis)
    }

    @Test
    fun safetyTimeoutBeforeDeadlineKeepsListening() {
        val listening = MicWidgetLogic.onTap(nowMillis = 1_000L)

        val still = MicWidgetLogic.onSafetyTimeout(listening, nowMillis = listening.deadlineMillis - 1)

        assertEquals(listening, still)
    }

    @Test
    fun safetyTimeoutAtDeadlineReturnsToIdle() {
        val listening = MicWidgetLogic.onTap(nowMillis = 1_000L)

        assertEquals(
            MicWidgetSnapshot.IDLE,
            MicWidgetLogic.onSafetyTimeout(listening, nowMillis = listening.deadlineMillis),
        )
        assertEquals(
            MicWidgetSnapshot.IDLE,
            MicWidgetLogic.onSafetyTimeout(listening, nowMillis = listening.deadlineMillis + 60_000L),
        )
    }

    @Test
    fun safetyTimeoutKeepsIdleAsIs() {
        assertEquals(
            MicWidgetSnapshot.IDLE,
            MicWidgetLogic.onSafetyTimeout(MicWidgetSnapshot.IDLE, nowMillis = 999_999L),
        )
    }

    @Test
    fun repeatTapWhileListeningStaysListeningAndRefreshesDeadline() {
        val first = MicWidgetLogic.onTap(nowMillis = 1_000L)
        val second = MicWidgetLogic.onTap(nowMillis = 5_000L)

        assertEquals(MicWidgetState.LISTENING, second.state)
        assertEquals(5_000L + MicWidgetLogic.LISTENING_TIMEOUT_MILLIS, second.deadlineMillis)
        assertTrue(second.deadlineMillis > first.deadlineMillis)
        assertEquals(
            "Старый дедлайн после повторного тапа уже не гасит цвет",
            MicWidgetState.LISTENING,
            MicWidgetLogic.onSafetyTimeout(second, nowMillis = first.deadlineMillis).state,
        )
    }

    @Test
    fun blockedCaptureFlashesErrorThenReturnsToIdleByTimeout() {
        val error = MicWidgetLogic.onCaptureBlocked(nowMillis = 2_000L)

        assertEquals(MicWidgetState.ERROR, error.state)
        assertEquals(2_000L + MicWidgetLogic.ERROR_FLASH_MILLIS, error.deadlineMillis)
        assertEquals(error, MicWidgetLogic.onSafetyTimeout(error, nowMillis = error.deadlineMillis - 1))
        assertEquals(MicWidgetSnapshot.IDLE, MicWidgetLogic.onSafetyTimeout(error, nowMillis = error.deadlineMillis))
    }

    @Test
    fun tapAfterErrorStartsListeningAgain() {
        val error = MicWidgetLogic.onCaptureBlocked(nowMillis = 2_000L)
        assertEquals(MicWidgetState.ERROR, error.state)

        val after = MicWidgetLogic.onTap(nowMillis = 3_000L)

        assertEquals(MicWidgetState.LISTENING, after.state)
        assertEquals(3_000L + MicWidgetLogic.LISTENING_TIMEOUT_MILLIS, after.deadlineMillis)
    }

    @Test
    fun errorFlashIsShorterThanListeningTimeout() {
        assertTrue(MicWidgetLogic.ERROR_FLASH_MILLIS in 1..MicWidgetLogic.LISTENING_TIMEOUT_MILLIS)
    }
}
