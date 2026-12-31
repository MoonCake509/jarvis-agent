package net.jarvis.agent.voice.android

import android.content.Context
import android.os.Bundle
import android.speech.tts.UtteranceProgressListener
import net.jarvis.agent.voice.TextToSpeech
import net.jarvis.agent.voice.VoiceSettings
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Системный синтез речи android.speech.tts, русский голос.
 * Громкость и голос настраиваются владельцем; список голосов движок может
 * не отдать — тогда экран настроек показывает системный голос.
 */
class SystemTextToSpeech(
    context: Context,
    initialVolume: Int = DEFAULT_VOLUME,
    private val initialVoice: String? = null,
) : TextToSpeech, VoiceSettings {

    private val appContext = context.applicationContext
    private var engine: android.speech.tts.TextToSpeech? = null

    @Volatile
    private var isReady = false

    private var volumePercent = initialVolume.coerceIn(0, 100)
    private var selected: String? = null
    private val pendingCallbacks = ConcurrentHashMap<String, () -> Unit>()
    private val utteranceSeq = AtomicLong(0)

    override val ready: Boolean get() = isReady

    init {
        val tts = android.speech.tts.TextToSpeech(appContext) { status ->
            if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                val result = engine?.setLanguage(Locale.forLanguageTag("ru-RU"))
                isReady = result != android.speech.tts.TextToSpeech.LANG_MISSING_DATA &&
                    result != android.speech.tts.TextToSpeech.LANG_NOT_SUPPORTED
                if (isReady) initialVoice?.let { name -> selectVoice(name) }
            }
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = finishUtterance(utteranceId)
            override fun onError(utteranceId: String?) = finishUtterance(utteranceId)
            override fun onError(utteranceId: String?, errorCode: Int) = finishUtterance(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finishUtterance(utteranceId)
        })
        engine = tts
    }

    override fun speak(text: String) {
        speak(text) {}
    }

    override fun speak(text: String, onDone: () -> Unit) {
        val tts = engine
        if (tts == null || !isReady || text.isBlank()) {
            onDone()
            return
        }
        val id = "jarvis-" + utteranceSeq.incrementAndGet()
        pendingCallbacks.clear()
        pendingCallbacks[id] = onDone
        val params = Bundle().apply {
            putFloat(android.speech.tts.TextToSpeech.Engine.KEY_PARAM_VOLUME, volumePercent / 100f)
        }
        val result = tts.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, params, id)
        if (result != android.speech.tts.TextToSpeech.SUCCESS) {
            pendingCallbacks.remove(id)
            onDone()
        }
    }

    /** Синтез закончил (или прервал) фразу — сообщаем тому, кто ждёт конца озвучки. */
    private fun finishUtterance(utteranceId: String?) {
        if (utteranceId == null) return
        pendingCallbacks.remove(utteranceId)?.invoke()
    }

    override fun stop() {
        pendingCallbacks.clear()
        try {
            engine?.stop()
        } catch (e: Exception) {
            // синтезатор уже остановлен
        }
    }

    override fun release() {
        pendingCallbacks.clear()
        try {
            engine?.shutdown()
        } catch (e: Exception) {
            // синтезатор уже выключен
        }
        engine = null
        isReady = false
    }

    override fun voices(): List<String> = try {
        engine?.voices
            ?.filter { voice -> voice.locale?.language == "ru" }
            ?.map { voice -> voice.name }
            ?.sorted()
            ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    override fun selectVoice(name: String?): Boolean {
        val tts = engine ?: return false
        return try {
            if (name == null) {
                val result = tts.setLanguage(Locale.forLanguageTag("ru-RU"))
                val applied = result != android.speech.tts.TextToSpeech.LANG_MISSING_DATA &&
                    result != android.speech.tts.TextToSpeech.LANG_NOT_SUPPORTED
                if (applied) selected = null
                applied
            } else {
                val target = tts.voices?.firstOrNull { voice -> voice.name == name } ?: return false
                val applied = tts.setVoice(target) == android.speech.tts.TextToSpeech.SUCCESS
                if (applied) selected = name
                applied
            }
        } catch (e: Exception) {
            false
        }
    }

    override fun selectedVoice(): String? = selected

    override fun volume(): Int = volumePercent

    override fun setVolume(percent: Int): Int {
        volumePercent = percent.coerceIn(0, 100)
        return volumePercent
    }

    companion object {
        const val DEFAULT_VOLUME = 80
    }
}
