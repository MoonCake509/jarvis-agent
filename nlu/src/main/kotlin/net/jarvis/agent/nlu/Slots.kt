package net.jarvis.agent.nlu

/** Значение слота разобранной фразы. */
sealed class Slot {
    data class Text(val value: String) : Slot()
    data class Number(val value: Long) : Slot()
    data class Flag(val value: Boolean) : Slot()
    data class TextList(val value: List<String>) : Slot()
}

data class ParsedCommand(
    val toolId: String,
    val slots: Map<String, Slot>,
    val confidence: Double,
)

enum class AnswerKind { YES, NO }

enum class MetaKind { SILENCE_JOURNAL, UNDO_LAST }

sealed class ParseResult {
    data class Command(val command: ParsedCommand) : ParseResult()
    data class ConfirmationAnswer(val answer: AnswerKind, val confidence: Double) : ParseResult()
    data class Meta(val kind: MetaKind, val confidence: Double) : ParseResult()

    /** «Исправь: не Елена, а Ольга»: правка ожидающего подтверждения. */
    data class Correction(val from: String, val to: String, val confidence: Double) : ParseResult()

    data class NeedsClarification(val question: String, val missing: List<String>, val confidence: Double) : ParseResult()
    data class NotUnderstood(val text: String, val confidence: Double) : ParseResult()
}
