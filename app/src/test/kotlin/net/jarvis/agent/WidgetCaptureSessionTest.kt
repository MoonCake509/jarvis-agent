package net.jarvis.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import net.jarvis.agent.assistant.AssistantController
import net.jarvis.agent.bridge.SummaryProvider
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.voice.SttEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Блок 14: когда виджет считает, что ответ получен, и сквозной путь через тот же контроллер. */
class WidgetCaptureSessionTest {

    private fun snapshot(
        listening: Boolean = false,
        partial: String = "",
        result: String = "",
        prompt: String? = null,
    ) = net.jarvis.agent.widget.WidgetCaptureSnapshot(listening, partial, result, prompt)

    @Test
    fun staleResultBeforeListeningIsIgnored() {
        val initial = snapshot(result = "Старый ответ")
        val session = net.jarvis.agent.widget.WidgetCaptureSession(initial)

        assertNull(session.onState(initial))
        assertNull(session.onState(snapshot(result = "Старый ответ")))
    }

    @Test
    fun answerAfterListeningIsReturnedOnce() {
        val session = net.jarvis.agent.widget.WidgetCaptureSession(snapshot(result = "Старый ответ"))

        assertNull(session.onState(snapshot(listening = true, partial = "включи", result = "Старый ответ")))
        assertEquals(
            "Фонарик включён.",
            session.onState(snapshot(result = "Фонарик включён.")),
        )
        assertNull(session.onState(snapshot(result = "Другой ответ")))
    }

    @Test
    fun partialDoesNotFinishCapture() {
        val session = net.jarvis.agent.widget.WidgetCaptureSession(snapshot())

        assertNull(session.onState(snapshot(listening = true, partial = "таймер на")))
        assertNull(session.onState(snapshot(listening = true, partial = "таймер на 5 минут")))
    }

    @Test
    fun confirmationPromptAfterListeningIsReturned() {
        val session = net.jarvis.agent.widget.WidgetCaptureSession(snapshot(result = "Старый ответ"))

        assertNull(session.onState(snapshot(listening = true)))
        assertEquals(
            "Позвонить маме?",
            session.onState(snapshot(prompt = "Позвонить маме?")),
        )
    }

    @Test
    fun oldConfirmationIsIgnoredUntilNewListening() {
        val initial = snapshot(prompt = "Старый вопрос")
        val session = net.jarvis.agent.widget.WidgetCaptureSession(initial)

        assertNull(session.onState(initial))
        assertNull(session.onState(snapshot(listening = true, prompt = "Старый вопрос")))
        assertEquals(
            "Новый вопрос",
            session.onState(snapshot(prompt = "Новый вопрос")),
        )
    }

    @Test
    fun immediateErrorWithoutObservedListeningIsReturned() {
        val session = net.jarvis.agent.widget.WidgetCaptureSession(snapshot(result = "Старый ответ"))

        assertEquals(
            "Не получилось распознать: нет сети.",
            session.onState(snapshot(result = "Не получилось распознать: нет сети.")),
        )
    }

    @Test
    fun widgetSessionReceivesFlashlightReplyFromSameController() {
        val harness = Harness()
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
        controller.submit("Включи фонарик")
        assertEquals("Фонарик включён.", controller.state.value.result)
        harness.flashlight.on = false

        val session = net.jarvis.agent.widget.WidgetCaptureSession(
            net.jarvis.agent.widget.WidgetCaptureSnapshot.from(controller.state.value),
        )
        controller.startListening()
        assertNull(
            session.onState(net.jarvis.agent.widget.WidgetCaptureSnapshot.from(controller.state.value)),
        )

        stt.emit(SttEvent.Final("Включи фонарик", 0.9))

        val reply = session.onState(
            net.jarvis.agent.widget.WidgetCaptureSnapshot.from(controller.state.value),
        )
        assertEquals("Фонарик включён.", reply)
        assertTrue(harness.flashlight.on)
        assertTrue(tts.spoken.count { it == "Фонарик включён." } >= 2)
    }
}
