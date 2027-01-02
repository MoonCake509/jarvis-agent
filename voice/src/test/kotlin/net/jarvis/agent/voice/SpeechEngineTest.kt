package net.jarvis.agent.voice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Блок 18, пункт 2: выбор движка распознавания и честный отказ. */
@OptIn(ExperimentalCoroutinesApi::class)
class SpeechEngineTest {

    private class FakeSpeechToText : SpeechToText {

        private val _events = MutableSharedFlow<SttEvent>(extraBufferCapacity = 8)
        override val events: Flow<SttEvent> = _events.asSharedFlow()

        var started = 0
        var held = 0
        var stopped = 0
        var cancelled = 0

        override val listening: Boolean get() = started + held > stopped

        override fun start(language: String) {
            started += 1
        }

        override fun startHeld(language: String) {
            held += 1
        }

        override fun stop() {
            stopped += 1
        }

        override fun cancel() {
            cancelled += 1
        }

        suspend fun emit(event: SttEvent) {
            _events.emit(event)
        }
    }

    @Test
    fun switcherForwardsEventsOfSelectedEngine() = runTest {
        val engine = FakeSpeechToText()
        val switch = SwitchingSpeechToText(CoroutineScope(UnconfinedTestDispatcher(testScheduler))) { engine }
        val received = mutableListOf<SttEvent>()
        val collector = launch { switch.events.collect { received += it } }
        advanceUntilIdle()

        switch.start("ru-RU")
        engine.emit(SttEvent.Partial("привет"))
        advanceUntilIdle()

        assertEquals(1, engine.started)
        assertTrue(received.contains(SttEvent.Partial("привет")))

        switch.stop()
        assertEquals(1, engine.stopped)
        assertEquals(0, engine.cancelled)

        switch.cancel()
        assertEquals(1, engine.cancelled)
        collector.cancel()
    }

    @Test
    fun switcherPicksEngineOnEveryStart() = runTest {
        val system = FakeSpeechToText()
        val offline = FakeSpeechToText()
        var pickOffline = false
        val switch = SwitchingSpeechToText(CoroutineScope(UnconfinedTestDispatcher(testScheduler))) {
            if (pickOffline) offline else system
        }

        switch.start("ru-RU")
        pickOffline = true
        switch.start("ru-RU")

        assertEquals(1, system.started)
        assertEquals(1, offline.started)
    }

    @Test
    fun switcherForwardsHeldStart() = runTest {
        val engine = FakeSpeechToText()
        val switch = SwitchingSpeechToText(CoroutineScope(UnconfinedTestDispatcher(testScheduler))) { engine }

        switch.startHeld("ru-RU")

        assertEquals(1, engine.held)
        assertEquals(0, engine.started)
    }

    @Test
    fun unavailableEngineReportsReason() = runTest {
        val engine = UnavailableSpeechToText("нет модели")
        val received = mutableListOf<SttEvent>()
        val collector = launch { engine.events.collect { received += it } }
        advanceUntilIdle()

        engine.start("ru-RU")
        advanceUntilIdle()

        assertEquals(listOf<SttEvent>(SttEvent.Error("нет модели")), received)
        assertEquals(false, engine.listening)
        collector.cancel()
    }
}
