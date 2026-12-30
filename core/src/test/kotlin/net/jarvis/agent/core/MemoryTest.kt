package net.jarvis.agent.core

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.tools.AgentMemory
import net.jarvis.agent.core.tools.AgentMemoryTool
import net.jarvis.agent.core.tools.MemoryFact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** «Покажи, что ты обо мне знаешь»: агент перечисляет только то, что хранит. */
class MemoryTest {

    private class FakeMemory(
        private val facts: List<MemoryFact> = emptyList(),
        private val failure: Exception? = null,
    ) : AgentMemory {

        var calls = 0

        override suspend fun facts(): List<MemoryFact> {
            calls++
            failure?.let { throw it }
            return facts
        }
    }

    private fun fact(source: String, text: String) = MemoryFact(source, text)

    @Test
    fun memoryListsFactsWithSources() = runBlocking {
        val tool = AgentMemoryTool(
            FakeMemory(
                listOf(
                    fact("Журнал", "в журнале 12 записей"),
                    fact("Места", "дом — широта 55.75, долгота 37.61"),
                ),
            ),
        )

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Журнал: в журнале 12 записей."))
        assertTrue(result.message.contains("Места: дом — широта 55.75, долгота 37.61."))
        assertEquals("2", result.data["facts"])
    }

    @Test
    fun memorySaysWhenNothingStored() = runBlocking {
        val tool = AgentMemoryTool(FakeMemory())

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("ничего не храню"))
        assertTrue(result.message.contains("Профиль не веду"))
        assertEquals("0", result.data["facts"])
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun memoryAlwaysSaysItKeepsNoProfile() = runBlocking {
        val tool = AgentMemoryTool(FakeMemory(listOf(fact("Журнал", "в журнале 1 запись"))))

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.message.contains("Профиль не веду"))
    }

    @Test
    fun memoryLimitsLongListAndSaysHowManyLeft() = runBlocking {
        val facts = (1..11).map { fact("Источник " + it, "факт " + it) }
        val tool = AgentMemoryTool(FakeMemory(facts))

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.message.contains("Источник 8: факт 8."))
        assertFalse(result.message.contains("Источник 9"))
        assertTrue(result.message.contains("И ещё 3."))
        assertEquals("11", result.data["facts"])
    }

    @Test
    fun memoryIsHonestWhenPortFails() = runBlocking {
        val tool = AgentMemoryTool(FakeMemory(failure = IllegalStateException("база недоступна")))

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("база недоступна"))
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun verifyFailsWithoutExecution() = runBlocking {
        assertFalse(AgentMemoryTool(FakeMemory()).verify(Args.EMPTY))
    }

    @Test
    fun verifyPassesAfterRead() = runBlocking {
        val tool = AgentMemoryTool(FakeMemory(listOf(fact("Журнал", "в журнале 1 запись"))))

        tool.execute(Args.EMPTY, "u1")

        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun memoryReadsPortOnce() = runBlocking {
        val memory = FakeMemory(listOf(fact("Журнал", "в журнале 1 запись")))
        val tool = AgentMemoryTool(memory)

        tool.execute(Args.EMPTY, "u1")

        assertEquals(1, memory.calls)
    }

    @Test
    fun gateActsAtLevelZero() = runBlocking {
        val registry = registryOf(AgentMemoryTool(FakeMemory()))

        val decision = Gate(registry).decide(intent("agent.memory"), DeviceState())

        val act = decision as GateDecision.Act
        assertEquals(0, act.level)
    }

    @Test
    fun gateActsOnLockedScreenAndOffline() = runBlocking {
        val registry = registryOf(AgentMemoryTool(FakeMemory()))

        val decision = Gate(registry).decide(intent("agent.memory"), DeviceState(locked = true, offline = true))

        assertTrue(decision is GateDecision.Act)
    }

    @Test
    fun toolIsLocalAndAllowedWhenLocked() {
        val spec = AgentMemoryTool(FakeMemory()).spec

        assertTrue(spec.offline)
        assertTrue(spec.allowedWhenLocked)
        assertEquals(ToolCategory.SECURITY, spec.category)
        assertEquals("agent.memory", spec.id)
    }
}
