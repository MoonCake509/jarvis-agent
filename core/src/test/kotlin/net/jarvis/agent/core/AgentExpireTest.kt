package net.jarvis.agent.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Таймер подтверждения держит тот, кто говорит с владельцем. Ядро закрывает
 * окно по его сигналу, даже если по часам оно ещё не истекло.
 */
class AgentExpireTest {

    private fun agentWith(vararg tools: Tool, journal: Journal = InMemoryJournal(), clock: Clock = FixedClock(0L)): Agent =
        Agent(registryOf(*tools), journal, clock)

    @Test
    fun expiredCountdownRunsTheConfirmedIntent() {
        runBlocking {
            val tool = FakeTool(ToolSpec("call.dial", ArgsSchema.EMPTY, { _, _ -> 2 }))
            val agent = agentWith(tool)

            agent.handle(Utterance.Command(intent("call.dial")))
            val reply = agent.expire("u1")

            assertTrue(reply is AgentReply.Done)
            assertEquals(1, tool.executions.size)
            assertNull(agent.pendingConfirmation())
        }
    }

    @Test
    fun expiredYesWindowCancels() {
        runBlocking {
            val tool = FakeTool(ToolSpec("note.delete", ArgsSchema.EMPTY, { _, _ -> 3 }))
            val agent = agentWith(tool)

            agent.handle(Utterance.Command(intent("note.delete")))
            val reply = agent.expire("u1")

            assertTrue(reply is AgentReply.Cancelled)
            assertEquals(0, tool.executions.size)
        }
    }

    @Test
    fun expireWithoutPendingConfirmationDoesNothing() {
        runBlocking {
            val agent = agentWith()

            assertNull(agent.expire("u1"))
        }
    }

    @Test
    fun expireIgnoresAnotherUtterance() {
        runBlocking {
            val tool = FakeTool(ToolSpec("call.dial", ArgsSchema.EMPTY, { _, _ -> 2 }))
            val agent = agentWith(tool)

            agent.handle(Utterance.Command(intent("call.dial")))

            assertNull(agent.expire("u2"))
            assertEquals(0, tool.executions.size)
            assertNotNull(agent.pendingConfirmation())
        }
    }

    @Test
    fun expireAfterAnswerDoesNothing() {
        runBlocking {
            val tool = FakeTool(ToolSpec("note.delete", ArgsSchema.EMPTY, { _, _ -> 3 }))
            val agent = agentWith(tool)

            agent.handle(Utterance.Command(intent("note.delete")))
            agent.handle(Utterance.Answer("u1", "да", ConfirmationAnswer.YES))

            assertNull(agent.expire("u1"))
            assertEquals(1, tool.executions.size)
        }
    }

    @Test
    fun expiredChainRunsRemainingSteps() {
        runBlocking {
            val first = FakeTool(ToolSpec("call.dial", ArgsSchema.EMPTY, { _, _ -> 2 }))
            val second = FakeTool(ToolSpec("journal.show", ArgsSchema.EMPTY, { _, _ -> 0 }))
            val agent = agentWith(first, second)

            agent.handle(
                Utterance.Command(intent("call.dial", then = listOf(intent("journal.show", utteranceId = "u1")))),
            )
            val reply = agent.expire("u1")

            assertTrue(reply is AgentReply.Done)
            assertEquals(1, first.executions.size)
            assertEquals(1, second.executions.size)
        }
    }

    @Test
    fun expireWritesJournalDecision() {
        runBlocking {
            val journal = InMemoryJournal()
            val tool = FakeTool(ToolSpec("call.dial", ArgsSchema.EMPTY, { _, _ -> 2 }))
            val agent = agentWith(tool, journal = journal)

            agent.handle(Utterance.Command(intent("call.dial")))
            agent.expire("u1")

            assertEquals("подтверждение: отсчёт прошёл", journal.recent(2)[1].decision)
        }
    }

    @Test
    fun promptFinishedRestartsWindowFromEndOfSpeech() {
        runBlocking {
            val clock = FixedClock(1_000L)
            val tool = FakeTool(ToolSpec("call.dial", ArgsSchema.EMPTY, { _, _ -> 2 }))
            val agent = Agent(registryOf(tool), InMemoryJournal(), clock)

            agent.handle(Utterance.Command(intent("call.dial", utteranceId = "u1")))
            clock.advance(2_900L)
            val deadline = agent.confirmationPromptFinished("u1")

            assertEquals(6_900L, deadline)
            assertNotNull(agent.pendingConfirmation())
            assertEquals(false, agent.pendingConfirmation()!!.isExpired(6_899L))
            clock.advance(2_999L)
            val silence = agent.handle(Utterance.Silence("u1"))
            assertTrue(silence is AgentReply.AskConfirmation)
            assertEquals(0, tool.executions.size)

            val reply = agent.expire("u1")
            assertTrue(reply is AgentReply.Done)
            assertEquals(1, tool.executions.size)
        }
    }

    @Test
    fun promptFinishedIgnoresStaleUtterance() {
        runBlocking {
            val clock = FixedClock(1_000L)
            val tool = FakeTool(ToolSpec("call.dial", ArgsSchema.EMPTY, { _, _ -> 2 }))
            val agent = Agent(registryOf(tool), InMemoryJournal(), clock)

            agent.handle(Utterance.Command(intent("call.dial", utteranceId = "u1")))

            assertEquals(null, agent.confirmationPromptFinished("u2"))
        }
    }

    @Test
    fun expiredConfirmationDoesNotRunOnNextCommand() {
        runBlocking {
            val clock = FixedClock(1_000L)
            val dangerous = FakeTool(ToolSpec("call.dial", ArgsSchema.EMPTY, { _, _ -> 2 }))
            val safe = FakeTool(ToolSpec("flashlight.on", ArgsSchema.EMPTY, { _, _ -> 0 }))
            val agent = Agent(registryOf(dangerous, safe), InMemoryJournal(), clock)

            agent.handle(Utterance.Command(intent("call.dial", utteranceId = "u1")))
            clock.advance(3_001L)
            val reply = agent.handle(Utterance.Command(intent("flashlight.on", utteranceId = "u2")))

            assertTrue(reply is AgentReply.Done)
            assertEquals(0, dangerous.executions.size)
            assertEquals(1, safe.executions.size)
            assertNull(agent.pendingConfirmation())
        }
    }

    @Test
    fun expiredConfirmationAnswerIsCancelled() {
        runBlocking {
            val clock = FixedClock(1_000L)
            val tool = FakeTool(ToolSpec("call.dial", ArgsSchema.EMPTY, { _, _ -> 2 }))
            val agent = Agent(registryOf(tool), InMemoryJournal(), clock)

            agent.handle(Utterance.Command(intent("call.dial", utteranceId = "u1")))
            clock.advance(3_001L)
            val reply = agent.handle(Utterance.Answer("u1", "да", ConfirmationAnswer.YES))

            assertTrue(reply is AgentReply.Cancelled)
            assertEquals(0, tool.executions.size)
            assertNull(agent.pendingConfirmation())
        }
    }

    @Test
    fun notUnderstoodPhraseCancelsPendingConfirmation() {
        runBlocking {
            val tool = FakeTool(ToolSpec("call.dial", ArgsSchema.EMPTY, { _, _ -> 2 }))
            val agent = agentWith(tool)

            agent.handle(Utterance.Command(intent("call.dial")))

            val reply = agent.handle(Utterance.NotUnderstood("u2", "фыва", 0.3))

            assertTrue(reply is AgentReply.AskAgain)
            assertNull(agent.pendingConfirmation())
            assertNull(agent.expire("u1"))
            assertEquals(0, tool.executions.size)
        }
    }

    @Test
    fun dropWaitingRemovesPendingWithoutExecution() {
        runBlocking {
            val tool = FakeTool(ToolSpec("call.dial", ArgsSchema.EMPTY, { _, _ -> 2 }))
            val agent = agentWith(tool)

            agent.handle(Utterance.Command(intent("call.dial")))
            val dropped = agent.dropWaiting()

            assertNotNull(dropped.confirmation)
            assertNull(agent.pendingConfirmation())
            assertNull(agent.expire("u1"))
            assertEquals(0, tool.executions.size)
        }
    }
}
