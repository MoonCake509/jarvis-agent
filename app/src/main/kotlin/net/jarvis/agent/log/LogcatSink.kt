package net.jarvis.agent.log

import android.util.Log
import net.jarvis.agent.core.LogLevel
import net.jarvis.agent.core.LogSink

/** Диагностика на устройстве: записи ядра уходят в logcat с префиксом «Jarvis». */
class LogcatSink : LogSink {

    override fun write(level: LogLevel, tag: String, message: String, error: Throwable?) {
        Log.println(priorityOf(level), PREFIX + tag, format(message, error))
    }

    companion object {
        const val PREFIX = "Jarvis."

        fun priorityOf(level: LogLevel): Int = when (level) {
            LogLevel.DEBUG -> Log.DEBUG
            LogLevel.INFO -> Log.INFO
            LogLevel.WARN -> Log.WARN
            LogLevel.ERROR -> Log.ERROR
        }

        /**
         * Текст исключения в logcat не уходит (блок 21, H1): в сообщениях ошибок
         * бывает личный текст фразы. Остаётся только класс исключения.
         */
        fun format(message: String, error: Throwable?): String = if (error == null) {
            message
        } else {
            message + " (" + error.javaClass.simpleName + ")"
        }
    }
}
