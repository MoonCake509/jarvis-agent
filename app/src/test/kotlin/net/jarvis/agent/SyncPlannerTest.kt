package net.jarvis.agent

import net.jarvis.agent.work.SyncDecision
import net.jarvis.agent.work.SyncPlanner
import net.jarvis.agent.work.UpdatePolicy
import org.junit.Assert.assertEquals
import org.junit.Test

/** Фоновая синхронизация: включение, интервал и политика обновления расписания. */
class SyncPlannerTest {

    @Test
    fun disabledCancelsWork() {
        assertEquals(SyncDecision.Cancel, SyncPlanner.decide(false, 30, 30))
    }

    @Test
    fun disabledIgnoresInterval() {
        assertEquals(SyncDecision.Cancel, SyncPlanner.decide(false, 9999, 15))
    }

    @Test
    fun firstRunUpdatesSchedule() {
        val decision = SyncPlanner.decide(true, 30, null) as SyncDecision.Enqueue

        assertEquals(30, decision.intervalMinutes)
        assertEquals(UpdatePolicy.UPDATE, decision.policy)
    }

    @Test
    fun sameIntervalKeepsSchedule() {
        val decision = SyncPlanner.decide(true, 30, 30) as SyncDecision.Enqueue

        assertEquals(30, decision.intervalMinutes)
        assertEquals(UpdatePolicy.KEEP, decision.policy)
    }

    @Test
    fun changedIntervalUpdatesSchedule() {
        val decision = SyncPlanner.decide(true, 60, 30) as SyncDecision.Enqueue

        assertEquals(60, decision.intervalMinutes)
        assertEquals(UpdatePolicy.UPDATE, decision.policy)
    }

    @Test
    fun intervalBelowMinimumIsRaised() {
        val decision = SyncPlanner.decide(true, 5, null) as SyncDecision.Enqueue

        assertEquals(15, decision.intervalMinutes)
    }

    @Test
    fun intervalAboveMaximumIsLowered() {
        val decision = SyncPlanner.decide(true, 1000, null) as SyncDecision.Enqueue

        assertEquals(360, decision.intervalMinutes)
    }

    @Test
    fun reEnabledAfterCancelUpdatesSchedule() {
        val decision = SyncPlanner.decide(true, 30, null) as SyncDecision.Enqueue

        assertEquals(UpdatePolicy.UPDATE, decision.policy)
    }
}
