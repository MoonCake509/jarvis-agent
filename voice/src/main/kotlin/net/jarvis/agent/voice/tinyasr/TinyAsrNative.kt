package net.jarvis.agent.voice.tinyasr

/**
 * Мост к нативной библиотеке tinyasr (блок 18, пункт 2). Методы регистрируются
 * в JNI_OnLoad через RegisterNatives, поэтому класс нельзя переименовывать
 * и удалять при минификации: для него есть keep-правило.
 *
 * Дескрипторы — это адреса tinyasr_models и tinyasr_session; 0 — ошибка,
 * текст которой приходит в errorOut.
 */
object TinyAsrNative {

    private val loaded: Boolean = runCatching { System.loadLibrary("jarvis_asr") }.isSuccess

    /** Библиотека есть в сборке и загрузилась. */
    fun available(): Boolean = loaded

    external fun version(): Int

    external fun loadModels(asrPath: String, vadPath: String, errorOut: Array<String>): Long

    external fun freeModels(handle: Long)

    external fun chunkMs(handle: Long): Int

    external fun setThreads(handle: Long, threads: Int)

    external fun langCount(handle: Long): Int

    external fun lang(handle: Long, index: Int): String?

    external fun sessionNew(models: Long, lang: String, beam: Int, lowCpu: Boolean, errorOut: Array<String>): Long

    external fun sessionPush(session: Long, pcm: FloatArray): ByteArray?

    external fun sessionFinish(session: Long): ByteArray?

    external fun sessionFree(session: Long)
}
