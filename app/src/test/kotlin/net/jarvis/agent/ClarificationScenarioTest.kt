package net.jarvis.agent

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.AgentReply
import net.jarvis.agent.core.ConfirmMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Уточнение — продолжение команды: короткая фраза дополняет начатое, а не начинает новое. */
class ClarificationScenarioTest {

    @Test
    fun alarmInOneMinuteIsCreatedRightAway() {
        val harness = Harness()

        val reply = harness.say("Поставь будильник через минуту")

        assertTrue("ожидалось выполнение, получено: " + reply, reply is AgentReply.Done)
        val alarms = runBlocking { harness.store.alarms() }
        assertEquals(1, alarms.size)
        assertEquals(9, alarms[0].hour)
        assertEquals(1, alarms[0].minute)
    }

    @Test
    fun clarificationAnswerContinuesTheCommand() {
        val harness = Harness()

        val ask = harness.say("Поставь будильник")
        assertTrue(ask is AgentReply.AskAgain)
        assertEquals("На какое время поставить будильник?", (ask as AgentReply.AskAgain).message)

        val reply = harness.say("через минуту")

        assertTrue("ожидалось выполнение, получено: " + reply, reply is AgentReply.Done)
        val alarms = runBlocking { harness.store.alarms() }
        assertEquals(1, alarms.size)
        assertEquals(9, alarms[0].hour)
        assertEquals(1, alarms[0].minute)
    }

    @Test
    fun reminderIsCompletedInTwoSteps() {
        val harness = Harness()

        assertTrue(harness.say("Напомни") is AgentReply.AskAgain)

        val second = harness.say("завтра в 10")
        assertTrue("ожидалось уточнение текста, получено: " + second, second is AgentReply.AskAgain)
        assertEquals("О чём напомнить?", (second as AgentReply.AskAgain).message)

        val third = harness.say("позвонить маме")
        assertTrue("ожидалось выполнение, получено: " + third, third is AgentReply.Done)

        val reminders = runBlocking { harness.store.reminders() }
        assertEquals(1, reminders.size)
        assertEquals("позвонить маме", reminders[0].text)
    }

    @Test
    fun callAnswerAsksConfirmationOfLevelTwo() {
        val harness = Harness()

        assertTrue(harness.say("Позвони") is AgentReply.AskAgain)
        val reply = harness.say("маме")

        assertTrue("ожидалось подтверждение, получено: " + reply, reply is AgentReply.AskConfirmation)
        assertEquals(2, (reply as AgentReply.AskConfirmation).level)
        assertEquals(ConfirmMode.COUNTDOWN, reply.mode)
    }

    @Test
    fun timePhraseIsNotAContact() {
        val harness = Harness()

        assertTrue(harness.say("Позвони") is AgentReply.AskAgain)
        val reply = harness.say("в 7:40")

        assertTrue("ожидался переспрос, получено: " + reply, reply is AgentReply.AskAgain)
        assertEquals("Кому позвонить?", (reply as AgentReply.AskAgain).message)
        assertNotNull(harness.agent.pendingClarification())
        assertTrue(harness.dialer.calls.isEmpty())
    }

    @Test
    fun newCommandDropsClarification() {
        val harness = Harness()

        assertTrue(harness.say("Поставь будильник") is AgentReply.AskAgain)
        val reply = harness.say("Покажи будильники")

        assertTrue("ожидалось выполнение, получено: " + reply, reply is AgentReply.Done)
        assertNull(harness.agent.pendingClarification())
        val alarms = runBlocking { harness.store.alarms() }
        assertTrue(alarms.isEmpty())
    }

    @Test
    fun cancelDropsClarification() {
        val harness = Harness()

        assertTrue(harness.say("Поставь будильник") is AgentReply.AskAgain)
        val reply = harness.say("Отмена")

        assertTrue("ожидалось выполнение отмены, получено: " + reply, reply is AgentReply.Done)
        assertNull(harness.agent.pendingClarification())
        val alarms = runBlocking { harness.store.alarms() }
        assertTrue(alarms.isEmpty())
    }

    @Test
    fun timeoutForgetsClarification() {
        val harness = Harness()

        assertTrue(harness.say("Поставь будильник") is AgentReply.AskAgain)
        harness.clock.advance(61_000L)
        val reply = harness.say("через минуту")

        assertTrue("ожидалась отмена по таймауту, получено: " + reply, reply is AgentReply.Cancelled)
        assertTrue((reply as AgentReply.Cancelled).message.contains("Ничего не делаю"))
        assertNull(harness.agent.pendingClarification())
        val alarms = runBlocking { harness.store.alarms() }
        assertTrue(alarms.isEmpty())
    }

    @Test
    fun clarificationDoesNotStartWhileConfirmationPending() {
        val harness = Harness()

        val first = harness.say("Удали заметку")
        assertTrue("ожидалось подтверждение, получено: " + first, first is AgentReply.AskConfirmation)

        val second = harness.say("Поставь будильник")

        assertTrue(second is AgentReply.AskAgain)
        assertNull(harness.agent.pendingClarification())
    }

    @Test
    fun appAgentWiringRemembersClarification() {
        val harness = Harness()

        val ask = harness.say("Поставь будильник")
        assertTrue("ожидалось уточнение, получено: " + ask, ask is AgentReply.AskAgain)
        assertNotNull(harness.agent.pendingClarification())

        val reply = harness.say("через минуту")

        assertTrue("Harness собирает агента через buildAppAgent, как JarvisApp: " + reply, reply is AgentReply.Done)
        assertNull(harness.agent.pendingClarification())
    }
}
