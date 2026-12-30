package net.jarvis.agent.tools.server

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.core.ToolCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthToolsTest {

    private val clock = FixedClock(1_767_225_600_000L)
    private val dates = PeriodDates(clock)

    private fun args(vararg pairs: Pair<String, ArgValue>) = Args.of(*pairs)

    @Test
    fun stepsToday() = runBlocking {
        val body = """{"period":{"label":"сегодня"},"total":8421.0,"average":8421.0,"days":[{"date":"2026-12-30","steps":8421}]}"""
        val transport = FakeTransport().on("/api/v1/health/steps", body)
        val result = HealthStepsTool(fakeClient(transport), dates).execute(args("period" to ArgValue.Text("today")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("8421"))
    }

    @Test
    fun stepsPreviousMonthPassesAnchor() = runBlocking {
        val body = """{"period":{"label":"ноябрь"},"total":250000.0,"average":8333.0,"days":[]}"""
        val transport = FakeTransport().on("/api/v1/health/steps", body)
        HealthStepsTool(fakeClient(transport), dates)
            .execute(args("period" to ArgValue.Text("month"), "previous" to ArgValue.Flag(true)), "u1")
        val query = transport.queryOf("/api/v1/health/steps")
        assertTrue(query.contains("period=month"))
        assertTrue(query.contains("date="))
    }

    @Test
    fun sleepToday() = runBlocking {
        val body = """{"period":{"label":"сегодня"},"total":7.5,"average":7.5,"days":[{"date":"2026-12-30","hours":7.5}]}"""
        val transport = FakeTransport().on("/api/v1/health/sleep", body)
        val result = HealthSleepTool(fakeClient(transport), dates).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains(Say.hours(7.5)))
    }

    @Test
    fun pulseWeek() = runBlocking {
        val body = """{"period":{"label":"неделя"},"average":64.0,"min":55,"max":80,"points":[{"date":"2026-12-30","bpm":64}]}"""
        val transport = FakeTransport().on("/api/v1/health/pulse", body)
        val result = HealthPulseTool(fakeClient(transport), dates).execute(args("period" to ArgValue.Text("week")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("64"))
    }

    @Test
    fun pulseWithoutData() = runBlocking {
        val transport = FakeTransport().on("/api/v1/health/pulse", """{"period":{},"average":0.0,"points":[]}""")
        val result = HealthPulseTool(fakeClient(transport), dates).execute(Args.EMPTY, "u1")
        assertTrue(result.message.contains("нет"))
    }

    @Test
    fun caloriesBurned() = runBlocking {
        val body = """{"period":{"label":"сегодня"},"total":540.0,"average":540.0,"days":[{"date":"2026-12-30","kcal":540.0}]}"""
        val transport = FakeTransport().on("/api/v1/health/calories", body)
        val result = HealthCaloriesTool(fakeClient(transport), dates).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("540"))
    }

    @Test
    fun weightProgress() = runBlocking {
        val body = """{"period":{"label":"месяц"},"current":78.0,"start":80.0,"delta":-2.0,"points":[{"date":"2026-12-30","kg":78.0}]}"""
        val transport = FakeTransport().on("/api/v1/health/weight", body)
        val result = HealthWeightTool(fakeClient(transport), dates).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("сбросил"))
    }

    @Test
    fun weightWithoutData() = runBlocking {
        val transport = FakeTransport().on("/api/v1/health/weight", """{"period":{},"points":[]}""")
        val result = HealthWeightTool(fakeClient(transport), dates).execute(Args.EMPTY, "u1")
        assertTrue(result.message.contains("нет"))
    }

    @Test
    fun addEntryWater() = runBlocking {
        val transport = FakeTransport().on("/api/v1/health/entries", """{"id":3}""")
        val result = HealthAddEntryTool(fakeClient(transport), dates)
            .execute(args("kind" to ArgValue.Text("water"), "value" to ArgValue.Number(250L), "unit" to ArgValue.Text("мл")), "u1")
        assertTrue(result.ok)
        assertTrue(transport.lastBody()!!.contains("\"kind\":\"water\""))
        assertTrue(transport.lastBody()!!.contains("250"))
    }

    @Test
    fun addEntryWorkoutKeepsNote() = runBlocking {
        val transport = FakeTransport().on("/api/v1/health/entries", """{"id":4}""")
        val result = HealthAddEntryTool(fakeClient(transport), dates)
            .execute(
                args(
                    "kind" to ArgValue.Text("workout"),
                    "value" to ArgValue.Number(5L),
                    "unit" to ArgValue.Text("км"),
                    "note" to ArgValue.Text("бег"),
                ),
                "u1",
            )
        assertTrue(result.ok)
        assertTrue(transport.lastBody()!!.contains("бег"))
        assertTrue(transport.lastBody()!!.contains("км"))
    }

    @Test
    fun addEntryWeightUsesDefaultUnit() = runBlocking {
        val transport = FakeTransport().on("/api/v1/health/entries", """{"id":5}""")
        val result = HealthAddEntryTool(fakeClient(transport), dates)
            .execute(args("kind" to ArgValue.Text("weight"), "value" to ArgValue.Number(78L)), "u1")
        assertTrue(result.ok)
        assertTrue(transport.lastBody()!!.contains("кг"))
    }

    @Test
    fun addEntryWithoutKind() = runBlocking {
        val transport = FakeTransport()
        val result = HealthAddEntryTool(fakeClient(transport), dates)
            .execute(args("kind" to ArgValue.Text(""), "value" to ArgValue.Number(1L)), "u1")
        assertFalse(result.ok)
        assertEquals("no_kind", result.failure)
    }

    @Test
    fun reminderWaterCreatesLocalReminder() = runBlocking {
        val reminders = FakeReminderPort()
        val result = HealthReminderTool(fakeClient(FakeTransport()), reminders, clock)
            .execute(args("kind" to ArgValue.Text("water")), "u1")
        assertTrue(result.ok)
        assertEquals(1, reminders.created.size)
        assertTrue(reminders.created[0].second.contains("воды"))
        assertEquals(clock.nowMillis() + 3_600_000L, reminders.created[0].first)
    }

    @Test
    fun reminderMedicine() = runBlocking {
        val reminders = FakeReminderPort()
        HealthReminderTool(fakeClient(FakeTransport()), reminders, clock)
            .execute(args("kind" to ArgValue.Text("medicine")), "u1")
        assertTrue(reminders.created[0].second.contains("лекарство"))
    }

    @Test
    fun reminderReportsFailure() = runBlocking {
        val result = HealthReminderTool(fakeClient(FakeTransport()), FakeReminderPort(ok = false), clock)
            .execute(args("kind" to ArgValue.Text("water")), "u1")
        assertFalse(result.ok)
        assertEquals("reminder_failed", result.failure)
    }

    @Test
    fun appointmentNext() = runBlocking {
        val body = """{"items":[{"id":1,"doctor":"терапевт","specialty":"терапия","at":"2027-01-12T10:00","place":"поликлиника №3"}]}"""
        val transport = FakeTransport().on("/api/v1/health/appointments", body)
        val result = HealthAppointmentTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("терапевт"))
        assertTrue(result.message.contains("поликлиника"))
    }

    @Test
    fun appointmentEmpty() = runBlocking {
        val transport = FakeTransport().on("/api/v1/health/appointments", """{"items":[]}""")
        val result = HealthAppointmentTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.message.contains("нет"))
    }

    @Test
    fun mealsBreakfast() = runBlocking {
        val body = """{"items":[{"id":1,"name":"овсянка","kcal":300.0,"date":"2026-12-30","meal_type":"breakfast"}],"total_kcal":300.0}"""
        val transport = FakeTransport().on("/api/v1/health/meals", body)
        val result = HealthMealsTool(fakeClient(transport), dates)
            .execute(args("meal_type" to ArgValue.Text("breakfast")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("овсянка"))
        assertTrue(result.message.contains("300"))
    }

    @Test
    fun mealsEmpty() = runBlocking {
        val transport = FakeTransport().on("/api/v1/health/meals", """{"items":[],"total_kcal":0.0}""")
        val result = HealthMealsTool(fakeClient(transport), dates).execute(Args.EMPTY, "u1")
        assertTrue(result.message.contains("нет"))
    }

    @Test
    fun addMealPostsCalories() = runBlocking {
        val transport = FakeTransport().on("/api/v1/health/meals", """{"id":9}""")
        val result = HealthAddMealTool(fakeClient(transport), dates)
            .execute(args("name" to ArgValue.Text("овсянка"), "kcal" to ArgValue.Number(300L)), "u1")
        assertTrue(result.ok)
        assertTrue(transport.lastBody()!!.contains("овсянка"))
        assertTrue(transport.lastBody()!!.contains("300"))
    }

    @Test
    fun addMealWithoutName() = runBlocking {
        val transport = FakeTransport()
        val result = HealthAddMealTool(fakeClient(transport), dates)
            .execute(args("name" to ArgValue.Text(" "), "kcal" to ArgValue.Number(300L)), "u1")
        assertFalse(result.ok)
        assertEquals("no_name", result.failure)
    }

    @Test
    fun foodEstimateKnown() = runBlocking {
        val transport = FakeTransport().on("/api/v1/health/food-estimate", """{"name":"овсянка","known":true,"kcal":300.0,"note":"оценка по справочнику"}""")
        val result = HealthFoodEstimateTool(fakeClient(transport)).execute(args("name" to ArgValue.Text("овсянка")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("300"))
    }

    @Test
    fun foodEstimateUnknown() = runBlocking {
        val transport = FakeTransport().on("/api/v1/health/food-estimate", """{"name":"суп","known":false}""")
        val result = HealthFoodEstimateTool(fakeClient(transport)).execute(args("name" to ArgValue.Text("суп")), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("справочнике"))
    }

    @Test
    fun showOpensHealthScreen() = runBlocking {
        val body = """{"date":"2026-12-30","steps":8421,"sleep_hours":7.5,"calories":540.0,"water_ml":1250}"""
        val transport = FakeTransport().on("/api/v1/health/summary", body)
        val opener = FakeOpener()
        val result = HealthShowTool(fakeClient(transport), opener).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertEquals(listOf(ScreenOpener.HEALTH), opener.opened)
        assertTrue(result.message.contains("8421"))
    }

    @Test
    fun healthToolsLevelsAndCategory() {
        val client = fakeClient(FakeTransport())
        val read = HealthStepsTool(client, dates)
        val write = HealthAddEntryTool(client, dates)
        val device = DeviceState(locked = false, offline = false)
        assertEquals(0, read.spec.level(Args.EMPTY, device))
        assertEquals(1, write.spec.level(Args.EMPTY, device))
        assertEquals(ToolCategory.HEALTH, read.spec.category)
        assertFalse(read.spec.offline)
    }

    @Test
    fun periodAnchorComputesPreviousMonth() {
        val anchor = PeriodAnchor.anchor("month", true, clock)
        assertTrue(anchor.startsWith("2026-11") || anchor.startsWith("2025-12"))
        assertEquals(PeriodAnchor.today(clock).toString(), PeriodAnchor.anchor("month", false, clock))
    }
}