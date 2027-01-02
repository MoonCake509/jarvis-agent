package net.jarvis.agent.core

data class UndoEntry(
    val utteranceId: String,
    val phrase: String,
    val inverse: InverseAction,
    val level: Int,
)

/**
 * Стек обратимых действий для команды «отмени последнее действие».
 * Глубина ограничена: старые записи вытесняются, стек не растёт без конца.
 */
class UndoStack(private val maxEntries: Int = MAX_ENTRIES) {

    private val entries = ArrayDeque<UndoEntry>()

    fun push(entry: UndoEntry) {
        entries.addLast(entry)
        while (entries.size > maxEntries) entries.removeFirst()
    }

    fun pop(): UndoEntry? = entries.removeLastOrNull()

    fun peek(): UndoEntry? = entries.lastOrNull()

    fun size(): Int = entries.size

    companion object {
        const val MAX_ENTRIES = 32
    }
}
