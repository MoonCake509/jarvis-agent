package net.jarvis.agent.core

enum class LogLevel { DEBUG, INFO, WARN, ERROR }

/**
 * Куда уходят записи журнала диагностики. Ядро не знает про Android:
 * logcat подставляет приложение, тесты — сборщик.
 */
interface LogSink {
    fun write(level: LogLevel, tag: String, message: String, error: Throwable?)
}

object NoopLogSink : LogSink {
    override fun write(level: LogLevel, tag: String, message: String, error: Throwable?) = Unit
}

/** Сборщик записей: тесты проверяют, что решение агента попало в лог. */
class CollectingLogSink : LogSink {

    private val entries = mutableListOf<String>()

    override fun write(level: LogLevel, tag: String, message: String, error: Throwable?) {
        val tail = if (error == null) "" else " (" + error.javaClass.simpleName + ")"
        synchronized(entries) { entries += level.name + " " + tag + ": " + message + tail }
    }

    fun lines(): List<String> = synchronized(entries) { entries.toList() }

    fun clear() = synchronized(entries) { entries.clear() }
}

object JarvisLog {

    @Volatile
    var sink: LogSink = NoopLogSink

    fun d(tag: String, message: String) = sink.write(LogLevel.DEBUG, tag, message, null)

    fun i(tag: String, message: String) = sink.write(LogLevel.INFO, tag, message, null)

    fun w(tag: String, message: String) = sink.write(LogLevel.WARN, tag, message, null)

    fun e(tag: String, message: String, error: Throwable? = null) =
        sink.write(LogLevel.ERROR, tag, message, error)
}
