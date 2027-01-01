package net.jarvis.agent.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** Блок 18, пункт 6: тексты ответов о здоровье. */
class HealthSummaryTest {

    private val zone = ZoneId.of("Europe/Moscow")

    @Test
    fun stepsAndCaloriesAreReported() {
        assertEquals("За сегодня шагов: 8432.", HealthSummary.stepsText(8432L))
        assertEquals("За сегодня сожжено 1850 ккал.", HealthSummary.caloriesText(1849.6))
    }

    @Test
    fun sleepShowsDurationAndClock() {
        val start = 1_700_000_000_000L
        val night = SleepNight(startMillis = start, endMillis = start + 7 * 3_600_000L + 55 * 60_000L)

        val text = HealthSummary.sleepText(night, zone)

        assertTrue(text.contains("7 ч 55 мин"))
        assertTrue(text.contains(" с "))
        assertTrue(text.contains(" до "))
    }

    @Test
    fun durationFormatsHoursAndMinutes() {
        assertEquals("45 мин", HealthSummary.durationText(45 * 60_000L))
        assertEquals("8 ч", HealthSummary.durationText(8 * 3_600_000L))
        assertEquals("7 ч 5 мин", HealthSummary.durationText(7 * 3_600_000L + 5 * 60_000L))
        assertEquals("0 мин", HealthSummary.durationText(-5L))
    }

    @Test
    fun heartRateShowsAverageAndRange() {
        val text = HealthSummary.heartRateText(HeartRateSummary(average = 72, min = 58, max = 110, samples = 24))

        assertTrue(text.contains("72"))
        assertTrue(text.contains("58"))
        assertTrue(text.contains("110"))
        assertTrue(text.contains("24"))
    }

    @Test
    fun statusIsHonest() {
        assertTrue(HealthSummary.statusText(HealthStatus.NOT_INSTALLED).contains("не установлен"))
        assertTrue(HealthSummary.statusText(HealthStatus.NO_PERMISSIONS).contains("разрешения"))
        assertTrue(HealthSummary.statusText(HealthStatus.UPDATE_REQUIRED).contains("обновить"))
        assertTrue(HealthSummary.statusText(HealthStatus.READY).contains("подключён"))
    }
}
