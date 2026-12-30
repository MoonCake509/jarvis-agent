package net.jarvis.agent.core

data class UndoEntry(
    val utteranceId: String,
    val phrase: String,
    val inverse: InverseAction,
    val level: Int,
)

/** Стек обратимых действий для команды «отмени последнее действие». */
class UndoStack {

    private val entries = ArrayDeque<UndoEntry>()

    fun push(entry: UndoEntry) { entries.addLast(entry) }

    fun pop(): UndoEntry? = entries.removeLastOrNull()

    fun peek(): UndoEntry? = entries.lastOrNull()

    fun size(): Int = entries.size
}
