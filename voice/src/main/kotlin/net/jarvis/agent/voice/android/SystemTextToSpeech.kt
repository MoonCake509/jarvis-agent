package net.jarvis.agent.voice.android

import android.content.Context
import net.jarvis.agent.voice.TextToSpeech
import java.util.Locale

/** Системный синтез речи android.speech.tts, русский голос. */
class SystemTextToSpeech(context: Context) : TextToSpeech {

    private val appContext = context.applicationContext
    private var engine: android.speech.tts.TextToSpeech? = null

    @Volatile
    private var isReady = false

    override val ready: Boolean get() = isReady

    init {
        engine = android.speech.tts.TextToSpeech(appContext) { status ->
            if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                val result = engine?.setLanguage(Locale.forLanguageTag("ru-RU"))
                isReady = result != android.speech.tts.TextToSpeech.LANG_MISSING_DATA &&
                    result != android.speech.tts.TextToSpeech.LANG_NOT_SUPPORTED
            }
        }
    }

    override fun speak(text: String) {
        val tts = engine ?: return
        if (!isReady || text.isBlank()) return
        tts.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "jarvis-" + System.currentTimeMillis())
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
}
