package net.jarvis.agent.bridge

import net.jarvis.agent.core.Journal
import net.jarvis.agent.tools.local.LocalStore
import net.jarvis.agent.tools.server.NoteSource
import net.jarvis.agent.tools.server.SyncItem
import java.time.Instant

/**
 * Черновик синхронизации: заметки и последние записи журнала уходят на сервер
 * как есть, без обратной загрузки. Время — ISO 8601 в UTC.
 */
class AppNoteSource(
    private val store: LocalStore,
    private val journal: Journal,
    private val journalLimit: Int = DEFAULT_JOURNAL_LIMIT,
) : NoteSource {

    override suspend fun items(): List<SyncItem> {
        val notes = store.notes().map { note ->
            SyncItem(
                clientId = "note-" + note.id,
                kind = "note",
                text = note.text,
                createdAt = iso(note.createdAtMillis),
                updatedAt = iso(note.createdAtMillis),
            )
        }
        val entries = journal.recent(journalLimit).map { entry ->
            SyncItem(
                clientId = "journal-" + entry.id,
                kind = "journal",
                text = entry.phrase + " — " + entry.result,
                createdAt = iso(entry.timestampMillis),
                updatedAt = iso(entry.timestampMillis),
            )
        }
        return notes + entries
    }

    private fun iso(millis: Long): String = Instant.ofEpochMilli(millis).toString()

    private companion object {
        const val DEFAULT_JOURNAL_LIMIT = 50
    }
}
