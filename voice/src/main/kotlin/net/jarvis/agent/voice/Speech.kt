package net.jarvis.agent.voice

import kotlinx.coroutines.flow.Flow

/** События распознавания речи. */
sealed class SttEvent {
    data class Partial(val text: String) : SttEvent()
    data class Final(val text: String, val confidence: Double) : SttEvent()
    object EndOfSpeech : SttEvent()
    object NoMatch : SttEvent()
    data class Error(val reason: String) : SttEvent()
}

/**
 * Распознавание речи. Реализация на телефоне — обёртка SpeechRecognizer,
 * в тестах — запись событий. TinyASR (локальная модель) в блоке 1 не подключён:
 * на сервере сборки нет cmake и Rust, модели занимают около 74 МБ (ADR).
 */
interface SpeechToText {
    val events: Flow<SttEvent>
    val listening: Boolean
    fun start(language: String = "ru-RU")
    fun stop()
    fun cancel()
}

/** Синтез речи: системный android.speech.tts. */
interface TextToSpeech {
    val ready: Boolean
    fun speak(text: String)
    fun stop()
    fun release()
}

/**
 * Мост между распознаванием и агентом: что считать фразой, а что — проблемой.
 * Пустые и нераспознанные результаты фразой не считаются.
 */
class ListeningSession(
    private val onPhrase: (String, Double) -> Unit,
    private val onProblem: (String) -> Unit,
) {

    var partial: String = ""
        private set

    fun accept(event: SttEvent) {
        when (event) {
            is SttEvent.Partial -> partial = event.text.trim()
            is SttEvent.Final -> {
                val text = event.text.trim()
                partial = ""
                if (text.isEmpty()) {
                    onProblem(NO_SPEECH)
                } else {
                    onPhrase(text, event.confidence)
                }
            }
            is SttEvent.EndOfSpeech -> Unit
            is SttEvent.NoMatch -> {
                partial = ""
                onProblem(NO_SPEECH)
            }
            is SttEvent.Error -> {
                partial = ""
                onProblem("Не получилось распознать: " + event.reason + ".")
            }
        }
    }

    fun reset() {
        partial = ""
    }

    companion object {
        const val NO_SPEECH = "Не расслышал. Повтори, пожалуйста."
    }
}
