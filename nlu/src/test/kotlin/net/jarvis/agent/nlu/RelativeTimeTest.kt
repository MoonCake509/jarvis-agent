package net.jarvis.agent.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** Относительное время: «через минуту», «через полчаса», «через два часа». */
class RelativeTimeTest {

    private val nlu = Nlu { LocalDateTime.of(2026, 12, 30, 9, 0) }

    private fun command(phrase: String): ParsedCommand {
        val result = nlu.parse(phrase)
        assertTrue("ожидалась команда, получено: " + result, result is ParseResult.Command)
        return (result as ParseResult.Command).command
    }

    private fun number(c: ParsedCommand, name: String): Long = (c.slots[name] as Slot.Number).value
    private fun text(c: ParsedCommand, name: String): String = (c.slots[name] as Slot.Text).value

    @Test
    fun relativeParserReadsEveryForm() {
        assertEquals(60_000L, RelativeTimeParser.parse("через минуту"))
        assertEquals(5 * 60_000L, RelativeTimeParser.parse("через 5 минут"))
        assertEquals(5 * 60_000L, RelativeTimeParser.parse("через пять минут"))
        assertEquals(20 * 60_000L, RelativeTimeParser.parse("через двадцать минут"))
        assertEquals(30 * 60_000L, RelativeTimeParser.parse("через полчаса"))
        assertEquals(60 * 60_000L, RelativeTimeParser.parse("через час"))
        assertEquals(2 * 3_600_000L, RelativeTimeParser.parse("через два часа"))
        assertEquals(90 * 60_000L, RelativeTimeParser.parse("через полтора часа"))
        assertEquals(30 * 1_000L, RelativeTimeParser.parse("через 30 секунд"))
        assertEquals(90 * 60_000L, RelativeTimeParser.parse("через 1 час 30 минут"))
    }

    @Test
    fun relativeParserRejectsZeroAndNoise() {
        assertNull(RelativeTimeParser.parse("через ноль минут"))
        assertNull(RelativeTimeParser.parse("через"))
        assertNull(RelativeTimeParser.parse("на 15 минут"))
        assertNull(RelativeTimeParser.parse("через несколько минут"))
    }

    @Test
    fun alarmInOneMinute() {
        val c = command("поставь будильник через минуту")
        assertEquals("alarm.create", c.toolId)
        assertEquals(9L, number(c, "hour"))
        assertEquals(1L, number(c, "minute"))
    }

    @Test
    fun alarmInHalfHourAndTwoHours() {
        val half = command("поставь будильник через полчаса")
        assertEquals(9L, number(half, "hour"))
        assertEquals(30L, number(half, "minute"))

        val two = command("поставь будильник через 2 часа")
        assertEquals(11L, number(two, "hour"))
        assertEquals(0L, number(two, "minute"))
    }

    @Test
    fun alarmReadsNumberAsWord() {
        val c = command("поставь будильник через пять минут")
        assertEquals(9L, number(c, "hour"))
        assertEquals(5L, number(c, "minute"))
    }

    @Test
    fun alarmSameDayHasNoDate() {
        val c = command("поставь будильник через минуту")
        assertTrue("дата не нужна: сутки не перешли", !c.slots.containsKey("dateEpochDay"))
    }

    @Test
    fun alarmAcrossMidnightGetsNextDate() {
        val late = Nlu { LocalDateTime.of(2026, 12, 30, 23, 59) }
        val result = late.parse("поставь будильник через 2 минуты")
        assertTrue("ожидалась команда, получено: " + result, result is ParseResult.Command)
        val c = (result as ParseResult.Command).command
        assertEquals(0L, number(c, "hour"))
        assertEquals(1L, number(c, "minute"))
        assertEquals(
            LocalDateTime.of(2026, 12, 31, 0, 0).toLocalDate().toEpochDay(),
            number(c, "dateEpochDay"),
        )
    }

    @Test
    fun timerReadsRelativeAndBareDuration() {
        assertEquals(60_000L, number(command("таймер через минуту"), "durationMillis"))
        assertEquals(60_000L, number(command("таймер на минуту"), "durationMillis"))
        assertEquals(15 * 60_000L, number(command("таймер через 15 минут"), "durationMillis"))
        assertEquals(30 * 1_000L, number(command("таймер через 30 секунд"), "durationMillis"))
    }

    @Test
    fun timerWithZeroDurationAsksAgain() {
        val result = nlu.parse("таймер через ноль минут")
        assertTrue("ожидалось уточнение, получено: " + result, result is ParseResult.NeedsClarification)
    }

    @Test
    fun alarmWithZeroDurationAsksAgain() {
        val result = nlu.parse("поставь будильник через ноль минут")
        assertTrue("ожидалось уточнение, получено: " + result, result is ParseResult.NeedsClarification)
    }

    @Test
    fun reminderReadsRelativeTimeAndText() {
        val c = command("напомни через 10 минут позвонить маме")
        val expected = LocalDateTime.of(2026, 12, 30, 9, 10)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        assertEquals(expected, number(c, "triggerAtMillis"))
        assertEquals("позвонить маме", text(c, "text"))
    }

    @Test
    fun reminderWithoutTextKeepsTemplate() {
        val result = nlu.parse("напомни через минуту")
        assertTrue("ожидалось уточнение, получено: " + result, result is ParseResult.NeedsClarification)
        val clarification = result as ParseResult.NeedsClarification
        assertEquals(listOf("текст"), clarification.missing)
        assertEquals("reminder.create", clarification.toolId)
        assertTrue(clarification.slots.containsKey("triggerAtMillis"))
    }

    @Test
    fun absoluteTimeStillWins() {
        val c = command("поставь будильник на 7:40")
        assertEquals(7L, number(c, "hour"))
        assertEquals(40L, number(c, "minute"))
    }

    @Test
    fun alarmWithoutTimeKeepsTemplate() {
        val result = nlu.parse("поставь будильник по будням")
        assertTrue(result is ParseResult.NeedsClarification)
        val clarification = result as ParseResult.NeedsClarification
        assertEquals("alarm.create", clarification.toolId)
        assertEquals(listOf("время"), clarification.missing)
        assertEquals(31L, (clarification.slots["daysMask"] as Slot.Number).value)
    }
}