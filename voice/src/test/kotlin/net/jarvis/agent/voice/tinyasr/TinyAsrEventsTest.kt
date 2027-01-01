package net.jarvis.agent.voice.tinyasr

import net.jarvis.agent.voice.SttEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Блок 18, пункт 2: события tinyasr и накопление текста сессии. */
class TinyAsrEventsTest {

    @Test
    fun joinsWordsWithSpacesUnlessJoined() {
        val plain = listOf(TinyAsrWord("Привет"), TinyAsrWord(","), TinyAsrWord("Джарвис"))
        val glued = listOf(TinyAsrWord("Привет"), TinyAsrWord(",", join = true), TinyAsrWord("Джарвис"))

        assertEquals("Привет , Джарвис", TinyAsrEvents.join(plain))
        assertEquals("Привет, Джарвис", TinyAsrEvents.join(glued))
    }

    @Test
    fun parsesCommitPartialReplaceAndEndOfTurn() {
        val json = """
            [
              {"type":"commit","words":[{"text":"Привет","start":0.1,"end":0.5}]},
              {"type":"partial","open":[{"text":"как"}],"tail":[{"text":"дела"}]},
              {"type":"eou","at":1.2,"p":0.9},
              {"type":"replace","words":[{"text":"Привет"},{"text":"мир"}]},
              {"type":"unknown-event"}
            ]
        """.trimIndent()

        val events = TinyAsrEvents.parse(json)

        assertEquals(5, events.size)
        assertTrue(events[0] is TinyAsrEvent.Commit)
        assertTrue(events[1] is TinyAsrEvent.Partial)
        val eou = events[2] as TinyAsrEvent.EndOfTurn
        assertEquals(1.2, eou.at, 0.001)
        assertEquals(0.9, eou.probability, 0.001)
        assertTrue(events[3] is TinyAsrEvent.Replace)
        assertEquals("unknown-event", (events[4] as TinyAsrEvent.Unknown).type)
    }

    @Test
    fun brokenJsonGivesNoEvents() {
        assertTrue(TinyAsrEvents.parse("").isEmpty())
        assertTrue(TinyAsrEvents.parse("[{").isEmpty())
    }

    @Test
    fun transcriptAccumulatesAndReplaces() {
        val transcript = TinyAsrTranscript()
        val out = mutableListOf<SttEvent>()

        out += transcript.accept(TinyAsrEvents.parse("""[{"type":"commit","words":[{"text":"Привет"}]}]"""))
        assertEquals("Привет", transcript.text)

        out += transcript.accept(
            TinyAsrEvents.parse("""[{"type":"partial","open":[],"tail":[{"text":"мир"}]}]"""),
        )
        assertEquals("Привет мир", transcript.text)

        out += transcript.accept(
            TinyAsrEvents.parse("""[{"type":"replace","words":[{"text":"Привет"},{"text":"","join":true}]}]"""),
        )
        assertEquals("Привет", transcript.text)
        assertEquals("Привет", transcript.committedText)
        assertTrue(out.all { it is SttEvent.Partial })
    }

    @Test
    fun finishReportsPhraseOrSilence() {
        val silent = TinyAsrTranscript()
        assertEquals(SttEvent.NoMatch, silent.finish())

        val spoken = TinyAsrTranscript()
        spoken.accept(TinyAsrEvents.parse("""[{"type":"commit","words":[{"text":"Сколько"}]}]"""))

        val final = spoken.finish() as SttEvent.Final
        assertEquals("Сколько", final.text)
        assertEquals(1.0, final.confidence, 0.0001)
    }
}
