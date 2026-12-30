package net.jarvis.agent.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningSessionTest {

    private val phrases = mutableListOf<Pair<String, Double>>()
    private val problems = mutableListOf<String>()
    private val session = ListeningSession(
        onPhrase = { text, confidence -> phrases += text to confidence },
        onProblem = { message -> problems += message },
    )

    @Test
    fun finalPhraseIsPassedWithConfidence() {
        session.accept(SttEvent.Final("поставь будильник на 8:25", 0.91))

        assertEquals(listOf("поставь будильник на 8:25" to 0.91), phrases)
        assertTrue(problems.isEmpty())
    }

    @Test
    fun phraseIsTrimmed() {
        session.accept(SttEvent.Final("  отмена  ", 1.0))

        assertEquals("отмена", phrases.single().first)
    }

    @Test
    fun partialIsKeptForScreenOnly() {
        session.accept(SttEvent.Partial("поставь будильник"))

        assertEquals("поставь будильник", session.partial)
        assertTrue(phrases.isEmpty())
        assertTrue(problems.isEmpty())
    }

    @Test
    fun blankFinalIsAProblemNotAPhrase() {
        session.accept(SttEvent.Final("   ", 0.9))

        assertTrue(phrases.isEmpty())
        assertEquals(listOf(ListeningSession.NO_SPEECH), problems)
    }

    @Test
    fun noMatchAsksToRepeat() {
        session.accept(SttEvent.Partial("что-то"))
        session.accept(SttEvent.NoMatch)

        assertEquals("", session.partial)
        assertEquals(listOf(ListeningSession.NO_SPEECH), problems)
    }

    @Test
    fun errorKeepsReason() {
        session.accept(SttEvent.Error("нет разрешения на микрофон"))

        assertEquals(listOf("Не получилось распознать: нет разрешения на микрофон."), problems)
    }

    @Test
    fun endOfSpeechIsNotAPhrase() {
        session.accept(SttEvent.EndOfSpeech)

        assertTrue(phrases.isEmpty())
        assertTrue(problems.isEmpty())
    }

    @Test
    fun resetClearsPartial() {
        session.accept(SttEvent.Partial("таймер"))
        session.reset()

        assertEquals("", session.partial)
    }

    @Test
    fun finalAfterPartialClearsPartial() {
        session.accept(SttEvent.Partial("таймер на"))
        session.accept(SttEvent.Final("таймер на 15 минут", 0.8))

        assertEquals("", session.partial)
        assertEquals("таймер на 15 минут", phrases.single().first)
    }
}
