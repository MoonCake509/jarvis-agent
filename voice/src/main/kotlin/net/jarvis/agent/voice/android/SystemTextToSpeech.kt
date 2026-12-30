package net.jarvis.agent.voice.android

import android.content.Context
import android.os.Bundle
import net.jarvis.agent.voice.TextToSpeech
import net.jarvis.agent.voice.VoiceSettings
import java.util.Locale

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

    override val ready: Boolean get() = isReady

    init {
        engine = android.speech.tts.TextToSpeech(appContext) { status ->
            if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                val result = engine?.setLanguage(Locale.forLanguageTag("ru-RU"))
                isReady = result != android.speech.tts.TextToSpeech.LANG_MISSING_DATA &&
                    result != android.speech.tts.TextToSpeech.LANG_NOT_SUPPORTED
                if (isReady) initialVoice?.let { name -> selectVoice(name) }
            }
        }
    }

    override fun speak(text: String) {
        val tts = engine ?: return
        if (!isReady || text.isBlank()) return
        val params = Bundle().apply {
            putFloat(android.speech.tts.TextToSpeech.Engine.KEY_PARAM_VOLUME, volumePercent / 100f)
        }
        tts.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, params, "jarvis-" + System.currentTimeMillis())
    }

    override fun stop() {
        try {
            engine?.stop()
        } catch (e: Exception) {
            // синтезатор уже остановлен
        }
    }

    override fun release() {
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
