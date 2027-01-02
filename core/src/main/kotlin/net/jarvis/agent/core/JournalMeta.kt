package net.jarvis.agent.core

/**
 * Что из записи журнала можно отдавать наружу (блок 21, H1): время, инструмент,
 * уровень, решение и уверенность. Текст фразы, разбор с аргументами и текст
 * результата остаются только на устройстве.
 */
object JournalMeta {

    /** Инструмент из строки разбора «toolId {аргументы}»; аргументы не уходят. */
    fun toolIdOf(parse: String): String {
        val trimmed = parse.trim()
        if (trimmed.isEmpty()) return ""
        val end = trimmed.indexOfFirst { it.isWhitespace() || it == '{' }
        return when {
            end < 0 -> trimmed
            end == 0 -> ""
            else -> trimmed.substring(0, end)
        }
    }

    /** Действие действительно выполнено: обычное действие или отмена. */
    fun okOf(decision: String): Boolean = decision == "выполнено" || decision == "отменено"

    /** Строка метаданных для старого протокола синхронизации: без текста. */
    fun summary(entry: JournalEntry): String {
        val tool = toolIdOf(entry.parse).ifEmpty { "—" }
        return tool + " · уровень " + entry.level + " · " + entry.decision
    }
}
