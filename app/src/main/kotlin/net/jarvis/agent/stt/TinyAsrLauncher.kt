package net.jarvis.agent.stt

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import net.jarvis.agent.voice.SpeechToText
import net.jarvis.agent.voice.UnavailableSpeechToText
import net.jarvis.agent.voice.tinyasr.MicrophoneAudio
import net.jarvis.agent.voice.tinyasr.TinyAsrEndpointing
import net.jarvis.agent.voice.tinyasr.TinyAsrEngine
import net.jarvis.agent.voice.tinyasr.TinyAsrModelStore
import net.jarvis.agent.voice.tinyasr.TinyAsrRecognizer

/**
 * Офлайн-распознавание в приложении: нативная библиотека, модель на диске и
 * честный отказ, если чего-то нет. Модель скачивается из настроек.
 */
class TinyAsrLauncher(context: Context) {

    private val appContext = context.applicationContext
    private val store = TinyAsrModelStore(appContext)

    private val _progress = MutableStateFlow("")
    val progress: StateFlow<String> = _progress.asStateFlow()

    @Volatile
    private var engine: TinyAsrEngine? = null

    /** Язык распознавания: русский (модель en-ru-uk покрывает en, ru и uk). */
    private val language: String = "ru"

    private fun libraryVersion(): Int = TinyAsrEngine.libraryVersion()

    /**
     * Готов ли офлайн-движок: библиотека подключена и модель лежит на диске.
     * Нужен виджету, плитке и кнопке питания: без системного распознавания
     * захват всё равно можно начинать, если офлайн-модель на месте.
     */
    fun ready(): Boolean {
        if (!TinyAsrEngine.available()) return false
        return store.readyFiles(language, libraryVersion()) != null
    }

    /** Что показать в настройках. */
    fun status(): String {
        if (!TinyAsrEngine.available()) {
            return "Нативная библиотека tinyasr не подключена: работает системное распознавание."
        }
        val version = libraryVersion()
        val head = "TinyASR подключён (версия " + version + "). "
        val files = store.readyFiles(language, version)
            ?: return head + store.lastError.ifBlank {
                "Модель для " + language + " не скачана: нажми «Скачать модель»"
            } + "."
        return head + "Модель на месте: " + files.speech.name + ", " +
            (files.speech.length() / (1024 * 1024)) + " МиБ. " +
            "Фраза заканчивается сама: после речи тишина " +
            (TinyAsrEndpointing.DEFAULT_SILENCE_TIMEOUT_MILLIS / 1000) + " с или " +
            "максимум " + (TinyAsrEndpointing.DEFAULT_MAX_PHRASE_MILLIS / 1000) + " с."
    }

    /** Движок распознавания или честный отказ с причиной. */
    fun recognizer(): SpeechToText {
        if (!TinyAsrEngine.available()) {
            return UnavailableSpeechToText("офлайн-распознавание недоступно: нативная библиотека не подключена")
        }
        val version = libraryVersion()
        val files = store.readyFiles(language, version)
            ?: return UnavailableSpeechToText(
                store.lastError.ifBlank { "модель tinyasr не скачана: скачай её в настройках" },
            )
        val loaded = engine
            ?: TinyAsrEngine.load(files.speech.absolutePath, files.vad.absolutePath)?.also { engine = it }
            ?: return UnavailableSpeechToText("модель tinyasr не загрузилась: " + TinyAsrEngine.lastLoadError)
        return TinyAsrRecognizer(loaded, MicrophoneAudio(appContext))
    }

    /** Скачать модель; null — готово, иначе причина. Ход скачивания — в [progress]. */
    suspend fun download(): String? = withContext(Dispatchers.IO) {
        if (!TinyAsrEngine.available()) {
            val reason = "нативная библиотека tinyasr не подключена"
            _progress.value = "Не получилось: " + reason
            return@withContext reason
        }
        _progress.value = "Готовлю список моделей…"
        val failure = store.download(language, libraryVersion()) { text -> _progress.value = text }
        _progress.value = if (failure == null) "Модель скачана." else "Не получилось: " + failure
        engine?.close()
        engine = null
        failure
    }

    /**
     * Самопроверка нативной части (отладочный вход): версия библиотеки,
     * загрузка модели и распознавание секунды тишины. Ничего не выдумывает:
     * каждая ступень сообщает, что реально получилось.
     */
    fun selfCheck(): String {
        if (!TinyAsrEngine.available()) return "нативная библиотека не подключена"
        val version = libraryVersion()
        val files = store.readyFiles(language, version)
            ?: return "версия " + version + ", " + store.lastError.ifBlank { "модель не скачана" }
        val loaded = TinyAsrEngine.load(files.speech.absolutePath, files.vad.absolutePath)
            ?: return "версия " + version + ", модель не загрузилась: " + TinyAsrEngine.lastLoadError
        return try {
            val session = loaded.session(language)
                ?: return "версия " + version + ", сессия не создалась: " + loaded.error()
            val events = try {
                session.push(FloatArray(MicrophoneAudio.SAMPLE_RATE)) + session.finish()
            } finally {
                session.close()
            }
            "версия " + version + ", языки: " + loaded.languages.joinToString(",") +
                ", порция " + loaded.chunkMillis + " мс, тишина: событий " + events.size
        } finally {
            loaded.close()
        }
    }
}
