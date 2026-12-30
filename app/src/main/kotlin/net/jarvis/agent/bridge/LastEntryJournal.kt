package net.jarvis.agent.bridge

import net.jarvis.agent.core.Journal
import net.jarvis.agent.core.JournalEntry

/**
 * Журнал с последней записью в памяти: команда «почему ты так решил» отвечает
 * сразу, без обращения к базе и без блокировки потока.
 */
class LastEntryJournal(private val inner: Journal) : Journal {

    @Volatile
    private var last: JournalEntry? = null

    override suspend fun record(entry: JournalEntry): JournalEntry {
        val stored = inner.record(entry)
        last = stored
        return stored
    }

    override suspend fun recent(limit: Int): List<JournalEntry> = inner.recent(limit)

    override suspend fun size(): Int = inner.size()

    override suspend fun forgetLast(exceptUtteranceId: String?): List<JournalEntry> {
        val removed = inner.forgetLast(exceptUtteranceId)
        if (removed.isNotEmpty()) last = inner.recent(1).firstOrNull()
        return removed
    }

    fun lastEntry(): JournalEntry? = last
}
