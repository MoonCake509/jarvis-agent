package net.jarvis.agent.voice.tinyasr

import kotlin.math.sqrt

/**
 * Правила конца фразы для офлайн-распознавания (блок 20, пункт 2): сколько
 * ждать тишины после речи, сколько ждать первого слова и какой длины фраза
 * максимум. Значения по умолчанию — для виджета, плитки и кнопки питания,
 * где кнопки «отпустил» нет: запись должна закончиться сама.
 */
data class TinyAsrEndpointing(
    val silenceTimeoutMillis: Long = DEFAULT_SILENCE_TIMEOUT_MILLIS,
    val noSpeechTimeoutMillis: Long = DEFAULT_NO_SPEECH_TIMEOUT_MILLIS,
    val maxPhraseMillis: Long = DEFAULT_MAX_PHRASE_MILLIS,
    val minSpeechMillis: Long = DEFAULT_MIN_SPEECH_MILLIS,
) {
    companion object {
        /** Тишина после речи, по которой фраза считается законченной. */
        const val DEFAULT_SILENCE_TIMEOUT_MILLIS = 1_800L

        /** Сколько ждать первого слова: не дождались — «не расслышал». */
        const val DEFAULT_NO_SPEECH_TIMEOUT_MILLIS = 5_000L

        /** Максимальная длина одной фразы. */
        const val DEFAULT_MAX_PHRASE_MILLIS = 10_000L

        /** Сколько должно накопиться речи, чтобы фраза считалась начатой. */
        const val DEFAULT_MIN_SPEECH_MILLIS = 200L
    }
}

/**
 * Речь в порции звука: среднеквадратичный уровень и порог. Своя простая
 * проверка нужна как страховка: движок отдаёт «end-of-turn» только на паузе
 * и не на каждой модели, а запись обязана заканчиваться по тишине всегда.
 */
object TinyAsrVoiceActivity {

    /** Порог RMS: тише — считаем тишиной. */
    const val SPEECH_RMS_THRESHOLD = 0.01f

    fun rms(pcm: FloatArray): Float {
        if (pcm.isEmpty()) return 0f
        var sum = 0.0
        for (sample in pcm) sum += sample.toDouble() * sample.toDouble()
        return sqrt(sum / pcm.size).toFloat()
    }

    fun isSpeech(pcm: FloatArray): Boolean = rms(pcm) >= SPEECH_RMS_THRESHOLD
}

/**
 * Состояние конца фразы: сколько звука прошло, сколько было речи и тишины.
 * Чистая логика без потоков и Android — проверяется JVM-тестами.
 */
class TinyAsrEndpointTracker(private val rules: TinyAsrEndpointing = TinyAsrEndpointing()) {

    var totalMillis: Long = 0L
        private set

    var speechMillis: Long = 0L
        private set

    var silenceMillis: Long = 0L
        private set

    /** Фраза началась: речи накопилось достаточно, чтобы считать её речью. */
    val speechStarted: Boolean get() = speechMillis >= rules.minSpeechMillis

    /** Принять порцию звука; true — запись пора заканчивать. */
    fun accept(pcm: FloatArray, millis: Long): Boolean {
        totalMillis += millis
        if (TinyAsrVoiceActivity.isSpeech(pcm)) {
            speechMillis += millis
            silenceMillis = 0L
        } else {
            silenceMillis += millis
        }
        return stopNow()
    }

    /** Пора ли заканчивать запись по накопленному звуку. */
    fun stopNow(): Boolean = when {
        totalMillis >= rules.maxPhraseMillis -> true
        speechStarted && silenceMillis >= rules.silenceTimeoutMillis -> true
        !speechStarted && totalMillis >= rules.noSpeechTimeoutMillis -> true
        else -> false
    }
}
