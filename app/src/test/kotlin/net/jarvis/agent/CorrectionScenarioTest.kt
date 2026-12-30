package net.jarvis.agent

import net.jarvis.agent.core.AgentReply
import net.jarvis.agent.core.ConfirmMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** «Исправь: не мама, а Ольга» — правка ожидающего подтверждения через весь путь фразы. */
class CorrectionScenarioTest {

    @Test
    fun correctionReplacesNameAndAsksAgain() {
        val harness = Harness()

        val first = harness.say("Позвони маме")
        assertTrue(first is AgentReply.AskConfirmation)

        val second = harness.say("Исправь: не мама, а Ольга")

        assertTrue("ожидалось новое подтверждение, получено: " + second, second is AgentReply.AskConfirmation)
        val ask = second as AgentReply.AskConfirmation
        assertEquals(ConfirmMode.COUNTDOWN, ask.mode)
        assertTrue("промпт: «" + ask.prompt + "»", ask.prompt.contains("ольга", ignoreCase = true))
        assertTrue(harness.dialer.calls.isEmpty())
    }

    @Test
    fun correctionWithoutPendingConfirmationSaysSo() {
        val harness = Harness()

        val reply = harness.say("Исправь: не мама, а Ольга")

        assertTrue(reply is AgentReply.Nothing)
        assertTrue((reply as AgentReply.Nothing).message.contains("Нечего исправлять"))
    }
}
