package net.jarvis.agent

import net.jarvis.agent.debug.DebugActions
import net.jarvis.agent.debug.DebugEntry
import net.jarvis.agent.debug.DebugExtras
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Отладочный вход фразой: какие команды контроллера вызывает разбор extras
 * и что происходит в release-сборке, где вход выключен.
 */
class DebugEntryTest {

    private class FakeActions : DebugActions {
        val calls = mutableListOf<String>()

        override fun submit(phrase: String) {
            calls += "submit:" + phrase
        }

        override fun answerYes() {
            calls += "yes"
        }

        override fun answerNo() {
            calls += "no"
        }

        override fun stopVoice() {
            calls += "stopVoice"
        }

        override fun undo() {
            calls += "undo"
        }
    }

    private fun handle(
        enabled: Boolean = true,
        phrase: String? = null,
        answer: String? = null,
        cancel: String? = null,
    ): Pair<Int, List<String>> {
        val actions = FakeActions()
        val done = DebugEntry.handle(enabled, DebugExtras(phrase, answer, cancel), actions)
        return done to actions.calls
    }

    @Test
    fun extrasNamesAreStable() {
        assertEquals("jarvis_phrase", DebugEntry.EXTRA_PHRASE)
        assertEquals("jarvis_answer", DebugEntry.EXTRA_ANSWER)
        assertEquals("jarvis_cancel", DebugEntry.EXTRA_CANCEL)
    }

    @Test
    fun phraseGoesToController() {
        val (done, calls) = handle(phrase = "Поставь будильник на 8:25")

        assertEquals(1, done)
        assertEquals(listOf("submit:Поставь будильник на 8:25"), calls)
    }

    @Test
    fun phraseIsTrimmedAndEmptyIsIgnored() {
        assertEquals(listOf("submit:Таймер на 15 минут"), handle(phrase = "  Таймер на 15 минут  ").second)
        assertEquals(0, handle(phrase = "   ").first)
        assertEquals(emptyList<String>(), handle(phrase = "").second)
    }

    @Test
    fun answerYesAndNo() {
        assertEquals(listOf("yes"), handle(answer = "yes").second)
        assertEquals(listOf("no"), handle(answer = "no").second)
        assertEquals(listOf("yes"), handle(answer = " YES ").second)
        assertEquals(listOf("no"), handle(answer = "Нет").second)
    }

    @Test
    fun unknownAnswerIsIgnored() {
        val (done, calls) = handle(answer = "maybe")

        assertEquals(0, done)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun cancelStopsVoiceByDefault() {
        assertEquals(listOf("stopVoice"), handle(cancel = "voice").second)
        assertEquals(listOf("stopVoice"), handle(cancel = "true").second)
    }

    @Test
    fun cancelUndoReversesLastAction() {
        assertEquals(listOf("undo"), handle(cancel = "undo").second)
        assertEquals(listOf("undo"), handle(cancel = "Отмена").second)
    }

    @Test
    fun allExtrasApplyInFixedOrder() {
        val (done, calls) = handle(
            phrase = "Запиши заметку: купить хлеб",
            answer = "yes",
            cancel = "voice",
        )

        assertEquals(3, done)
        assertEquals(listOf("stopVoice", "yes", "submit:Запиши заметку: купить хлеб"), calls)
    }

    @Test
    fun releaseBuildIgnoresExtras() {
        val (done, calls) = handle(
            enabled = false,
            phrase = "Поставь будильник на 8:25",
            answer = "yes",
            cancel = "undo",
        )

        assertEquals(0, done)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun emptyExtrasDoNothing() {
        val (done, calls) = handle()

        assertEquals(0, done)
        assertTrue(calls.isEmpty())
    }
}