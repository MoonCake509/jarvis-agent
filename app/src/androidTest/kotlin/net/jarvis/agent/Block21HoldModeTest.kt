package net.jarvis.agent

import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.jarvis.agent.settings.AppSettings
import net.jarvis.agent.settings.SharedPreferencesSettingsStore
import net.jarvis.agent.voice.SttEvent
import net.jarvis.agent.voice.SwitchingSpeechToText
import net.jarvis.agent.voice.tinyasr.TinyAsrAudio
import net.jarvis.agent.voice.tinyasr.TinyAsrEnginePort
import net.jarvis.agent.voice.tinyasr.TinyAsrEvent
import net.jarvis.agent.voice.tinyasr.TinyAsrRecognizer
import net.jarvis.agent.voice.tinyasr.TinyAsrSessionPort
import net.jarvis.agent.voice.tinyasr.TinyAsrWord
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private const val CHUNK_MILLIS = 100
private const val CHUNK_SAMPLES = CHUNK_MILLIS * 16

/** Звук по сценарию: сначала речь, потом тишина без конца, порции идут с шагом. */
private class PacedAudio(
    private val speechChunks: Int,
    private val chunkSamples: Int,
    private val paceMillis: Long = 5L,
) : TinyAsrAudio {

    val reads = AtomicInteger(0)

    @Volatile
    private var stopped = false

    override fun start(): String? = null

    override fun read(buffer: FloatArray): Int {
        if (stopped) return 0
        Thread.sleep(paceMillis)
        val index = reads.getAndIncrement()
        val chunk = if (index < speechChunks) FloatArray(chunkSamples) { 0.5f } else FloatArray(chunkSamples)
        val size = minOf(buffer.size, chunk.size)
        System.arraycopy(chunk, 0, buffer, 0, size)
        return size
    }

    override fun stop() {
        stopped = true
    }
}

private class ScriptedSession(private val onPush: (Int) -> List<TinyAsrEvent>) : TinyAsrSessionPort {

    val pushes = AtomicInteger(0)

    @Volatile
    var finished = false

    override fun push(pcm: FloatArray): List<TinyAsrEvent> = onPush(pushes.getAndIncrement())

    override fun finish(): List<TinyAsrEvent> {
        finished = true
        return emptyList()
    }

    override fun close() = Unit
}

private class ScriptedEngine(private val session: TinyAsrSessionPort) : TinyAsrEnginePort {

    override val chunkMillis: Int = CHUNK_MILLIS

    override fun session(language: String): TinyAsrSessionPort = session

    override fun error(): String = "сессия не создалась"
}

/**
 * Блок 21 (M7) на устройстве: в кнопочном режиме запись не обрывается ни
 * тишиной, ни сигналом движка «end-of-turn» — конец только по отпусканию.
 *
 * Живой голос на эмуляторе недоступен, поэтому проверяются два пути:
 * 1. Распознаватель через настоящий переключатель движков на двойниках звука и
 *    движка: тишина и «end-of-turn» запись не заканчивают, отпускание — да.
 * 2. Настоящий микрофон и настоящая модель TinyASR через контроллер: тишина
 *    эмулятора дольше порогов свободного режима (1,8 с тишины, 5 с без речи)
 *    запись не обрывает. Без модели на диске проверка пропускается с причиной.
 */
@RunWith(AndroidJUnit4::class)
class Block21HoldModeTest {

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val container get() = (context.applicationContext as JarvisApp).container

    private fun shell(command: String): String {
        val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
    }

    private fun await(timeoutMillis: Long = 10_000L, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(20L)
        }
        return condition()
    }

    @Test
    fun heldButtonKeepsRecordingThroughSilenceAndEndOfTurn() {
        val session = ScriptedSession { index ->
            when (index) {
                0 -> listOf(TinyAsrEvent.Commit(listOf(TinyAsrWord("Включи фонарик"))))
                1 -> listOf(TinyAsrEvent.EndOfTurn(at = 1.2, probability = 0.93))
                else -> emptyList()
            }
        }
        val audio = PacedAudio(speechChunks = 3, chunkSamples = CHUNK_SAMPLES)
        val recognizer = TinyAsrRecognizer(ScriptedEngine(session), audio)
        // Переключатель на Unconfined: подписка на события движка успевает
        // встать до старта записи, иначе первые события потерялись бы.
        val switcher = SwitchingSpeechToText(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)) { recognizer }
        val events = Collections.synchronizedList(mutableListOf<SttEvent>())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val subscribed = CountDownLatch(1)
        scope.launch {
            (switcher.events as SharedFlow<SttEvent>)
                .onSubscription { subscribed.countDown() }
                .collect { event -> events += event }
        }
        assertTrue("подписка на события не установилась", subscribed.await(5, TimeUnit.SECONDS))

        switcher.startHeld()

        assertTrue("запись идёт, пока кнопку не отпустили", await(5_000L) { audio.reads.get() >= 20 })
        assertFalse("тишина не закончила запись", session.finished)
        assertFalse("сигнал движка не закончил запись", events.any { event -> event is SttEvent.EndOfSpeech })
        assertTrue("распознаватель ещё слушает", switcher.listening)
        assertTrue("фраза уже распознана", events.any { event -> event is SttEvent.Partial })

        switcher.stop()

        assertTrue("отпускание завершает запись", await(5_000L) { session.finished })
        assertTrue(
            "фраза досказана",
            await(5_000L) { events.any { event -> event is SttEvent.Final && event.text == "Включи фонарик" } },
        )
        assertFalse("после отпускания запись не идёт", switcher.listening)
        Log.i(TAG, "heldScripted=ok pushes=" + session.pushes.get())
        scope.cancel()
    }

    @Test
    fun heldButtonWithRealMicrophoneIsNotCutOff() {
        shell("pm grant " + context.packageName + " android.permission.RECORD_AUDIO")
        val settings = SharedPreferencesSettingsStore(context)
        val before = settings.load()
        settings.save(before.copy(sttEngine = AppSettings.STT_TINYASR))
        val controller = container.controller
        try {
            val launcher = container.tinyAsr
            if (!launcher.ready()) {
                val failure = runBlocking { launcher.download() }
                Log.i(TAG, "tinyAsrDownload=" + (failure ?: "ok"))
            }
            Log.i(TAG, "tinyAsrStatus=" + launcher.status())
            assumeTrue("модель TinyASR недоступна: " + launcher.status(), launcher.ready())

            controller.startListening(hold = true)
            assertTrue("запись должна начаться", await(10_000L) { controller.isListening() })

            // Тишина эмулятора дольше порогов свободного режима: 1,8 с тишины
            // после речи и 5 с без речи. В кнопочном режиме их нет.
            Thread.sleep(8_000L)
            assertTrue("кнопочный режим не должен обрываться сам", controller.isListening())
            assertTrue("экран показывает слушание", controller.state.value.listening)

            controller.stopListening()
            assertTrue("отпускание должно закончить запись", await(10_000L) { !controller.isListening() })
            Log.i(TAG, "heldWithMicrophone=ok")
        } finally {
            controller.stopVoice()
            settings.save(settings.load().copy(sttEngine = before.sttEngine))
        }
    }

    private companion object {
        const val TAG = "Jarvis.block21"
    }
}
