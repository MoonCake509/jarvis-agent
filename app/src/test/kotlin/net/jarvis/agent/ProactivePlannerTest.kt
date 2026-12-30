package net.jarvis.agent

import net.jarvis.agent.proactive.ProactiveKind
import net.jarvis.agent.proactive.ProactivePlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek

/** Окна проактивных уведомлений: утро, вечер, воскресенье, дневные сигналы. */
class ProactivePlannerTest {

    @Test
    fun morningWindow() {
        assertTrue(ProactiveKind.MORNING in ProactivePlanner.plan(7, DayOfWeek.MONDAY, emptySet()))
        assertTrue(ProactiveKind.MORNING in ProactivePlanner.plan(8, DayOfWeek.MONDAY, emptySet()))
    }

    @Test
    fun morningEndsAtNine() {
        assertFalse(ProactiveKind.MORNING in ProactivePlanner.plan(9, DayOfWeek.MONDAY, emptySet()))
        assertFalse(ProactiveKind.MORNING in ProactivePlanner.plan(6, DayOfWeek.MONDAY, emptySet()))
    }

    @Test
    fun eveningWindow() {
        assertTrue(ProactiveKind.EVENING in ProactivePlanner.plan(21, DayOfWeek.MONDAY, emptySet()))
        assertTrue(ProactiveKind.EVENING in ProactivePlanner.plan(22, DayOfWeek.MONDAY, emptySet()))
        assertFalse(ProactiveKind.EVENING in ProactivePlanner.plan(23, DayOfWeek.MONDAY, emptySet()))
    }

    @Test
    fun weeklyOnlyOnSundayEvening() {
        assertTrue(ProactiveKind.WEEK in ProactivePlanner.plan(19, DayOfWeek.SUNDAY, emptySet()))
        assertFalse(ProactiveKind.WEEK in ProactivePlanner.plan(19, DayOfWeek.MONDAY, emptySet()))
        assertFalse(ProactiveKind.WEEK in ProactivePlanner.plan(12, DayOfWeek.SUNDAY, emptySet()))
    }

    @Test
    fun anomaliesOnlyInDaytime() {
        assertTrue(ProactiveKind.ANOMALIES in ProactivePlanner.plan(12, DayOfWeek.MONDAY, emptySet()))
        assertTrue(ProactiveKind.ANOMALIES in ProactivePlanner.plan(20, DayOfWeek.MONDAY, emptySet()))
        assertFalse(ProactiveKind.ANOMALIES in ProactivePlanner.plan(21, DayOfWeek.MONDAY, emptySet()))
        assertFalse(ProactiveKind.ANOMALIES in ProactivePlanner.plan(3, DayOfWeek.MONDAY, emptySet()))
    }

    @Test
    fun alreadyShownAreSkipped() {
        val plan = ProactivePlanner.plan(7, DayOfWeek.MONDAY, setOf(ProactiveKind.MORNING.id))

        assertFalse(ProactiveKind.MORNING in plan)
    }

    @Test
    fun nightIsEmpty() {
        assertEquals(emptyList<ProactiveKind>(), ProactivePlanner.plan(3, DayOfWeek.MONDAY, emptySet()))
    }

    @Test
    fun morningAndAnomaliesOverlap() {
        val plan = ProactivePlanner.plan(8, DayOfWeek.MONDAY, emptySet())

        assertEquals(listOf(ProactiveKind.MORNING), plan)
    }
}
