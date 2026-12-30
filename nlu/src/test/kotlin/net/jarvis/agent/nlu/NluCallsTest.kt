package net.jarvis.agent.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Входящий звонок: фраза и есть подтверждение, разбор без модели. */
class NluCallsTest {

    private val nlu = Nlu()

    private fun command(text: String): ParsedCommand {
        val result = nlu.parse(text)
        assertTrue("Ожидалась команда, получено: " + result, result is ParseResult.Command)
        return (result as ParseResult.Command).command
    }

    @Test
    fun answerPhrasesMapToCallAnswer() {
        listOf("ответь на звонок", "ответь на звонок пожалуйста", "прими звонок", "возьми трубку").forEach {
            assertEquals(it, "call.answer", command(it).toolId)
        }
    }

    @Test
    fun rejectPhrasesMapToCallReject() {
        listOf("сбрось звонок", "отклони звонок", "отбей звонок").forEach {
            assertEquals(it, "call.reject", command(it).toolId)
        }
    }

    @Test
    fun incomingCallCommandsCarryNoSlots() {
        assertTrue(command("ответь на звонок").slots.isEmpty())
        assertTrue(command("сбрось звонок").slots.isEmpty())
    }

    @Test
    fun dialStillWorksAfterIncomingCallRules() {
        val parsed = command("позвони маме")
        assertEquals("call.dial", parsed.toolId)
        assertEquals("мама", (parsed.slots["nameKey"] as Slot.Text).value)
    }

    @Test
    fun cancelWordsStillWin() {
        assertEquals("agent.cancel", command("отмена").toolId)
        assertEquals("agent.cancel", command("стоп").toolId)
    }
}
