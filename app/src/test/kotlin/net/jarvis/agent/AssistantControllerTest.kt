package net.jarvis.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import net.jarvis.agent.assistant.AssistantController
import net.jarvis.agent.bridge.SummaryProvider
import net.jarvis.agent.core.ConfirmMode
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.GateConfig
import net.jarvis.agent.di.CancelHub
import net.jarvis.agent.voice.ListeningSession
import net.jarvis.agent.voice.SttEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Голосовая петля: кнопка → распознавание → агент → ответ вслух. */
class AssistantControllerTest {

    private class Rig(val controller: AssistantController, val stt: FakeStt, val tts: FakeTts)

    private fun rig(harness: Harness): Rig {
        val stt = FakeStt()
        val tts = FakeTts()
        val controller = AssistantController(
            agent = harness.agent,
            nlu = harness.nlu,
            factory = harness.factory,
            stt = stt,
            tts = tts,
            journal = harness.journal,
            summary = SummaryProvider(harness.store, harness.battery, harness.clock),
            deviceState = { DeviceState() },
            scope = CoroutineScope(Dispatchers.Unconfined),
            clock = harness.clock,
        )
        return Rig(controller, stt, tts)
    }

    /** Окно подтверждения закрывается само — ждём этого, а не угадываем паузу. */
    private fun awaitConfirmationClosed(controller: AssistantController, timeoutMillis: Long = 3_000L) {
        var waited = 0L
        while (controller.state.value.confirmation != null && waited < timeoutMillis) {
            Thread.sleep(20L)
            waited += 20L
        }
    }

    @Test
    fun spokenPhraseGoesThroughAgentToSpeech() {
        val harness = Harness()
        val rig = rig(harness)

        rig.controller.startListening()
        assertTrue(rig.controller.state.value.listening)
        rig.stt.emit(SttEvent.Final("Включи фонарик", 0.9))

        assertTrue(harness.flashlight.on)
        assertEquals("Фонарик включён.", rig.controller.state.value.result)
        assertTrue(rig.tts.spoken.contains("Фонарик включён."))
        assertFalse(rig.controller.state.value.listening)
    }

    @Test
    fun holdAndReleaseStartsAndStopsListening() {
        val harness = Harness()
        val rig = rig(harness)

        rig.controller.startListening()
        rig.controller.stopListening()

        assertEquals(1, rig.stt.starts)
        assertEquals(1, rig.stt.stops)
        assertFalse(rig.controller.state.value.listening)
    }

    @Test
    fun partialPhraseIsShownOnScreenOnly() {
        val harness = Harness()
        val rig = rig(harness)

        rig.controller.startListening()
        rig.stt.emit(SttEvent.Partial("таймер на"))

        assertEquals("таймер на", rig.controller.state.value.partial)
        assertEquals("", rig.controller.state.value.result)
    }

    @Test
    fun unrecognisedSpeechAsksToRepeat() {
        val harness = Harness()
        val rig = rig(harness)

        rig.controller.startListening()
        rig.stt.emit(SttEvent.NoMatch)

        assertEquals(ListeningSession.NO_SPEECH, rig.controller.state.value.result)
        assertTrue(rig.tts.spoken.contains(ListeningSession.NO_SPEECH))
    }

    @Test
    fun emptyPhraseIsNotSentToAgent() {
        val harness = Harness()
        val rig = rig(harness)

        rig.controller.startListening()
        rig.stt.emit(SttEvent.Final("   ", 1.0))

        assertEquals(ListeningSession.NO_SPEECH, rig.controller.state.value.result)
        assertFalse(harness.flashlight.on)
    }

    @Test
    fun recogniserErrorIsReportedHonestly() {
        val harness = Harness()
        val rig = rig(harness)

        rig.controller.startListening()
        rig.stt.emit(SttEvent.Error("нет микрофона"))

        assertTrue(rig.controller.state.value.result.contains("нет микрофона"))
    }

    @Test
    fun levelThreeShowsConfirmationAndWaitsForYes() {
        val harness = Harness(gateConfig = GateConfig(countdownMillis = 200, yesWindowMillis = 5_000))
        val rig = rig(harness)

        rig.stt.emit(SttEvent.Final("Запиши заметку: купить хлеб", 1.0))
        rig.stt.emit(SttEvent.Final("Удали заметку", 1.0))

        val confirmation = rig.controller.state.value.confirmation
        assertNotNull(confirmation)
        assertEquals(3, confirmation!!.level)
        assertEquals(ConfirmMode.YES, confirmation.mode)

        rig.controller.answerYes()

        assertNull(rig.controller.state.value.confirmation)
        assertTrue(rig.controller.state.value.result.contains("Удалил заметку"))
    }

    @Test
    fun levelThreeSilenceCancelsWithoutDeleting() {
        val harness = Harness(gateConfig = GateConfig(yesWindowMillis = 60))
        val rig = rig(harness)

        rig.stt.emit(SttEvent.Final("Запиши заметку: купить хлеб", 1.0))
        rig.stt.emit(SttEvent.Final("Удали заметку", 1.0))
        assertNotNull(rig.controller.state.value.confirmation)

        awaitConfirmationClosed(rig.controller)

        assertNull(rig.controller.state.value.confirmation)
        assertTrue(rig.controller.state.value.result.contains("Подтверждение не получено"))
        val notes = runBlocking { harness.store.notes() }
        assertEquals(1, notes.size)
    }

    @Test
    fun levelTwoCountdownIsConfirmedBySilence() {
        val harness = Harness(gateConfig = GateConfig(countdownMillis = 60))
        val rig = rig(harness)

        rig.stt.emit(SttEvent.Final("Позвони маме", 1.0))
        assertNotNull(rig.controller.state.value.confirmation)

        awaitConfirmationClosed(rig.controller)

        assertNull(rig.controller.state.value.confirmation)
        assertEquals(listOf("+79990001122" to false), harness.dialer.calls)
    }

    @Test
    fun cancelWordStopsVoiceAndConfirmation() {
        val hub = CancelHub()
        val harness = Harness(gateConfig = GateConfig(countdownMillis = 5_000), cancelHandler = hub)
        val rig = rig(harness)
        hub.bind(rig.controller::stopVoice, rig.controller::isIdle)

        rig.stt.emit(SttEvent.Final("Позвони маме", 1.0))
        assertNotNull(rig.controller.state.value.confirmation)

        rig.stt.emit(SttEvent.Final("Отмена", 1.0))

        assertNull(rig.controller.state.value.confirmation)
        assertEquals("Отменил. Ничего не делаю.", rig.controller.state.value.result)
        assertTrue(harness.dialer.calls.isEmpty())
        assertTrue(rig.tts.stops > 0)
    }

    @Test
    fun undoButtonReversesLastAction() {
        val harness = Harness()
        val rig = rig(harness)

        rig.stt.emit(SttEvent.Final("Включи фонарик", 1.0))
        assertTrue(rig.controller.state.value.undoAvailable)

        rig.controller.undo()

        assertFalse(harness.flashlight.on)
        assertTrue(rig.controller.state.value.result.contains("Отменил"))
    }

    @Test
    fun detailsToggleAndSummaryRefresh() {
        val harness = Harness()
        val rig = rig(harness)

        assertFalse(rig.controller.state.value.detailsExpanded)
        rig.controller.toggleDetails()
        assertTrue(rig.controller.state.value.detailsExpanded)
        assertEquals("Ничего не запланировано", rig.controller.state.value.summary.title)
    }

    @Test
    fun idleAfterCancel() {
        val harness = Harness()
        val rig = rig(harness)

        assertTrue(rig.controller.isIdle())
        rig.controller.startListening()
        assertFalse(rig.controller.isIdle())
        rig.controller.stopVoice()
        assertTrue(rig.controller.isIdle())
    }
}
