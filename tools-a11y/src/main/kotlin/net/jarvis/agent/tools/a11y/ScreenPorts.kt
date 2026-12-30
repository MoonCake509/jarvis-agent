package net.jarvis.agent.tools.a11y

/**
 * Порты инструментов экрана блока 2. Android здесь нет: на телефоне порты
 * реализуют адаптеры модуля, в тестах — двойники.
 */

/** Что сейчас на экране: приложение и видимые строки по порядку сверху вниз. */
data class ScreenContent(
    val appLabel: String,
    val packageName: String,
    val lines: List<String>,
) {
    /** Есть ли на экране упоминание контакта: по строкам или названию приложения. */
    fun mentions(text: String): Boolean {
        val key = text.trim()
        if (key.isEmpty()) return false
        return lines.any { it.contains(key, ignoreCase = true) } || appLabel.contains(key, ignoreCase = true)
    }
}

sealed class ScreenReadResult {
    data class Content(val content: ScreenContent) : ScreenReadResult()

    /** На экране нет текста: защищённое окно или пустой экран. */
    object NothingVisible : ScreenReadResult()

    /** Служба доступности не подключена. */
    object ServiceUnavailable : ScreenReadResult()

    data class Failed(val reason: String) : ScreenReadResult()
}

interface ScreenReader {
    suspend fun read(): ScreenReadResult
}

sealed class LockResult {
    object Locked : LockResult()
    object ServiceUnavailable : LockResult()
    data class Unsupported(val reason: String) : LockResult()
    data class Failed(val reason: String) : LockResult()
}

interface ScreenLocker {
    suspend fun lock(): LockResult

    /** Экран заблокирован; null — прочитать не удалось. */
    fun isLocked(): Boolean?
}

sealed class AppActionResult {
    object Done : AppActionResult()
    object ServiceUnavailable : AppActionResult()
    object NeedsPermission : AppActionResult()
    object NothingFound : AppActionResult()
    data class Failed(val reason: String) : AppActionResult()
}

interface ScreenApps {
    /** Название приложения на экране; null — прочитать не удалось. */
    fun foreground(): String?

    /** Убрать приложение с экрана: домой. */
    suspend fun close(): AppActionResult

    /** Вернуться к приложению, которое было открыто до текущего. */
    suspend fun previous(): AppActionResult
}

sealed class RecordResult {
    object Started : RecordResult()
    object AlreadyRecording : RecordResult()

    /** Система спрашивает разрешение на запись: подтвердить может только владелец. */
    object NeedsConsent : RecordResult()

    data class Failed(val reason: String) : RecordResult()
}

sealed class StopResult {
    data class Saved(val path: String, val durationMillis: Long, val bytes: Long) : StopResult()
    object NotRecording : StopResult()
    data class Failed(val reason: String) : StopResult()
}

interface ScreenRecorder {
    fun isRecording(): Boolean
    suspend fun start(): RecordResult
    suspend fun stop(): StopResult
}

/**
 * Непрочитанные сообщения от контакта. Правило ADR-019: скриншот переписки
 * при непрочитанных — уровень 3. null — узнать нельзя, и тогда агент спрашивает.
 */
interface UnreadSource {
    fun unreadCount(contact: String): Int?
}
