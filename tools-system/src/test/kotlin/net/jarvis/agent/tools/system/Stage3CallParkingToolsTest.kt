package net.jarvis.agent.tools.system

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.Gate
import net.jarvis.agent.core.GateDecision
import net.jarvis.agent.core.Intent
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Этап 3: неизвестные звонящие из журнала звонков и «где я припарковался». */
class Stage3CallParkingToolsTest {

    private class FakeCallLogReader(var result: CallLogResult) : CallLogReader {
        var askedLimit = -1

        override suspend fun unknownCallers(limit: Int): CallLogResult {
            askedLimit = limit
            return result
        }
    }

    private class FakeParkingMemory(var result: ParkingResult) : ParkingMemory {
        var asked = 0

        override suspend fun last(): ParkingResult {
            asked++
            return result
        }
    }

    private fun limitArgs(limit: Long): Args = Args.of("limit" to ArgValue.Number(limit))

    private fun intent(toolId: String, args: Args = Args.EMPTY): Intent = Intent(
        toolId = toolId,
        args = args,
        confidence = 1.0,
        utteranceId = "u1",
        phrase = toolId,
    )

    private fun registryOf(vararg tools: Tool): ToolRegistry {
        val registry = ToolRegistry()
        tools.forEach { registry.register(it) }
        return registry
    }

    // --- Неизвестные звонящие ---

    @Test
    fun unknownCallersListsNumbersWithCountAndTime() = runBlocking {
        val reader = FakeCallLogReader(
            CallLogResult.Entries(
                listOf(
                    UnknownCall("+79990001122", 1_700_000_000_000L, 2),
                    UnknownCall("+79990001133", 1_699_000_000_000L, 1),
                ),
            ),
        )
        val tool = UnknownCallersTool(reader)

        val result = tool.execute(limitArgs(3), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("+79990001122"))
        assertTrue(result.message.contains("2 раза"))
        assertTrue(result.message.contains("+79990001133"))
        assertTrue(result.message.contains("1 раз"))
        assertEquals(3, reader.askedLimit)
        assertEquals("2", result.data["count"])
        assertTrue(tool.verify(limitArgs(3)))
    }

    @Test
    fun unknownCallersUsePluralForms() = runBlocking {
        val reader = FakeCallLogReader(
            CallLogResult.Entries(
                listOf(
                    UnknownCall("+70000000001", 3_000L, 1),
                    UnknownCall("+70000000002", 2_000L, 3),
                    UnknownCall("+70000000003", 1_000L, 5),
                ),
            ),
        )
        val tool = UnknownCallersTool(reader)

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("1 раз,"))
        assertTrue(result.message.contains("3 раза,"))
        assertTrue(result.message.contains("5 раз,"))
    }

    @Test
    fun unknownCallersWhenEmptyIsHonest() = runBlocking {
        val tool = UnknownCallersTool(FakeCallLogReader(CallLogResult.Entries(emptyList())))

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals("Неизвестных номеров в журнале нет.", result.message)
        assertEquals("0", result.data["count"])
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun unknownCallersWithoutPermissionIsHonest() = runBlocking {
        val tool = UnknownCallersTool(FakeCallLogReader(CallLogResult.NoPermission))

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("permission:call_log", result.failure)
        assertTrue(result.message.contains("Нет разрешения"))
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun unknownCallersWhenReaderFailsIsHonest() = runBlocking {
        val tool = UnknownCallersTool(FakeCallLogReader(CallLogResult.Failed("журнал занят")))

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("журнал занят"))
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun unknownCallersLimitDefaultsToFiveAndClamps() = runBlocking {
        val reader = FakeCallLogReader(CallLogResult.Entries(emptyList()))
        val tool = UnknownCallersTool(reader)

        tool.execute(Args.EMPTY, "u1")
        assertEquals(5, reader.askedLimit)
        tool.execute(limitArgs(0), "u1")
        assertEquals(1, reader.askedLimit)
        tool.execute(limitArgs(500), "u1")
        assertEquals(20, reader.askedLimit)
    }

    @Test
    fun unknownCallersVerifyFailsBeforeExecution() = runBlocking {
        val tool = UnknownCallersTool(FakeCallLogReader(CallLogResult.Entries(emptyList())))

        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun unknownCallersGateActsAtLevelZero() = runBlocking {
        val tool = UnknownCallersTool(FakeCallLogReader(CallLogResult.Entries(emptyList())))
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(intent("call.unknown_callers", limitArgs(5)), DeviceState())

        assertEquals(0, (decision as GateDecision.Act).level)
        assertEquals(0, tool.spec.level(limitArgs(5), DeviceState()))
        assertTrue(tool.spec.offline)
    }

    @Test
    fun unknownCallersDescribeMentionsUnknownNumbers() {
        val tool = UnknownCallersTool(FakeCallLogReader(CallLogResult.Entries(emptyList())))

        assertTrue(tool.describe(Args.EMPTY).contains("неизвестных номеров"))
    }

    // --- Парковка ---

    @Test
    fun parkingReportsLastKnownSpot() = runBlocking {
        val memory = FakeParkingMemory(
            ParkingResult.Spot(ParkingSpot(55.7558, 37.6173, 1_700_000_000_000L, 12f)),
        )
        val tool = ParkingWhereTool(memory)

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Последняя известная точка"))
        assertTrue(result.message.contains("55,75580"))
        assertTrue(result.message.contains("37,61730"))
        assertTrue(result.message.contains("точность 12 м"))
        assertEquals("55.7558", result.data["latitude"])
        assertEquals("37.6173", result.data["longitude"])
        assertEquals("12.0", result.data["accuracy"])
        assertEquals(1, memory.asked)
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun parkingWithoutAccuracyOmitsIt() = runBlocking {
        val memory = FakeParkingMemory(
            ParkingResult.Spot(ParkingSpot(55.75, 37.61, 1_700_000_000_000L, null)),
        )
        val tool = ParkingWhereTool(memory)

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertFalse(result.message.contains("точность"))
        assertFalse(result.data.containsKey("accuracy"))
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun parkingWhenUnknownIsHonest() = runBlocking {
        val tool = ParkingWhereTool(FakeParkingMemory(ParkingResult.Unknown))

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("unknown", result.failure)
        assertTrue(result.message.contains("Не знаю, где ты припарковался"))
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun parkingWhenMemoryFailsIsHonest() = runBlocking {
        val tool = ParkingWhereTool(FakeParkingMemory(ParkingResult.Failed("нет разрешения на геолокацию")))

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("нет разрешения на геолокацию"))
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun parkingVerifyFailsBeforeExecution() = runBlocking {
        val tool = ParkingWhereTool(
            FakeParkingMemory(ParkingResult.Spot(ParkingSpot(55.75, 37.61, 1_700_000_000_000L, 5f))),
        )

        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun parkingGateActsAtLevelZero() = runBlocking {
        val tool = ParkingWhereTool(FakeParkingMemory(ParkingResult.Unknown))
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(intent("parking.where"), DeviceState())

        assertEquals(0, (decision as GateDecision.Act).level)
        assertEquals(0, tool.spec.level(Args.EMPTY, DeviceState()))
        assertTrue(tool.spec.offline)
    }

    @Test
    fun parkingDescribeMentionsParking() {
        val tool = ParkingWhereTool(FakeParkingMemory(ParkingResult.Unknown))

        assertEquals("где я припарковался", tool.describe(Args.EMPTY))
    }

    // --- Общее ---

    @Test
    fun callAndParkingToolsAreOfflineAndNotAllowedWhenLocked() {
        val tools = registryOf(
            UnknownCallersTool(FakeCallLogReader(CallLogResult.Entries(emptyList()))),
            ParkingWhereTool(FakeParkingMemory(ParkingResult.Unknown)),
        ).all()

        assertEquals(2, tools.size)
        assertTrue(tools.all { it.spec.offline })
        assertTrue(tools.all { !it.spec.allowedWhenLocked })
        assertEquals(setOf("call.unknown_callers", "parking.where"), tools.map { it.spec.id }.toSet())
    }
}
