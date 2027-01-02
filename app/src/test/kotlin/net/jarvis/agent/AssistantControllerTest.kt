package net.jarvis.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import net.jarvis.agent.assistant.AssistantController
import net.jarvis.agent.bridge.FallbackRouter
import net.jarvis.agent.bridge.SummaryProvider
import net.jarvis.agent.core.ConfirmMode
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.GateConfig
import net.jarvis.agent.di.CancelHub
import net.jarvis.agent.llm.ChatMessage
import net.jarvis.agent.llm.LlmAnswer
import net.jarvis.agent.llm.LlmClient
import net.jarvis.agent.llm.LlmResult
import net.jarvis.agent.llm.LlmRouter
import net.jarvis.agent.voice.ListeningSession
import net.jarvis.agent.voice.SttEvent
import net.jarvis.agent.voice.TextToSpeech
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

    /** Ответ на фразе, ушедшей в модель, приходит из IO-потока — ждём его. */
    private fun awaitResult(controller: AssistantController, expected: String, timeoutMillis: Long = 3_000L) {
        var waited = 0L
        while (waited < timeoutMillis) {
            if (controller.state.value.result.contains(expected)) return
            Thread.sleep(20L)
            waited += 20L
        }
        assertTrue(
            "не дождался ответа «" + expected + "», сейчас: " + controller.state.value.result,
            controller.state.value.result.contains(expected),
        )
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

        // Блок 21 (M7): кнопка удерживается — движок получает startHeld.
        assertEquals(1, rig.stt.helds)
        assertEquals(0, rig.stt.starts)
        assertEquals(1, rig.stt.stops)
        assertFalse(rig.controller.state.value.listening)
    }

    @Test
    fun widgetCaptureStartsHandsFree() {
        val harness = Harness()
        val rig = rig(harness)

        rig.controller.startListening(hold = false)

        assertEquals(1, rig.stt.starts)
        assertEquals(0, rig.stt.helds)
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

    /** Синтез с ручным окончанием озвучки: окно подтверждения ждёт его сигнала. */
    private class ManualTts : TextToSpeech {
        val spoken = mutableListOf<String>()
        var stops = 0
        private var pendingDone: (() -> Unit)? = null

        override val ready: Boolean = true

        override fun speak(text: String) {
            spoken += text
            pendingDone = null
        }

        override fun speak(text: String, onDone: () -> Unit) {
            spoken += text
            pendingDone = onDone
        }

        fun finishSpeech() {
            val callback = pendingDone
            pendingDone = null
            callback?.invoke()
        }

        override fun stop() {
            stops += 1
            pendingDone = null
        }

        override fun release() = Unit
    }

    /** Синтез не готов: озвучки не будет, вопрос показан текстом. */
    private class NotReadyTts : TextToSpeech {
        val spoken = mutableListOf<String>()
        var callbackCalls = 0
        var stops = 0

        override val ready: Boolean = false

        override fun speak(text: String) {
            spoken += text
        }

        override fun speak(text: String, onDone: () -> Unit) {
            callbackCalls += 1
            spoken += text
            onDone()
        }

        override fun stop() {
            stops += 1
        }

        override fun release() = Unit
    }

    private fun controllerWithSettle(
        harness: Harness,
        tts: TextToSpeech,
        settle: Long,
        stt: FakeStt = FakeStt(),
    ): AssistantController = AssistantController(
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
        promptShownSettleMillis = settle,
    )

    private fun controllerWith(
        harness: Harness,
        tts: TextToSpeech,
        stt: FakeStt = FakeStt(),
        fallback: FallbackRouter? = null,
        promptSpokenFallbackMillis: Long = 15_000L,
    ): AssistantController = AssistantController(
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
        fallback = fallback,
        promptSpokenFallbackMillis = promptSpokenFallbackMillis,
    )

    @Test
    fun countdownStartsOnlyAfterPromptIsSpoken() {
        val harness = Harness(gateConfig = GateConfig(countdownMillis = 80))
        val tts = ManualTts()
        val stt = FakeStt()
        val controller = controllerWith(harness, tts, stt)

        stt.emit(SttEvent.Final("Позвони маме", 1.0))
        assertNotNull(controller.state.value.confirmation)

        Thread.sleep(200)
        assertNotNull(controller.state.value.confirmation)
        assertTrue(harness.dialer.calls.isEmpty())

        tts.finishSpeech()
        awaitConfirmationClosed(controller)

        assertNull(controller.state.value.confirmation)
        assertEquals(listOf("+79990001122" to false), harness.dialer.calls)
    }

    @Test
    fun countdownDoesNotStartBeforePromptIsShownWhenSpeechIsUnavailable() {
        val harness = Harness(gateConfig = GateConfig(countdownMillis = 200))
        val tts = NotReadyTts()
        val stt = FakeStt()
        val controller = controllerWithSettle(harness, tts, settle = 5_000L, stt = stt)

        stt.emit(SttEvent.Final("Позвони маме", 1.0))

        val confirmation = controller.state.value.confirmation
        assertNotNull(confirmation)
        assertTrue(confirmation!!.prompt.isNotBlank())
        // Синтез не готов — озвучивать нечем, и окно открывать рано.
        assertEquals(0, tts.callbackCalls)

        Thread.sleep(400)

        assertNotNull("окно не должно открыться раньше показа вопроса", controller.state.value.confirmation)
        assertTrue(harness.dialer.calls.isEmpty())
        assertEquals(0, tts.callbackCalls)

        controller.stopVoice()
        assertTrue(harness.dialer.calls.isEmpty())
    }

    @Test
    fun countdownStartsAfterPromptIsShownWhenSpeechIsUnavailable() {
        val harness = Harness(gateConfig = GateConfig(countdownMillis = 100))
        val tts = NotReadyTts()
        val stt = FakeStt()
        val controller = controllerWithSettle(harness, tts, settle = 50L, stt = stt)

        stt.emit(SttEvent.Final("Позвони маме", 1.0))
        assertNotNull(controller.state.value.confirmation)

        awaitConfirmationClosed(controller)

        assertNull(controller.state.value.confirmation)
        assertEquals(listOf("+79990001122" to false), harness.dialer.calls)
        assertEquals(0, tts.callbackCalls)
    }

    /** Блок 21: движок синтеза не сообщил о конце озвучки — окно открывается по страховке. */
    @Test
    fun confirmationWindowOpensEvenWhenSpeechNeverReportsDone() {
        val harness = Harness(gateConfig = GateConfig(yesWindowMillis = 200))
        val tts = ManualTts()
        val stt = FakeStt()
        val controller = controllerWith(harness, tts, stt, promptSpokenFallbackMillis = 150L)

        stt.emit(SttEvent.Final("Запиши заметку: купить хлеб", 1.0))
        stt.emit(SttEvent.Final("Удали заметку", 1.0))
        assertNotNull(controller.state.value.confirmation)

        // Сигнала «озвучка закончена» не будет: окно открывает страховка,
        // а тишина на уровне 3 ничего не выполняет.
        awaitConfirmationClosed(controller)

        assertNull(controller.state.value.confirmation)
        assertTrue(controller.state.value.result.contains("Подтверждение не получено"))
        val notes = runBlocking { harness.store.notes() }
        assertEquals(1, notes.size)
    }

    /** Блок 21: запоздалый сигнал синтеза не переоткрывает уже открытое окно. */
    @Test
    fun lateSpeechSignalDoesNotReopenConfirmationWindow() {
        val harness = Harness(gateConfig = GateConfig(countdownMillis = 400))
        val tts = ManualTts()
        val stt = FakeStt()
        val controller = controllerWith(harness, tts, stt, promptSpokenFallbackMillis = 200L)

        stt.emit(SttEvent.Final("Позвони маме", 1.0))
        assertNotNull(controller.state.value.confirmation)

        Thread.sleep(200L)
        assertNotNull("страховка уже открыла окно", controller.state.value.confirmation)

        Thread.sleep(300L)
        tts.finishSpeech()

        Thread.sleep(300L)
        assertNull(
            "запоздалый сигнал синтеза не должен переносить дедлайн",
            controller.state.value.confirmation,
        )
    }

    @Test
    fun microphonePressCancelsCountdownConfirmation() {
        val harness = Harness(gateConfig = GateConfig(countdownMillis = 80))
        val rig = rig(harness)
        rig.stt.emit(SttEvent.Final("Позвони маме", 1.0))
        assertNotNull(rig.controller.state.value.confirmation)

        rig.controller.startListening()

        assertNull(rig.controller.state.value.confirmation)
        assertEquals("Отменил. Ничего не делаю.", rig.controller.state.value.result)
        assertNull(harness.agent.pendingConfirmation())
        Thread.sleep(160)
        assertTrue(harness.dialer.calls.isEmpty())
    }

    @Test
    fun recognitionProblemCancelsPendingConfirmation() {
        val harness = Harness(gateConfig = GateConfig(countdownMillis = 5_000))
        val rig = rig(harness)
        rig.stt.emit(SttEvent.Final("Позвони маме", 1.0))
        assertNotNull(harness.agent.pendingConfirmation())

        rig.stt.emit(SttEvent.NoMatch)

        assertNull(harness.agent.pendingConfirmation())
        assertNull(rig.controller.state.value.confirmation)
        assertEquals(ListeningSession.NO_SPEECH, rig.controller.state.value.result)
    }

    @Test
    fun unclearPhraseCancelsPendingConfirmation() {
        val harness = Harness(gateConfig = GateConfig(countdownMillis = 5_000))
        val rig = rig(harness)
        rig.stt.emit(SttEvent.Final("Позвони маме", 1.0))
        assertNotNull(harness.agent.pendingConfirmation())

        rig.stt.emit(SttEvent.Final("Бла-бла-бла непонятное", 0.4))

        assertNull(harness.agent.pendingConfirmation())
        assertTrue(harness.dialer.calls.isEmpty())
    }

    @Test
    fun stopVoiceCancelsCountdownWithoutAction() {
        val harness = Harness(gateConfig = GateConfig(countdownMillis = 80))
        val rig = rig(harness)
        rig.stt.emit(SttEvent.Final("Позвони маме", 1.0))
        assertNotNull(harness.agent.pendingConfirmation())

        rig.controller.stopVoice()

        assertNull(harness.agent.pendingConfirmation())
        Thread.sleep(160)
        assertTrue(harness.dialer.calls.isEmpty())
    }

    @Test
    fun answerWithoutPendingConfirmationIsReported() {
        val harness = Harness()
        val rig = rig(harness)

        rig.controller.answerYes()
        assertEquals("Не жду подтверждения.", rig.controller.state.value.result)

        rig.controller.answerNo()
        assertEquals("Нечего отменять.", rig.controller.state.value.result)
        assertTrue(rig.tts.spoken.contains("Не жду подтверждения."))
        assertTrue(rig.tts.spoken.contains("Нечего отменять."))
    }

    @Test
    fun doNotRecordThisSkipsPhraseAnsweredByModel() {
        val harness = Harness()
        val client = object : LlmClient {
            override fun chat(messages: List<ChatMessage>, model: String?): LlmResult =
                LlmResult.Ok(LlmAnswer("{\"answer\":\"Борщ варится около часа.\"}", "test"))
        }
        val fallback = FallbackRouter(LlmRouter(client), harness.registry)
        val tts = FakeTts()
        val stt = FakeStt()
        val controller = controllerWith(harness, tts, stt, fallback)

        stt.emit(SttEvent.Final("Не записывай это", 1.0))
        val before = runBlocking { harness.journal.size() }
        stt.emit(SttEvent.Final("Свари мне борщ", 1.0))
        awaitResult(controller, "Борщ варится")

        assertEquals(before, runBlocking { harness.journal.size() })
    }
}
