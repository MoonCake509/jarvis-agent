package net.jarvis.agent.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class JournalTest {

    private fun entry(phrase: String, id: Long = 0L) = JournalEntry(
        id = id,
        timestampMillis = 1_000L,
        utteranceId = "u" + phrase,
        phrase = phrase,
        parse = "tool {}",
        confidence = 1.0,
        level = 1,
        decision = "выполнено",
        result = "сделано",
    )

    @Test
    fun recentReturnsNewestFirst() {
        runBlocking {
            val journal = InMemoryJournal()
            journal.record(entry("первая"))
            journal.record(entry("вторая"))
            journal.record(entry("третья"))

            val recent = journal.recent(2)

            assertEquals(2, recent.size)
            assertEquals("третья", recent[0].phrase)
            assertEquals("вторая", recent[1].phrase)
        }
    }

    @Test
    fun idsIncrease() {
        runBlocking {
            val journal = InMemoryJournal()
            val first = journal.record(entry("первая"))
            val second = journal.record(entry("вторая"))
            assertEquals(1L, first.id)
            assertEquals(2L, second.id)
            assertEquals(2, journal.size())
        }
    }
}
