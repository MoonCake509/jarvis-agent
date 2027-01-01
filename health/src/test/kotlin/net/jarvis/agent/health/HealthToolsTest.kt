package net.jarvis.agent.health

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** Блок 18, пункт 6: инструменты здоровья на двойнике источника. */
class HealthToolsTest {

    private class FakeSource(
        private val statusValue: HealthStatus = HealthStatus.READY,
        private val steps: HealthResult<Long> = HealthResult.Ok(8432L),
        private val calories: HealthResult<Double> = HealthResult.Ok(1850.0),
        private val sleep: HealthResult<SleepNight> = HealthResult.Ok(SleepNight(0L, 3_600_000L)),
        private val pulse: HealthResult<HeartRateSummary> = HealthResult.Ok(HeartRateSummary(72, 58, 110, 24)),
    ) : HealthSource {

        override suspend fun status(): HealthStatus = statusValue

        override suspend fun stepsToday(): HealthResult<Long> = steps

        override suspend fun caloriesToday(): HealthResult<Double> = calories

        override suspend fun lastSleep(): HealthResult<SleepNight> = sleep

        override suspend fun heartRateToday(): HealthResult<HeartRateSummary> = pulse
    }

    private val zone = ZoneId.of("Europe/Moscow")

    @Test
    fun stepsToolReadsData() = runBlocking {
        val tool = HealthStepsTool(FakeSource())

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("8432"))
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun withoutHealthConnectToolsRefuseHonestly() = runBlocking {
        val tool = HealthStepsTool(
            FakeSource(statusValue = HealthStatus.NOT_INSTALLED, steps = HealthResult.Unavailable),
        )

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("not_available", result.failure)
        assertTrue(result.message.contains("Health Connect"))
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun withoutPermissionToolsRefuseHonestly() = runBlocking {
        val tool = HealthSleepTool(
            FakeSource(sleep = HealthResult.NotPermitted("android.permission.health.READ_SLEEP")),
            zone,
        )

        val result = tool.execute(Args.EMPTY, "u2")

        assertFalse(result.ok)
        assertEquals("not_permitted", result.failure)
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun failureIsReportedWithReason() = runBlocking {
        val tool = HealthCaloriesTool(FakeSource(calories = HealthResult.Failed("нет данных")))

        val result = tool.execute(Args.EMPTY, "u3")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("нет данных"))
    }

    @Test
    fun missingSleepIsReportedAsFailure() = runBlocking {
        val tool = HealthSleepTool(
            FakeSource(sleep = HealthResult.Failed("За последние полтора суток сон не записан.")),
            zone,
        )

        val result = tool.execute(Args.EMPTY, "u4")

        assertFalse(result.ok)
        assertTrue(result.message.contains("сон не записан"))
    }

    @Test
    fun toolsRegisterOnce() {
        val registry = ToolRegistry()

        registerHealth(registry, FakeSource(), zone)

        assertEquals(4, registry.size())
        assertTrue(registry.ids().contains("health.steps_today"))
        assertTrue(registry.ids().contains("health.calories_today"))
        assertTrue(registry.ids().contains("health.sleep_last"))
        assertTrue(registry.ids().contains("health.heart_rate_today"))
    }
}
