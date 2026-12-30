package net.jarvis.agent

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.bridge.SummaryProvider
import net.jarvis.agent.tools.local.Alarm
import net.jarvis.agent.tools.local.Note
import net.jarvis.agent.tools.local.Reminder
import net.jarvis.agent.tools.local.TimerItem
import net.jarvis.agent.tools.system.BatteryStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class SummaryTest {

    private val now = LocalDateTime.of(2026, 12, 30, 9, 0)
    private val clock = net.jarvis.agent.core.FixedClock(
        now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
    )
    private val store = net.jarvis.agent.tools.local.InMemoryLocalStore()
    private val battery = FakeBattery(BatteryStatus(64, false))
    private val provider = SummaryProvider(store, battery, clock)

    @Test
    fun emptyDayShowsNothingPlanned() {
        runBlocking {
            val summary = provider.build()

            assertEquals("Ничего не запланировано", summary.title)
            assertEquals(listOf("Заряд 64%"), summary.lines)
            assertEquals(4, summary.details.size)
        }
    }

    @Test
    fun nextAlarmBecomesTitle() {
        runBlocking {
            store.addAlarm(Alarm(hour = 8, minute = 25))

            val summary = provider.build()

            assertEquals("Будильник на 8:25", summary.title)
            assertTrue(summary.details.contains("Будильников: 1"))
        }
    }

    @Test
    fun timerBecomesTitleWithoutAlarms() {
        runBlocking {
            store.addTimer(
                TimerItem(
                    durationMillis = 15 * 60_000L,
                    startedAtMillis = clock.nowMillis(),
                    endsAtMillis = clock.nowMillis() + 15 * 60_000L,
                ),
            )

            val summary = provider.build()

            assertEquals("Таймер на 15 минут", summary.title)
            assertTrue(summary.lines.contains("Таймер на 15 минут"))
        }
    }

    @Test
    fun reminderBecomesTitleAndLine() {
        runBlocking {
            val trigger = now.toLocalDate().plusDays(1).atTime(10, 0)
            store.addReminder(
                Reminder(
                    triggerAtMillis = trigger.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                    text = "позвонить маме",
                ),
            )

            val summary = provider.build()

            assertEquals("Напоминание завтра в 10:00", summary.title)
            assertTrue(summary.lines.contains("Напомнить: позвонить маме"))
        }
    }

    @Test
    fun chargingBatteryIsMentioned() {
        runBlocking {
            battery.status = BatteryStatus(21, true)

            val summary = provider.build()

            assertEquals(listOf("Заряд 21%, заряжается"), summary.lines)
        }
    }

    @Test
    fun countsNotesAndReminders() {
        runBlocking {
            store.addNote(Note(text = "купить хлеб"))
            store.addNote(Note(text = "позвонить в сервис"))

            val summary = provider.build()

            assertTrue(summary.details.contains("Заметок: 2"))
            assertTrue(summary.details.contains("Напоминаний: 0"))
        }
    }
}
