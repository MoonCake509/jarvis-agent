package net.jarvis.agent.core

enum class ConfirmationAnswer { YES, NO }

/**
 * Ожидающее подтверждение. Хранит ровно те аргументы, которые были прочитаны вслух:
 * после «да» выполняется прочитанное, любая правка приходит новой командой
 * и требует нового подтверждения.
 */
class PendingConfirmation(
    val intent: Intent,
    val request: ConfirmationRequest,
    val startedAtMillis: Long,
    val remaining: List<Intent> = emptyList(),
    val record: Boolean = true,
    /** Запись стека отмены: подтверждают обратное действие, а не команду. */
    val undo: UndoEntry? = null,
) {
    val deadlineMillis: Long get() = startedAtMillis + request.windowMillis

    fun isExpired(nowMillis: Long): Boolean = nowMillis >= deadlineMillis
}
