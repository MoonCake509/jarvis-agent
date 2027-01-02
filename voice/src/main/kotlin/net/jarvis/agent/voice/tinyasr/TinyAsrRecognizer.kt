package net.jarvis.agent.voice.tinyasr

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import net.jarvis.agent.voice.SpeechToText
import net.jarvis.agent.voice.SttEvent

/** Источник звука для tinyasr: моно, 16 кГц, float в [-1, 1]. */
interface TinyAsrAudio {

    /** null — запись идёт; иначе причина отказа. */
    fun start(): String?

    /** Сколько отсчётов прочитано; 0 — запись закончилась. */
    fun read(buffer: FloatArray): Int

    fun stop()
}

/** Микрофон через AudioRecord: 16 кГц, моно, float. */
class MicrophoneAudio(context: Context) : TinyAsrAudio {

    private val appContext = context.applicationContext
    private var record: AudioRecord? = null

    override fun start(): String? {
        val granted = ContextCompat.checkSelfPermission(
            appContext,
            android.Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return "нет разрешения на микрофон"
        val minimum = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_FLOAT,
        )
        if (minimum <= 0) return "телефон не отдаёт звук в формате 16 кГц"
        val created = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_FLOAT,
                maxOf(minimum, SAMPLE_RATE * 4),
            )
        } catch (e: Exception) {
            return e.message ?: e.javaClass.simpleName
        }
        if (created.state != AudioRecord.STATE_INITIALIZED) {
            created.release()
            return "микрофон не инициализировался"
        }
        return try {
            created.startRecording()
            record = created
            null
        } catch (e: Exception) {
            created.release()
            e.message ?: e.javaClass.simpleName
        }
    }

    override fun read(buffer: FloatArray): Int {
        val active = record ?: return 0
        val read = active.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
        return if (read < 0) 0 else read
    }

    override fun stop() {
        val active = record ?: return
        record = null
        runCatching { active.stop() }
        runCatching { active.release() }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
    }
}

/**
 * Офлайн-распознавание tinyasr поверх существующего интерфейса [SpeechToText]:
 * звук читается порциями, события сессии копятся в [TinyAsrTranscript],
 * фраза выдаётся в конце записи.
 *
 * Блок 20, пункт 2: конец фразы определяется и без кнопки — по тишине после
 * речи, по сигналу движка «end-of-turn» и по максимальной длине фразы
 * ([TinyAsrEndpointing]). Раньше запись с виджета, плитки и кнопки питания
 * не останавливалась, и команда пропадала по таймауту захвата.
 */
class TinyAsrRecognizer(
    private val engine: TinyAsrEnginePort,
    private val audio: TinyAsrAudio,
    private val endpointing: TinyAsrEndpointing = TinyAsrEndpointing(),
) : SpeechToText {

    private val _events = MutableSharedFlow<SttEvent>(extraBufferCapacity = 32)
    override val events: Flow<SttEvent> = _events.asSharedFlow()

    @Volatile
    private var running = false

    @Volatile
    private var cancelled = false

    private var worker: Thread? = null

    override val listening: Boolean get() = running

    override fun start(language: String) = startCapture(language, held = false)

    /**
     * Кнопка удерживается (блок 21, M7): конец записи — только по отпусканию
     * ([stop]) или по предельной длине [TinyAsrEndpointing.hold].
     */
    override fun startHeld(language: String) = startCapture(language, held = true)

    private fun startCapture(language: String, held: Boolean) {
        if (running) return
        cancelled = false
        val code = TinyAsrModels.baseLanguage(language).ifBlank { DEFAULT_LANGUAGE }
        val session = engine.session(code)
        if (session == null) {
            _events.tryEmit(SttEvent.Error(engine.error()))
            return
        }
        val refusal = audio.start()
        if (refusal != null) {
            session.close()
            _events.tryEmit(SttEvent.Error(refusal))
            return
        }
        val transcript = TinyAsrTranscript()
        val rules = if (held) TinyAsrEndpointing.hold() else endpointing
        running = true
        worker = Thread {
            try {
                val chunk = maxOf(1, engine.chunkMillis * MicrophoneAudio.SAMPLE_RATE / 1000)
                val buffer = FloatArray(chunk)
                val tracker = TinyAsrEndpointTracker(rules)
                while (running) {
                    val read = audio.read(buffer)
                    if (read <= 0) break
                    val pcm = if (read == buffer.size) buffer else buffer.copyOf(read)
                    val events = session.push(pcm)
                    emitAll(transcript.accept(events))
                    val timeout = tracker.accept(pcm, read * 1000L / MicrophoneAudio.SAMPLE_RATE)
                    // В кнопочном режиме сигнал движка запись не обрывает: конец — по отпусканию.
                    val ended = !held && events.any { event ->
                        event is TinyAsrEvent.EndOfTurn && event.probability > END_OF_TURN_PROBABILITY
                    }
                    // Сигнал движка до первого слова не считаем концом фразы:
                    // иначе тишина в микрофоне сразу обрывала бы запись.
                    if (timeout || (ended && (tracker.speechStarted || transcript.text.isNotBlank()))) break
                }
                running = false
                if (!cancelled) {
                    emitAll(transcript.accept(session.finish()))
                    emitAll(listOf(transcript.finish(), SttEvent.EndOfSpeech))
                }
            } catch (e: Throwable) {
                _events.tryEmit(SttEvent.Error(e.message ?: e.javaClass.simpleName))
            } finally {
                runCatching { session.close() }
                audio.stop()
                running = false
            }
        }.apply {
            isDaemon = true
            name = "tinyasr"
            start()
        }
    }

    /** Отпустили кнопку: запись заканчивается, фраза досказывается. */
    override fun stop() {
        running = false
    }

    override fun cancel() {
        cancelled = true
        running = false
    }

    private fun emitAll(events: List<SttEvent>) {
        events.forEach { _events.tryEmit(it) }
    }

    private companion object {
        const val DEFAULT_LANGUAGE = "ru"

        /** Вероятность «end-of-turn», выше которой фраза считается законченной. */
        const val END_OF_TURN_PROBABILITY = 0.5
    }
}
