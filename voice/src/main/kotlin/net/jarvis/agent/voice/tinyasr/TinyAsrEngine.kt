package net.jarvis.agent.voice.tinyasr

/** Сессия распознавания: push порции звука и finish в конце. */
interface TinyAsrSessionPort {
    fun push(pcm: FloatArray): List<TinyAsrEvent>
    fun finish(): List<TinyAsrEvent>
    fun close()
}

/** Загруженные модели: длина порции звука и сессия на одном языке. */
interface TinyAsrEnginePort {
    val chunkMillis: Int
    fun session(language: String): TinyAsrSessionPort?
    fun error(): String
}

/** Загруженные модели tinyasr: дескриптор, языки файла и длина порции звука. */
class TinyAsrEngine private constructor(
    private val handle: Long,
    val languages: List<String>,
    override val chunkMillis: Int,
) : TinyAsrEnginePort {

    @Volatile
    private var lastError: String = ""

    /** Причина последнего отказа (пусто — отказа не было). */
    override fun error(): String = lastError

    /** Сессия распознавания на одном языке; null — отказ, причина в [error]. */
    override fun session(language: String): TinyAsrSessionPort? {
        val errors = arrayOf("")
        val session = TinyAsrNative.sessionNew(handle, language, 0, false, errors)
        if (session == 0L) {
            lastError = errors[0].ifBlank { "сессия распознавания не создалась" }
            return null
        }
        lastError = ""
        return TinyAsrSession(session)
    }

    fun close() {
        TinyAsrNative.freeModels(handle)
    }

    companion object {

        /** Нативная библиотека есть в сборке и загрузилась. */
        fun available(): Boolean = TinyAsrNative.available()

        /** Версия библиотеки (её API и формата моделей); 0 — библиотеки нет. */
        fun libraryVersion(): Int = if (TinyAsrNative.available()) TinyAsrNative.version() else 0

        /** Загрузить модель речи и silero-vad с диска; null — отказ, причина в [lastLoadError]. */
        fun load(asrPath: String, vadPath: String): TinyAsrEngine? {
            if (!TinyAsrNative.available()) {
                lastLoadError = "нативная библиотека tinyasr не подключена"
                return null
            }
            val errors = arrayOf("")
            val handle = TinyAsrNative.loadModels(asrPath, vadPath, errors)
            if (handle == 0L) {
                lastLoadError = errors[0].ifBlank { "модель не загрузилась" }
                return null
            }
            val languages = (0 until TinyAsrNative.langCount(handle))
                .mapNotNull { TinyAsrNative.lang(handle, it) }
            lastLoadError = ""
            return TinyAsrEngine(handle, languages, TinyAsrNative.chunkMs(handle))
        }

        /** Причина последнего отказа [load]. */
        var lastLoadError: String = ""
            private set
    }
}

/** Сессия распознавания: push порции звука и finish в конце. */
class TinyAsrSession internal constructor(private val handle: Long) : TinyAsrSessionPort {

    override fun push(pcm: FloatArray): List<TinyAsrEvent> {
        val json = TinyAsrNative.sessionPush(handle, pcm) ?: return emptyList()
        return TinyAsrEvents.parse(String(json, Charsets.UTF_8))
    }

    override fun finish(): List<TinyAsrEvent> {
        val json = TinyAsrNative.sessionFinish(handle) ?: return emptyList()
        return TinyAsrEvents.parse(String(json, Charsets.UTF_8))
    }

    override fun close() {
        TinyAsrNative.sessionFree(handle)
    }
}
