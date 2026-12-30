package net.jarvis.agent.tools.local

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.core.ToolResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Точные будильники (ADR-076): без разрешения инструмент отказывает честно,
 * без исключения и без записи в базу; с разрешением ставит срабатывание
 * как раньше.
 */
private class PermissionScheduler(
    private val allowed: Boolean,
    private val outcome: ScheduleResult = ScheduleResult.Scheduled,
) : AlarmScheduler {
    val alarms = mutableListOf<Alarm>()
    val timers = mutableListOf<TimerItem>()
    val reminders = mutableListOf<Reminder>()
    val cancelled = mutableListOf<Long>()

    override fun canScheduleExactAlarms(): Boolean = allowed

    override fun scheduleAlarm(alarm: Alarm): ScheduleResult {
        alarms += alarm
        return outcome
    }

    override fun cancelAlarm(alarmId: Long) { cancelled += alarmId }

    override fun scheduleTimer(timer: TimerItem): ScheduleResult {
        timers += timer
        return outcome
    }

    override fun cancelTimer(timerId: Long) { cancelled += timerId }

    override fun scheduleReminder(reminder: Reminder): ScheduleResult {
        reminders += reminder
        return outcome
    }

    override fun cancelReminder(reminderId: Long) { cancelled += reminderId }
}

class ExactAlarmPermissionTest {

    private val now = LocalDateTime.of(2026, 12, 30, 9, 0)
    private val clock = FixedClock(now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
    private val tomorrowMillis = now.plusDays(1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun alarmArgs(hour: Int = 7, minute: Int = 40): Args = Args.of(
        "hour" to ArgValue.Number(hour.toLong()),
        "minute" to ArgValue.Number(minute.toLong()),
    )

    private fun timerArgs(): Args = Args.of("durationMillis" to ArgValue.Number(15L * 60_000L))

    private fun reminderArgs(): Args = Args.of(
        "triggerAtMillis" to ArgValue.Number(tomorrowMillis),
        "text" to ArgValue.Text("позвонить маме"),
    )

    private fun assertRefusal(result: ToolResult) {
        assertFalse(result.ok)
        assertEquals(EXACT_ALARM_FAILURE, result.failure)
        assertEquals("true", result.data[EXACT_ALARM_NEEDED])
        assertTrue(result.message.contains("точные будильники"))
        assertTrue(result.message.contains("Будильники и напоминания"))
    }

    // --- нет разрешения: честный отказ, без исключения ---

    @Test
    fun alarmCreateWithoutPermissionRefusesHonestly() {
        runBlocking {
            val store = InMemoryLocalStore()
            val scheduler = PermissionScheduler(allowed = false)
            val tool = AlarmCreateTool(store, scheduler, clock)

            val result = tool.execute(alarmArgs(), "u1")

            assertRefusal(result)
            assertTrue(store.alarms().isEmpty())
            assertTrue(scheduler.alarms.isEmpty())
        }
    }

    @Test
    fun timerCreateWithoutPermissionRefusesHonestly() {
        runBlocking {
            val store = InMemoryLocalStore()
            val scheduler = PermissionScheduler(allowed = false)
            val tool = TimerCreateTool(store, scheduler, clock)

            val result = tool.execute(timerArgs(), "u1")

            assertRefusal(result)
            assertTrue(store.timers().isEmpty())
            assertTrue(scheduler.timers.isEmpty())
        }
    }

    @Test
    fun reminderCreateWithoutPermissionRefusesHonestly() {
        runBlocking {
            val store = InMemoryLocalStore()
            val scheduler = PermissionScheduler(allowed = false)
            val tool = ReminderCreateTool(store, scheduler, clock)

            val result = tool.execute(reminderArgs(), "u1")

            assertRefusal(result)
            assertTrue(store.reminders().isEmpty())
            assertTrue(scheduler.reminders.isEmpty())
        }
    }

    @Test
    fun alarmEnableWithoutPermissionKeepsAlarmDisabled() {
        runBlocking {
            val store = InMemoryLocalStore()
            val scheduler = PermissionScheduler(allowed = false)
            val alarm = store.addAlarm(Alarm(hour = 7, minute = 40, enabled = false))
            val tool = AlarmEnableTool(store, scheduler)

            val result = tool.execute(Args.of("ids" to ArgValue.TextList(listOf(alarm.id.toString()))), "u1")

            assertRefusal(result)
            assertFalse(store.alarm(alarm.id)!!.enabled)
            assertTrue(scheduler.alarms.isEmpty())
        }
    }

    @Test
    fun reminderSnoozeWithoutPermissionKeepsTime() {
        runBlocking {
            val store = InMemoryLocalStore()
            val scheduler = PermissionScheduler(allowed = false)
            val reminder = store.addReminder(
                Reminder(triggerAtMillis = tomorrowMillis, text = "позвонить маме", createdAtMillis = 1L),
            )
            val tool = ReminderSnoozeTool(store, scheduler)

            val result = tool.execute(Args.of("minutes" to ArgValue.Number(60L)), "u1")

            assertRefusal(result)
            assertEquals(tomorrowMillis, store.reminder(reminder.id)!!.triggerAtMillis)
        }
    }

    // --- отмена и удаление работают без разрешения ---

    @Test
    fun cancelAndRemoveWorkWithoutPermission() {
        runBlocking {
            val store = InMemoryLocalStore()
            val scheduler = PermissionScheduler(allowed = false)
            val alarm = store.addAlarm(Alarm(hour = 7, minute = 40))
            val timer = store.addTimer(
                TimerItem(durationMillis = 60_000L, startedAtMillis = 0L, endsAtMillis = 60_000L),
            )
            val reminder = store.addReminder(
                Reminder(triggerAtMillis = tomorrowMillis, text = "позвонить маме", createdAtMillis = 1L),
            )

            assertTrue(AlarmDisableTool(store, scheduler, clock).execute(Args.EMPTY, "u1").ok)
            assertFalse(store.alarm(alarm.id)!!.enabled)
            assertTrue(scheduler.cancelled.contains(alarm.id))

            assertTrue(TimerCancelTool(store, scheduler).execute(Args.EMPTY, "u2").ok)
            assertFalse(store.timer(timer.id)!!.active)

            assertTrue(ReminderCancelTool(store, scheduler).execute(Args.EMPTY, "u3").ok)
            assertTrue(store.reminder(reminder.id)!!.done)

            assertTrue(
                AlarmRemoveTool(store, scheduler)
                    .execute(Args.of("id" to ArgValue.Number(alarm.id)), "u4").ok,
            )
            assertTrue(store.alarms().isEmpty())
        }
    }

    // --- разрешение есть: срабатывание создано, проверка проходит ---

    @Test
    fun alarmCreateWithPermissionSchedulesAndVerifies() {
        runBlocking {
            val store = InMemoryLocalStore()
            val scheduler = PermissionScheduler(allowed = true)
            val tool = AlarmCreateTool(store, scheduler, clock)

            val result = tool.execute(alarmArgs(), "u1")

            assertTrue(result.ok)
            assertEquals(1, store.alarms().size)
            assertEquals(1, scheduler.alarms.size)
            assertTrue(tool.verify(alarmArgs()))
        }
    }

    @Test
    fun timerCreateWithPermissionSchedulesAndVerifies() {
        runBlocking {
            val store = InMemoryLocalStore()
            val scheduler = PermissionScheduler(allowed = true)
            val tool = TimerCreateTool(store, scheduler, clock)

            val result = tool.execute(timerArgs(), "u1")

            assertTrue(result.ok)
            assertEquals(1, scheduler.timers.size)
            assertTrue(tool.verify(timerArgs()))
        }
    }

    @Test
    fun reminderCreateWithPermissionSchedulesAndVerifies() {
        runBlocking {
            val store = InMemoryLocalStore()
            val scheduler = PermissionScheduler(allowed = true)
            val tool = ReminderCreateTool(store, scheduler, clock)

            val result = tool.execute(reminderArgs(), "u1")

            assertTrue(result.ok)
            assertEquals(1, scheduler.reminders.size)
            assertTrue(tool.verify(reminderArgs()))
        }
    }

    // --- разрешение отозвали между проверкой и установкой ---

    @Test
    fun alarmCreateRollsBackWhenSchedulerDeniesAfterCheck() {
        runBlocking {
            val store = InMemoryLocalStore()
            val scheduler = PermissionScheduler(allowed = true, outcome = ScheduleResult.NoExactAlarmPermission)
            val tool = AlarmCreateTool(store, scheduler, clock)

            val result = tool.execute(alarmArgs(), "u1")

            assertRefusal(result)
            assertTrue(store.alarms().isEmpty())
        }
    }

    @Test
    fun timerCreateRollsBackWhenSchedulerDeniesAfterCheck() {
        runBlocking {
            val store = InMemoryLocalStore()
            val scheduler = PermissionScheduler(allowed = true, outcome = ScheduleResult.NoExactAlarmPermission)
            val tool = TimerCreateTool(store, scheduler, clock)

            val result = tool.execute(timerArgs(), "u1")

            assertRefusal(result)
            assertTrue(store.timers().none { it.active })
        }
    }

    @Test
    fun reminderCreateRollsBackWhenSchedulerDeniesAfterCheck() {
        runBlocking {
            val store = InMemoryLocalStore()
            val scheduler = PermissionScheduler(allowed = true, outcome = ScheduleResult.NoExactAlarmPermission)
            val tool = ReminderCreateTool(store, scheduler, clock)

            val result = tool.execute(reminderArgs(), "u1")

            assertRefusal(result)
            assertTrue(store.reminders().isEmpty())
        }
    }

    @Test
    fun alarmCreateReportsSchedulerFailure() {
        runBlocking {
            val store = InMemoryLocalStore()
            val scheduler = PermissionScheduler(
                allowed = true,
                outcome = ScheduleResult.Failed("нет доступа к AlarmManager"),
            )
            val tool = AlarmCreateTool(store, scheduler, clock)

            val result = tool.execute(alarmArgs(), "u1")

            assertFalse(result.ok)
            assertEquals("schedule_failed", result.failure)
            assertTrue(result.message.contains("нет доступа к AlarmManager"))
            assertTrue(store.alarms().isEmpty())
        }
    }
}
