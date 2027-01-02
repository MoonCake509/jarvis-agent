package net.jarvis.agent.voice.tinyasr

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import net.jarvis.agent.voice.SttEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private const val CHUNK_MILLIS = 100
private const val CHUNK_SAMPLES = CHUNK_MILLIS * 16

private fun speech(): FloatArray = FloatArray(CHUNK_SAMPLES) { 0.5f }

private fun silence(): FloatArray = FloatArray(CHUNK_SAMPLES)

private class ScriptedAudio(private val chunks: List<FloatArray>) : TinyAsrAudio {

    val reads = AtomicInteger(0)

    @Volatile
    var stopped = false

    override fun start(): String? = null

    override fun read(buffer: FloatArray): Int {
        val chunk = chunks.getOrNull(reads.getAndIncrement()) ?: return 0
        val size = minOf(buffer.size, chunk.size)
        System.arraycopy(chunk, 0, buffer, 0, size)
        return size
    }

    override fun stop() {
        stopped = true
    }
}

/**
 * Звук без конца: сначала речь, потом тишина; порции идут с шагом, пока
 * запись не остановят. Нужен кнопочному режиму: запись обязана закончиться
 * по отпусканию, а не потому, что у сценария кончились порции.
 */
private class EndlessAudio(
    private val speechChunks: Int,
    private val paceMillis: Long = 2L,
) : TinyAsrAudio {

    val reads = AtomicInteger(0)

    @Volatile
    private var stopped = false

    override fun start(): String? = null

    override fun read(buffer: FloatArray): Int {
        if (stopped) return 0
        Thread.sleep(paceMillis)
        val index = reads.getAndIncrement()
        val source = if (index < speechChunks) speech() else silence()
        val size = minOf(buffer.size, source.size)
        System.arraycopy(source, 0, buffer, 0, size)
        return size
    }

    override fun stop() {
        stopped = true
    }
}

private class RefusingAudio(private val reason: String) : TinyAsrAudio {
    override fun start(): String = reason
    override fun read(buffer: FloatArray): Int = 0
    override fun stop() = Unit
}

private class ScriptedSession(
    private val onPush: (Int) -> List<TinyAsrEvent> = { emptyList() },
) : TinyAsrSessionPort {

    val pushes = AtomicInteger(0)

    @Volatile
    var finished = false

    @Volatile
    var closed = false

    override fun push(pcm: FloatArray): List<TinyAsrEvent> = onPush(pushes.getAndIncrement())

    override fun finish(): List<TinyAsrEvent> {
        finished = true
        return emptyList()
    }

    override fun close() {
        closed = true
    }
}

private class ScriptedEngine(private val session: TinyAsrSessionPort?) : TinyAsrEnginePort {
    override val chunkMillis: Int = CHUNK_MILLIS
    override fun session(language: String): TinyAsrSessionPort? = session
    override fun error(): String = "сессия не создалась"
}

/** Распознаватель с подпиской на события: подписка установлена до старта записи. */
private class Rig(
    engine: TinyAsrEnginePort,
    audio: TinyAsrAudio,
    endpointing: TinyAsrEndpointing,
) {

    val recognizer = TinyAsrRecognizer(engine, audio, endpointing)
    val events: MutableList<SttEvent> = Collections.synchronizedList(mutableListOf<SttEvent>())
    private val scope = CoroutineScope(Dispatchers.Default)
    private val subscribed = CountDownLatch(1)

    init {
        val shared = recognizer.events as SharedFlow<SttEvent>
        scope.launch {
            shared.onSubscription { subscribed.countDown() }.collect { event -> events += event }
        }
        assertTrue("подписка на события не установилась", subscribed.await(5, TimeUnit.SECONDS))
    }

    fun close() {
        scope.cancel()
    }
}

private fun await(timeoutMillis: Long = 5_000L, condition: () -> Boolean): Boolean {
    var waited = 0L
    while (waited < timeoutMillis) {
        if (condition()) return true
        Thread.sleep(10L)
        waited += 10L
    }
    return condition()
}

private fun committed(text: String): List<TinyAsrEvent> =
    listOf(TinyAsrEvent.Commit(listOf(TinyAsrWord(text))))

/**
 * Блок 20, пункт 2: офлайн-распознавание заканчивает запись само — по тишине
 * после речи, по сигналу движка «end-of-turn», по максимальной длине фразы и
 * по отсутствию речи. Кнопка «отпустил» для виджета, плитки и кнопки питания
 * не нужна, и ни один вход не теряет команду молча.
 */
class TinyAsrRecognizerTest {

    private fun endpointing(
        silence: Long = 10_000L,
        noSpeech: Long = 10_000L,
        maxPhrase: Long = 10_000L,
        minSpeech: Long = 200L,
    ) = TinyAsrEndpointing(
        silenceTimeoutMillis = silence,
        noSpeechTimeoutMillis = noSpeech,
        maxPhraseMillis = maxPhrase,
        minSpeechMillis = minSpeech,
    )

    @Test
    fun silenceAfterSpeechEndsRecording() {
        val session = ScriptedSession { index -> if (index == 0) committed("Включи фонарик") else emptyList() }
        val audio = ScriptedAudio(List(3) { speech() } + List(30) { silence() })
        val rig = Rig(ScriptedEngine(session), audio, endpointing(silence = 300))

        rig.recognizer.start()

        assertTrue("запись не закончилась по тишине", await { session.finished })
        assertEquals(6, session.pushes.get())
        assertTrue(await { rig.events.any { event -> event is SttEvent.EndOfSpeech } })
        assertTrue(rig.events.any { event -> event is SttEvent.Final && event.text == "Включи фонарик" })
        assertTrue(audio.stopped)
        assertFalse(rig.recognizer.listening)
        rig.close()
    }

    @Test
    fun phraseLongerThanLimitIsCut() {
        val session = ScriptedSession()
        val audio = ScriptedAudio(List(50) { speech() })
        val rig = Rig(ScriptedEngine(session), audio, endpointing(maxPhrase = 500))

        rig.recognizer.start()

        assertTrue(await { session.finished })
        assertEquals(5, session.pushes.get())
        assertTrue(await { rig.events.any { event -> event is SttEvent.EndOfSpeech } })
        rig.close()
    }

    @Test
    fun silenceWithoutSpeechGivesNoMatch() {
        val session = ScriptedSession()
        val audio = ScriptedAudio(List(50) { silence() })
        val rig = Rig(ScriptedEngine(session), audio, endpointing(noSpeech = 300))

        rig.recognizer.start()

        assertTrue(await { session.finished })
        assertEquals(3, session.pushes.get())
        assertTrue(await { rig.events.any { event -> event is SttEvent.NoMatch } })
        assertFalse(rig.events.any { event -> event is SttEvent.Final })
        rig.close()
    }

    @Test
    fun engineEndOfTurnEndsRecording() {
        val session = ScriptedSession { index ->
            when (index) {
                0 -> committed("Таймер на пять минут")
                1 -> listOf(TinyAsrEvent.EndOfTurn(at = 1.2, probability = 0.93))
                else -> emptyList()
            }
        }
        val audio = ScriptedAudio(List(30) { speech() })
        val rig = Rig(ScriptedEngine(session), audio, endpointing())

        rig.recognizer.start()

        assertTrue(await { session.finished })
        assertEquals(2, session.pushes.get())
        // Событие приходит из потока асинхронно: ждём его, как в соседних тестах.
        assertTrue(
            "фраза не дошла до события",
            await { rig.events.any { event -> event is SttEvent.Final && event.text == "Таймер на пять минут" } },
        )
        rig.close()
    }

    @Test
    fun endOfTurnBeforeSpeechIsIgnored() {
        val session = ScriptedSession { index ->
            if (index == 0) listOf(TinyAsrEvent.EndOfTurn(at = 0.2, probability = 0.99)) else emptyList()
        }
        val audio = ScriptedAudio(List(50) { silence() })
        val rig = Rig(ScriptedEngine(session), audio, endpointing(noSpeech = 400))

        rig.recognizer.start()

        assertTrue(await { session.finished })
        assertEquals(4, session.pushes.get())
        assertTrue("нет события об отсутствии фразы", await { rig.events.any { event -> event is SttEvent.NoMatch } })
        rig.close()
    }

    @Test
    fun releasedButtonFinishesPhrase() {
        lateinit var rig: Rig
        val session = ScriptedSession { index ->
            if (index == 0) {
                rig.recognizer.stop()
                committed("Позвони маме")
            } else {
                emptyList()
            }
        }
        val audio = ScriptedAudio(List(30) { speech() })
        rig = Rig(ScriptedEngine(session), audio, endpointing())

        rig.recognizer.start()

        assertTrue(await { session.finished })
        assertEquals(1, session.pushes.get())
        assertTrue(
            "фраза не дошла до события",
            await { rig.events.any { event -> event is SttEvent.Final && event.text == "Позвони маме" } },
        )
        rig.close()
    }

    @Test
    fun cancelDropsPhrase() {
        lateinit var rig: Rig
        val session = ScriptedSession { index ->
            if (index == 0) {
                rig.recognizer.cancel()
                committed("Удали все заметки")
            } else {
                emptyList()
            }
        }
        val audio = ScriptedAudio(List(30) { speech() })
        rig = Rig(ScriptedEngine(session), audio, endpointing())

        rig.recognizer.start()

        assertTrue(await { session.closed })
        assertTrue(audio.stopped)
        assertFalse(rig.events.any { event -> event is SttEvent.Final })
        assertFalse(rig.events.any { event -> event is SttEvent.NoMatch })
        assertFalse(rig.events.any { event -> event is SttEvent.EndOfSpeech })
        rig.close()
    }

    /** Блок 21 (M7): кнопка удерживается — тишина и «end-of-turn» запись не обрывают. */
    @Test
    fun heldButtonIgnoresSilenceAndEndOfTurn() {
        val session = ScriptedSession { index ->
            when (index) {
                0 -> committed("Включи фонарик")
                1 -> listOf(TinyAsrEvent.EndOfTurn(at = 1.2, probability = 0.93))
                else -> emptyList()
            }
        }
        val audio = EndlessAudio(speechChunks = 3)
        val rig = Rig(ScriptedEngine(session), audio, endpointing(silence = 300))

        rig.recognizer.startHeld()

        assertTrue("запись идёт, пока кнопку не отпустили", await(5_000L) { audio.reads.get() >= 10 })
        assertFalse("тишина не закончила запись", session.finished)
        assertFalse(rig.events.any { event -> event is SttEvent.EndOfSpeech })

        rig.recognizer.stop()

        assertTrue(await { session.finished })
        assertTrue(
            "фраза не дошла до события",
            await { rig.events.any { event -> event is SttEvent.Final && event.text == "Включи фонарик" } },
        )
        rig.close()
    }

    /** Блок 21 (M7): в кнопочном режиме запись ограничена только предельной длиной. */
    @Test
    fun heldButtonStopsAtTimeout() {
        val session = ScriptedSession()
        val audio = ScriptedAudio(List(400) { speech() })
        val rig = Rig(ScriptedEngine(session), audio, TinyAsrEndpointing.hold())

        rig.recognizer.startHeld()

        assertTrue(await { session.finished })
        assertEquals(TinyAsrEndpointing.HOLD_MAX_PHRASE_MILLIS / CHUNK_MILLIS, session.pushes.get().toLong())
        rig.close()
    }

    @Test
    fun missingSessionIsReported() {
        val rig = Rig(ScriptedEngine(null), ScriptedAudio(emptyList()), endpointing())

        rig.recognizer.start()

        assertTrue(await { rig.events.any { event -> event is SttEvent.Error } })
        assertFalse(rig.recognizer.listening)
        rig.close()
    }

    @Test
    fun microphoneRefusalIsReported() {
        val session = ScriptedSession()
        val rig = Rig(ScriptedEngine(session), RefusingAudio("нет разрешения на микрофон"), endpointing())

        rig.recognizer.start()

        assertTrue(await { rig.events.any { event -> event is SttEvent.Error } })
        assertTrue(session.closed)
        assertFalse(rig.recognizer.listening)
        rig.close()
    }

    @Test
    fun trackerWaitsForSpeechBeforeCountingSilence() {
        val tracker = TinyAsrEndpointTracker(endpointing(silence = 300, noSpeech = 2_000))

        assertFalse(tracker.accept(silence(), 100))
        assertFalse(tracker.accept(silence(), 100))
        assertFalse("тишина до речи не заканчивает фразу", tracker.accept(silence(), 100))
        assertFalse(tracker.speechStarted)

        assertFalse(tracker.accept(speech(), 100))
        assertFalse(tracker.accept(speech(), 100))
        assertTrue(tracker.speechStarted)

        assertFalse(tracker.accept(silence(), 100))
        assertFalse(tracker.accept(silence(), 100))
        assertTrue("тишина после речи заканчивает фразу", tracker.accept(silence(), 100))
    }

    @Test
    fun trackerStopsAtMaxPhraseAndWithoutSpeech() {
        val long = TinyAsrEndpointTracker(endpointing(maxPhrase = 300))
        assertFalse(long.accept(speech(), 100))
        assertFalse(long.accept(speech(), 100))
        assertTrue(long.accept(speech(), 100))

        val quiet = TinyAsrEndpointTracker(endpointing(noSpeech = 200))
        assertFalse(quiet.accept(silence(), 100))
        assertTrue(quiet.accept(silence(), 100))
    }

    @Test
    fun voiceActivitySeparatesSpeechFromSilence() {
        assertTrue(TinyAsrVoiceActivity.isSpeech(speech()))
        assertFalse(TinyAsrVoiceActivity.isSpeech(silence()))
        assertFalse(TinyAsrVoiceActivity.isSpeech(FloatArray(0)))
        assertEquals(0f, TinyAsrVoiceActivity.rms(FloatArray(0)), 0.0001f)
        assertEquals(0.5f, TinyAsrVoiceActivity.rms(speech()), 0.0001f)
    }
}
