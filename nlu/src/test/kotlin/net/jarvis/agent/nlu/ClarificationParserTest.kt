package net.jarvis.agent.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** Доразбор короткой фразы-ответа на уточнение. */
class ClarificationParserTest {

    private val now = LocalDateTime.of(2026, 12, 30, 9, 0)

    private fun text(slots: Map<String, Slot>, name: String): String = (slots[name] as Slot.Text).value
    private fun number(slots: Map<String, Slot>, name: String): Long = (slots[name] as Slot.Number).value

    @Test
    fun fillsAlarmTimeFromRelativePhrase() {
        val fill = ClarificationParser.fill("alarm.create", emptyMap(), listOf("время"), "через минуту", now)!!
        assertEquals(9L, number(fill.slots, "hour"))
        assertEquals(1L, number(fill.slots, "minute"))
        assertTrue(fill.remaining.isEmpty())
    }

    @Test
    fun fillsAlarmTimeFromAbsolutePhrase() {
        val fill = ClarificationParser.fill("alarm.create", emptyMap(), listOf("время"), "в 7:40", now)!!
        assertEquals(7L, number(fill.slots, "hour"))
        assertEquals(40L, number(fill.slots, "minute"))
    }

    @Test
    fun fillsTimerDuration() {
        val fill = ClarificationParser.fill("timer.create", emptyMap(), listOf("длительность"), "на 15 минут", now)!!
        assertEquals(15 * 60_000L, number(fill.slots, "durationMillis"))
        assertTrue(fill.remaining.isEmpty())
    }

    @Test
    fun fillsReminderTextAndKeepsInfinitive() {
        val fill = ClarificationParser.fill("reminder.create", emptyMap(), listOf("текст"), "позвонить маме", now)!!
        assertEquals("позвонить маме", text(fill.slots, "text"))
        assertTrue(fill.remaining.isEmpty())
    }

    @Test
    fun fillsTimeAndAsksOnlyAboutText() {
        val fill = ClarificationParser.fill("reminder.create", emptyMap(), listOf("время", "текст"), "завтра в 10", now)!!
        val expected = LocalDateTime.of(2026, 12, 31, 10, 0)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        assertEquals(expected, number(fill.slots, "triggerAtMillis"))
        assertEquals(listOf("текст"), fill.remaining)
        assertEquals("О чём напомнить?", fill.question)
    }

    @Test
    fun fillsTimeAndTextFromOnePhrase() {
        val fill = ClarificationParser.fill(
            "reminder.create",
            emptyMap(),
            listOf("время", "текст"),
            "завтра в 10 позвонить маме",
            now,
        )!!
        assertEquals("позвонить маме", text(fill.slots, "text"))
        assertTrue(fill.remaining.isEmpty())
    }

    @Test
    fun fillsContactWithCanonicalKey() {
        val fill = ClarificationParser.fill("call.dial", emptyMap(), listOf("контакт"), "маме", now)!!
        assertEquals("маме", text(fill.slots, "name"))
        assertEquals("мама", text(fill.slots, "nameKey"))
    }

    @Test
    fun timePhraseIsNotAContact() {
        assertNull(ClarificationParser.fill("call.dial", emptyMap(), listOf("контакт"), "в 7:40", now))
    }

    @Test
    fun fillsListName() {
        val fill = ClarificationParser.fill("list.create", emptyMap(), listOf("название"), "покупок", now)!!
        assertEquals("покупки", text(fill.slots, "listName"))
    }

    @Test
    fun keepsKnownSlots() {
        val known = mapOf("text" to Slot.Text("купить хлеб"))
        val fill = ClarificationParser.fill("reminder.create", known, listOf("время"), "завтра в 10", now)!!
        assertEquals("купить хлеб", text(fill.slots, "text"))
        assertTrue(fill.slots.containsKey("triggerAtMillis"))
    }

    @Test
    fun phraseThatFitsNothingIsNull() {
        assertNull(ClarificationParser.fill("alarm.create", emptyMap(), listOf("время"), "маме", now))
    }

    @Test
    fun cleanTextDropsServiceWords() {
        assertEquals("хлеб", ClarificationParser.cleanText("про хлеб"))
        assertEquals("купить хлеб", ClarificationParser.cleanText("что купить хлеб"))
    }
}