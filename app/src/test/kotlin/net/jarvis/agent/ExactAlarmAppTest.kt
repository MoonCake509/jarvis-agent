package net.jarvis.agent

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.AgentReply
import net.jarvis.agent.tools.local.EXACT_ALARM_FAILURE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Точные будильники на уровне приложения (ADR-076): отказ доходит до ответа
 * агента с кодом, по которому экран предлагает выдать разрешение.
 */
class ExactAlarmAppTest {

    @Test
    fun alarmWithoutPermissionFailsWithCode() {
        val harness = Harness()
        harness.scheduler.exactAlarms = false

        val reply = harness.say("Поставь будильник на 8:25")

        assertTrue(reply is AgentReply.Failed)
        val failed = reply as AgentReply.Failed
        assertEquals(EXACT_ALARM_FAILURE, failed.failure)
        assertTrue(failed.message.contains("точные будильники"))
        runBlocking { assertTrue(harness.store.alarms().isEmpty()) }
        assertTrue(harness.scheduler.alarms.isEmpty())
    }

    @Test
    fun timerWithoutPermissionFailsWithCode() {
        val harness = Harness()
        harness.scheduler.exactAlarms = false

        val reply = harness.say("Таймер на 15 минут")

        assertTrue(reply is AgentReply.Failed)
        assertEquals(EXACT_ALARM_FAILURE, (reply as AgentReply.Failed).failure)
        runBlocking { assertTrue(harness.store.timers().none { it.active }) }
    }

    @Test
    fun alarmWithPermissionStillWorks() {
        val harness = Harness()

        val reply = harness.say("Поставь будильник на 8:25")

        assertTrue(reply is AgentReply.Done)
        runBlocking { assertEquals(1, harness.store.alarms().size) }
        assertEquals(1, harness.scheduler.alarms.size)
    }
}
