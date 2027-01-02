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

    /** Запись без кнопки «отпустил»: фраза заканчивается сама — по тишине и сигналу движка. */
    fun start(language: String = "ru-RU")

    /**
     * Кнопка удерживается (блок 21, M7): конец фразы — только по отпусканию
     * ([stop]) и по предельной длине записи. Тишина и сигнал движка «end-of-turn»
     * запись не обрывают. Реализации без отдельного режима ведут себя как при [start].
     */
    fun startHeld(language: String = "ru-RU") {
        start(language)
    }

    fun stop()
    fun cancel()
}

/** Синтез речи: системный android.speech.tts. */
interface TextToSpeech {
    val ready: Boolean
    fun speak(text: String)

    /**
     * Озвучить текст и сообщить, когда синтез закончил фразу: окно
     * подтверждения отсчитывается с конца озвучки, а не с её начала.
     * Реализация по умолчанию сообщает сразу (двойники и движки без callback).
     */
    fun speak(text: String, onDone: () -> Unit) {
        speak(text)
        onDone()
    }

    fun stop()
    fun release()
}

/**
 * Настройка синтеза: список голосов и громкость. Экран настроек и команды
 * «громче/тише» работают через этот порт; движок может не отдать голоса,
 * и тогда остаётся системный.
 */
interface VoiceSettings {
    /** Имена доступных голосов; пустой список — движок не готов или голосов нет. */
    fun voices(): List<String>

    /** Выбрать голос; null — вернуть системный голос по умолчанию. */
    fun selectVoice(name: String?): Boolean

    /** Выбранный голос; null — системный по умолчанию. */
    fun selectedVoice(): String?

    /** Громкость синтеза в процентах. */
    fun volume(): Int

    /** Задать громкость синтеза в процентах; возвращает новый уровень. */
    fun setVolume(percent: Int): Int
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
