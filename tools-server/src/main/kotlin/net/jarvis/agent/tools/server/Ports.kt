package net.jarvis.agent.tools.server

/**
 * Порты этапа 4: всё, что инструмент не может сделать сам на сервере.
 * На телефоне — адаптеры приложения, в тестах — двойники.
 */

/** CSV-выписка, которую владелец выбрал в настройках. null — файл не выбран. */
interface StatementSource {
    suspend fun read(): String?
}

/** Локальное напоминание: его создаёт приложение, сервер только подсказывает дату. */
interface ReminderPort {
    suspend fun create(triggerAtMillis: Long, text: String): Boolean
}

/** Заметка или запись журнала для черновой синхронизации. */
data class SyncItem(
    val clientId: String,
    val kind: String,
    val text: String,
    val createdAt: String,
    val updatedAt: String,
)

interface NoteSource {
    suspend fun items(): List<SyncItem>
}

/** Куда сохранить вложение из письма. Возвращает путь или null, если сохранить не удалось. */
interface AttachmentSink {
    suspend fun save(name: String, bytes: ByteArray): String?
}

/** Экраны аналитики: инструмент говорит, какой показать, приложение рисует. */
interface ScreenOpener {
    fun open(screen: String)

    companion object {
        const val FINANCE = "finance"
        const val HEALTH = "health"
        const val MAIL = "mail"
    }
}

object NoopScreenOpener : ScreenOpener {
    override fun open(screen: String) = Unit
}