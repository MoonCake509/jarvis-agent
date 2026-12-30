package net.jarvis.agent.core

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.tools.AgentForgetTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** «Забудь это»: журнал забывает последнюю чужую фразу, инструмент — уровень 3. */
class ForgetTest {

    private fun entry(phrase: String, utteranceId: String) = JournalEntry(
        timestampMillis = 1_000L,
        utteranceId = utteranceId,
        phrase = phrase,
        parse = "tool {}",
        confidence = 1.0,
        level = 1,
        decision = "выполнено",
        result = "сделано",
    )

    /** Журнал, который отдаёт записи, но не удаляет их: проверка должна это заметить. */
    private class StubbornJournal : Journal {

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
            return entries.filter { it.utteranceId == target.utteranceId }.asReversed()
        }
    }

    @Test
    fun forgetRemovesAllEntriesOfLastForeignPhrase() = runBlocking {
        val journal = InMemoryJournal()
        journal.record(entry("включи фонарик", "u1"))
        journal.record(entry("выключи фонарик", "u1"))
        journal.record(entry("забудь это", "u2"))

        val removed = journal.forgetLast("u2")

        assertEquals(2, removed.size)
        assertEquals("выключи фонарик", removed[0].phrase)
        assertEquals(1, journal.size())
        assertEquals("забудь это", journal.recent(1)[0].phrase)
    }

    @Test
    fun forgetOnEmptyJournalReturnsNothing() = runBlocking {
        assertTrue(InMemoryJournal().forgetLast("u1").isEmpty())
    }

    @Test
    fun forgetWithoutExceptionTakesNewestPhrase() = runBlocking {
        val journal = InMemoryJournal()
        journal.record(entry("первая", "u1"))
        journal.record(entry("вторая", "u2"))

        val removed = journal.forgetLast()

        assertEquals(1, removed.size)
        assertEquals("вторая", removed[0].phrase)
        assertEquals(1, journal.size())
    }

    @Test
    fun forgetKeepsOlderPhrases() = runBlocking {
        val journal = InMemoryJournal()
        journal.record(entry("первая", "u1"))
        journal.record(entry("вторая", "u2"))

        journal.forgetLast("u3")

        assertEquals(1, journal.size())
        assertEquals("первая", journal.recent(1)[0].phrase)
    }

    @Test
    fun toolForgetsAndReportsPhrase() = runBlocking {
        val journal = InMemoryJournal()
        journal.record(entry("включи фонарик", "u1"))
        val tool = AgentForgetTool(journal)

        val result = tool.execute(Args.EMPTY, "u2")

        assertTrue(result.ok)
        assertTrue(result.message.contains("включи фонарик"))
        assertEquals(0, journal.size())
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun toolSaysWhenNothingToForget() = runBlocking {
        val journal = InMemoryJournal()
        journal.record(entry("забудь это", "u2"))
        val tool = AgentForgetTool(journal)

        val result = tool.execute(Args.EMPTY, "u2")

        assertTrue(result.ok)
        assertTrue(result.message.contains("нечего забывать"))
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun verifyFailsWithoutExecution() = runBlocking {
        assertFalse(AgentForgetTool(InMemoryJournal()).verify(Args.EMPTY))
    }

    @Test
    fun verifyFailsWhenEntriesStay() = runBlocking {
        val journal = StubbornJournal()
        journal.record(entry("включи фонарик", "u1"))
        val tool = AgentForgetTool(journal)

        tool.execute(Args.EMPTY, "u2")

        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun gateAsksConfirmationAtLevelThree() = runBlocking {
        val registry = registryOf(AgentForgetTool(InMemoryJournal()))

        val decision = Gate(registry).decide(intent("agent.forget"), DeviceState())

        val confirm = decision as GateDecision.Confirm
        assertEquals(3, confirm.request.level)
        assertEquals(ConfirmMode.YES, confirm.request.mode)
    }

    @Test
    fun toolIsLocalAndNotAllowedWhenLocked() {
        val spec = AgentForgetTool(InMemoryJournal()).spec

        assertTrue(spec.offline)
        assertFalse(spec.allowedWhenLocked)
        assertEquals(ToolCategory.SECURITY, spec.category)
    }
}
