package net.jarvis.agent.core

data class JournalEntry(
    val id: Long = 0L,
    val timestampMillis: Long,
    val utteranceId: String,
    val phrase: String,
    val parse: String,
    val confidence: Double,
    val level: Int,
    val decision: String,
    val result: String,
)

interface Journal {
    suspend fun record(entry: JournalEntry): JournalEntry

    /** Последние записи, новые первыми. */
    suspend fun recent(limit: Int): List<JournalEntry>

    suspend fun size(): Int

    /**
     * «Забудь это»: удаляет все записи самой последней чужой фразы и
     * возвращает их, новые первыми. Записи текущей фразы (exceptUtteranceId)
     * не трогаются: их журнал пишет вокруг вызова инструмента. Пустой список —
     * забывать нечего.
     */
    suspend fun forgetLast(exceptUtteranceId: String? = null): List<JournalEntry>
}

class InMemoryJournal : Journal {

    private val entries = mutableListOf<JournalEntry>()
    private var nextId = 1L

    override suspend fun record(entry: JournalEntry): JournalEntry {
        val stored = entry.copy(id = nextId++)
        entries += stored
        return stored
    }

    override suspend fun recent(limit: Int): List<JournalEntry> = entries.asReversed().take(limit)

    override suspend fun size(): Int = entries.size

    override suspend fun forgetLast(exceptUtteranceId: String?): List<JournalEntry> {
        val target = entries.lastOrNull { it.utteranceId != exceptUtteranceId } ?: return emptyList()
        val removed = entries.filter { it.utteranceId == target.utteranceId }.asReversed()
        entries.removeAll { it.utteranceId == target.utteranceId }
        return removed
    }
}
