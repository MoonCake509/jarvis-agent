package net.jarvis.agent.voice.android

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import net.jarvis.agent.voice.SpeechToText
import net.jarvis.agent.voice.SttEvent

/** Обёртка системного SpeechRecognizer: события уходят в поток, фраза — с уверенностью. */
class AndroidSpeechRecognizer(context: Context) : SpeechToText {

    private val appContext = context.applicationContext
    private val _events = MutableSharedFlow<SttEvent>(extraBufferCapacity = 16)
    override val events: Flow<SttEvent> = _events.asSharedFlow()

    @Volatile
    private var isListening = false

    override val listening: Boolean get() = isListening

    private var recognizer: SpeechRecognizer? = null

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit

        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            _events.tryEmit(SttEvent.EndOfSpeech)
        }

        override fun onError(error: Int) {
            isListening = false
            if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                _events.tryEmit(SttEvent.NoMatch)
            } else {
                _events.tryEmit(SttEvent.Error(describe(error)))
            }
        }

        override fun onResults(results: Bundle?) {
            isListening = false
            val text = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                .orEmpty()
            _events.tryEmit(SttEvent.Final(text, confidenceOf(results)))
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                .orEmpty()
            if (text.isNotBlank()) _events.tryEmit(SttEvent.Partial(text))
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    override fun start(language: String) {
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            _events.tryEmit(SttEvent.Error("распознавание речи недоступно на этом телефоне"))
            return
        }
        val created = try {
            recognizer ?: SpeechRecognizer.createSpeechRecognizer(appContext).also { recognizer = it }
        } catch (e: Exception) {
            _events.tryEmit(SttEvent.Error(e.message ?: e.javaClass.simpleName))
            return
        }
        created.setRecognitionListener(listener)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
        }
        try {
            isListening = true
            created.startListening(intent)
        } catch (e: Exception) {
            isListening = false
            _events.tryEmit(SttEvent.Error(e.message ?: e.javaClass.simpleName))
        }
    }

    override fun stop() {
        isListening = false
        try {
            recognizer?.stopListening()
        } catch (e: Exception) {
            // распознаватель уже остановлен
        }
    }

    override fun cancel() {
        isListening = false
        try {
            recognizer?.cancel()
        } catch (e: Exception) {
            // см. stop
        }
    }

    fun release() {
        isListening = false
        try {
            recognizer?.destroy()
        } catch (e: Exception) {
            // распознаватель уже уничтожен
        }
        recognizer = null
    }

    private fun confidenceOf(results: Bundle?): Double {
        val scores = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES) ?: return UNKNOWN_CONFIDENCE
        val first = scores.firstOrNull() ?: return UNKNOWN_CONFIDENCE
        if (first <= 0f) return UNKNOWN_CONFIDENCE
        return first.toDouble().coerceIn(0.0, 1.0)
    }

    private fun describe(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "ошибка записи звука"
        SpeechRecognizer.ERROR_CLIENT -> "ошибка клиента распознавания"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "нет разрешения на микрофон"
        SpeechRecognizer.ERROR_NETWORK -> "нет сети"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "сеть не ответила"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "распознаватель занят"
        SpeechRecognizer.ERROR_SERVER -> "ошибка сервера распознавания"
        else -> "код ошибки " + error
    }

    private companion object {
        /** Часть устройств не отдаёт оценку уверенности: тогда полагаемся на разбор фразы. */
        const val UNKNOWN_CONFIDENCE = 1.0
    }
}
