package net.jarvis.agent.core

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.tools.AgentCancelTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class LevelTool(private val level: Int) : Tool {

    override val spec = ToolSpec(
        id = "test.level",
        args = ArgsSchema.EMPTY,
        level = { _, _ -> level },
        title = "тестовое действие",
    )

    override fun describe(args: Args): String = "тестовое действие"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult =
        ToolResult(ok = true, message = "сделано")

    override suspend fun verify(args: Args): Boolean = true
}

private fun intent() = Intent("test.level", Args.EMPTY, 0.9, "u1")

/**
 * Строгий режим — настройка, которую владелец переключает на экране настроек.
 * Гейт держит одну конфигурацию, поэтому режим меняется на лету (ADR-021).
 */
class GateStrictModeTest {

    @Test
    fun levelOneAsksConfirmationInStrictMode() = runBlocking {
        val registry = ToolRegistry()
        registry.register(LevelTool(1))
        val config = GateConfig()
        val gate = Gate(registry, config)

        assertTrue(gate.decide(intent(), DeviceState()) is GateDecision.Act)

        config.strict = true
        val decision = gate.decide(intent(), DeviceState())
        assertTrue(decision is GateDecision.Confirm)
        assertEquals(2, (decision as GateDecision.Confirm).request.level)
        assertEquals(ConfirmMode.COUNTDOWN, decision.request.mode)
    }

    @Test
    fun strictModeCanBeSwitchedOff() = runBlocking {
        val registry = ToolRegistry()
        registry.register(LevelTool(1))
        val config = GateConfig(strict = true)
        val gate = Gate(registry, config)

        assertTrue(gate.decide(intent(), DeviceState()) is GateDecision.Confirm)

        config.strict = false
        assertTrue(gate.decide(intent(), DeviceState()) is GateDecision.Act)
    }

    @Test
    fun readingStaysWithoutConfirmation() = runBlocking {
        val registry = ToolRegistry()
        registry.register(LevelTool(0))
        val gate = Gate(registry, GateConfig(strict = true))

        val decision = gate.decide(intent(), DeviceState())

        assertTrue(decision is GateDecision.Act)
        assertEquals(0, (decision as GateDecision.Act).level)
    }

    @Test
    fun levelThreeKeepsYesConfirmation() = runBlocking {
        val registry = ToolRegistry()
        registry.register(LevelTool(3))
        val gate = Gate(registry, GateConfig(strict = true))

        val decision = gate.decide(intent(), DeviceState())

        assertTrue(decision is GateDecision.Confirm)
        assertEquals(3, (decision as GateDecision.Confirm).request.level)
        assertEquals(ConfirmMode.YES, decision.request.mode)
    }

    @Test
    fun cancelDoesNotAskConfirmationInStrictMode() = runBlocking {
        val registry = ToolRegistry()
        registry.register(AgentCancelTool(FakeCancelHandler()))
        val gate = Gate(registry, GateConfig(strict = true))

        val decision = gate.decide(Intent("agent.cancel", Args.EMPTY, 0.9, "u1"), DeviceState())

        assertTrue(decision is GateDecision.Act)
        assertEquals(1, (decision as GateDecision.Act).level)
    }
}
