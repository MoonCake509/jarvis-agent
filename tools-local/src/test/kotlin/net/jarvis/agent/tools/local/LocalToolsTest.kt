package net.jarvis.agent.tools.local

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.FixedClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class RecordingScheduler : AlarmScheduler {
    val alarms = mutableListOf<Alarm>()
    val cancelledAlarms = mutableListOf<Long>()
    val timers = mutableListOf<TimerItem>()
    val cancelledTimers = mutableListOf<Long>()
    val reminders = mutableListOf<Reminder>()
    val cancelledReminders = mutableListOf<Long>()

    override fun canScheduleExactAlarms(): Boolean = true

    override fun scheduleAlarm(alarm: Alarm): ScheduleResult {
        alarms += alarm
        return ScheduleResult.Scheduled
    }

    override fun cancelAlarm(alarmId: Long) { cancelledAlarms += alarmId }

    override fun scheduleTimer(timer: TimerItem): ScheduleResult {
        timers += timer
        return ScheduleResult.Scheduled
    }

    override fun cancelTimer(timerId: Long) { cancelledTimers += timerId }

    override fun scheduleReminder(reminder: Reminder): ScheduleResult {
        reminders += reminder
        return ScheduleResult.Scheduled
    }

    override fun cancelReminder(reminderId: Long) { cancelledReminders += reminderId }
}

class LocalToolsTest {

    private val now = LocalDateTime.of(2026, 12, 30, 9, 0)
    private val clock = FixedClock(now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
    private val store = InMemoryLocalStore()
    private val scheduler = RecordingScheduler()
    private val tomorrow: LocalDate = now.toLocalDate().plusDays(1)

    private fun alarmArgs(hour: Int, minute: Int): Args = Args.of(
        "hour" to ArgValue.Number(hour.toLong()),
        "minute" to ArgValue.Number(minute.toLong()),
    )

    @Test
    fun alarmCreateStoresAndSchedules() {
        runBlocking {
            val tool = AlarmCreateTool(store, scheduler, clock)
            val result = tool.execute(alarmArgs(8, 25), "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("8:25"))
            assertEquals(1, store.alarms().size)
            assertEquals(1, scheduler.alarms.size)
            assertTrue(tool.verify(alarmArgs(8, 25)))
            assertNotNull(result.inverse)
            assertEquals("alarm.remove", result.inverse!!.toolId)
        }
    }

    @Test
    fun alarmCreateDoesNotDuplicateSameTime() {
        runBlocking {
            val tool = AlarmCreateTool(store, scheduler, clock)
            tool.execute(alarmArgs(8, 25), "u1")
            val second = tool.execute(alarmArgs(8, 25), "u2")

            assertTrue(second.ok)
            assertTrue(second.message.contains("уже стоит"))
            assertEquals(1, store.alarms().size)
            assertNull(second.inverse)
        }
    }

    @Test
    fun alarmCreateReenablesDisabledAlarm() {
        runBlocking {
            val created = store.addAlarm(Alarm(hour = 8, minute = 25, enabled = false))
            val tool = AlarmCreateTool(store, scheduler, clock)
            val result = tool.execute(alarmArgs(8, 25), "u1")

            assertTrue(result.ok)
            assertTrue(store.alarm(created.id)!!.enabled)
            assertEquals("alarm.disable", result.inverse!!.toolId)
        }
    }

    @Test
    fun alarmEnableInverseDisablesExactlyThoseAlarms() {
        runBlocking {
            val first = store.addAlarm(Alarm(hour = 7, minute = 0, enabled = false))
            val second = store.addAlarm(Alarm(hour = 8, minute = 25, enabled = false))
            // Уже включён: «включи все» его не трогает, обратное действие — тоже.
            val untouched = store.addAlarm(Alarm(hour = 9, minute = 30, enabled = true))
            val enabled = AlarmEnableTool(store, scheduler).execute(Args.of("all" to ArgValue.Flag(true)), "u1")

            assertTrue(enabled.ok)
            val inverse = enabled.inverse!!
            assertEquals("alarm.disable", inverse.toolId)
            val disable = AlarmDisableTool(store, scheduler, clock)
            assertTrue(disable.spec.args.validate(inverse.args).isEmpty())
            assertNull(disable.clarify(inverse.args))

            val disabled = disable.execute(inverse.args, "u2")

            assertTrue(disabled.ok)
            assertTrue(!store.alarm(first.id)!!.enabled)
            assertTrue(!store.alarm(second.id)!!.enabled)
            assertTrue(store.alarm(untouched.id)!!.enabled)
            assertTrue(disable.verify(inverse.args))
        }
    }

    @Test
    fun alarmCreateRejectsImpossibleTime() {
        runBlocking {
            val tool = AlarmCreateTool(store, scheduler, clock)
            val result = tool.execute(alarmArgs(25, 0), "u1")
            assertTrue(!result.ok)
            assertEquals(0, store.alarms().size)
        }
    }

    @Test
    fun alarmListReportsAlarms() {
        runBlocking {
            store.addAlarm(Alarm(hour = 7, minute = 0, enabled = false))
            store.addAlarm(Alarm(hour = 8, minute = 25))
            val result = AlarmListTool(store).execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("7:00 выключен"))
            assertTrue(result.message.contains("8:25 включён"))
        }
    }

    @Test
    fun alarmListWhenEmpty() {
        runBlocking {
            val result = AlarmListTool(store).execute(Args.EMPTY, "u1")
            assertTrue(result.ok)
            assertTrue(result.message.contains("Будильников нет"))
        }
    }

    @Test
    fun alarmDisableTomorrowSkipsRepeatingAlarm() {
        runBlocking {
            val alarm = store.addAlarm(Alarm(hour = 7, minute = 0, daysMask = 127))
            val tool = AlarmDisableTool(store, scheduler, clock)
            val args = Args.of("dayEpochDay" to ArgValue.Number(tomorrow.toEpochDay()))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            val stored = store.alarm(alarm.id)!!
            assertTrue(stored.enabled)
            assertEquals(tomorrow.toEpochDay(), stored.skipEpochDay)
            assertTrue(tool.verify(args))
        }
    }

    @Test
    fun alarmDisableTomorrowDisablesOneOffAlarm() {
        runBlocking {
            val alarm = store.addAlarm(Alarm(hour = 7, minute = 0))
            val tool = AlarmDisableTool(store, scheduler, clock)
            val args = Args.of("dayEpochDay" to ArgValue.Number(tomorrow.toEpochDay()))

            tool.execute(args, "u1")

            assertTrue(!store.alarm(alarm.id)!!.enabled)
            assertTrue(scheduler.cancelledAlarms.contains(alarm.id))
        }
    }

    @Test
    fun alarmDisableAllIsLevelTwo() {
        val tool = AlarmDisableTool(store, scheduler, clock)
        assertEquals(1, tool.spec.level(Args.EMPTY, net.jarvis.agent.core.DeviceState()))
        assertEquals(2, tool.spec.level(Args.of("all" to ArgValue.Flag(true)), net.jarvis.agent.core.DeviceState()))
    }

    @Test
    fun alarmDisableClarifiesWhenSeveralMatch() {
        runBlocking {
            store.addAlarm(Alarm(hour = 7, minute = 0, daysMask = 127))
            store.addAlarm(Alarm(hour = 8, minute = 30, daysMask = 127))
            val tool = AlarmDisableTool(store, scheduler, clock)
            val args = Args.of("dayEpochDay" to ArgValue.Number(tomorrow.toEpochDay()))

            val clarification = tool.clarify(args)

            assertNotNull(clarification)
            assertTrue(clarification!!.question.contains("Какой будильник"))
        }
    }

    @Test
    fun alarmDisableNothingToDisable() {
        runBlocking {
            val tool = AlarmDisableTool(store, scheduler, clock)
            val result = tool.execute(Args.EMPTY, "u1")
            assertTrue(result.ok)
            assertTrue(result.message.contains("нет"))
        }
    }

    @Test
    fun alarmEnableRestoresSkippedAlarm() {
        runBlocking {
            val alarm = store.addAlarm(Alarm(hour = 7, minute = 0, daysMask = 127, skipEpochDay = tomorrow.toEpochDay()))
            val tool = AlarmEnableTool(store, scheduler)

            val result = tool.execute(Args.of("ids" to ArgValue.TextList(listOf(alarm.id.toString()))), "u2")

            assertTrue(result.ok)
            val stored = store.alarm(alarm.id)!!
            assertTrue(stored.enabled)
            assertNull(stored.skipEpochDay)
        }
    }

    @Test
    fun alarmRemoveDeletesAndCancels() {
        runBlocking {
            val alarm = store.addAlarm(Alarm(hour = 7, minute = 0))
            val tool = AlarmRemoveTool(store, scheduler)
            val args = Args.of("id" to ArgValue.Number(alarm.id))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals(0, store.alarms().size)
            assertTrue(scheduler.cancelledAlarms.contains(alarm.id))
            assertTrue(tool.verify(args))
        }
    }

    @Test
    fun alarmRemoveByTimeDeletesOne() {
        runBlocking {
            store.addAlarm(Alarm(hour = 7, minute = 0))
            store.addAlarm(Alarm(hour = 8, minute = 25))
            val tool = AlarmRemoveTool(store, scheduler)
            val args = alarmArgs(8, 25)

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals(1, store.alarms().size)
            assertEquals(7, store.alarms().single().hour)
            assertTrue(tool.verify(args))
        }
    }

    @Test
    fun alarmRemoveAllDeletesEveryAlarm() {
        runBlocking {
            store.addAlarm(Alarm(hour = 7, minute = 0))
            store.addAlarm(Alarm(hour = 8, minute = 25))
            val tool = AlarmRemoveTool(store, scheduler)
            val args = Args.of("all" to ArgValue.Flag(true))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals(0, store.alarms().size)
            assertTrue(tool.verify(args))
        }
    }

    @Test
    fun alarmRemoveWithoutSelectorAsksWhich() {
        runBlocking {
            store.addAlarm(Alarm(hour = 7, minute = 0))
            store.addAlarm(Alarm(hour = 8, minute = 25))
            val tool = AlarmRemoveTool(store, scheduler)

            val clarification = tool.clarify(Args.EMPTY)

            assertNotNull(clarification)
            assertTrue(clarification!!.options.contains("7:00"))
            assertTrue(clarification.options.contains("8:25"))
        }
    }

    @Test
    fun timerCreateSchedules() {
        runBlocking {
            val tool = TimerCreateTool(store, scheduler, clock)
            val args = Args.of("durationMillis" to ArgValue.Number(15L * 60_000L))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("15 минут"))
            assertEquals(1, scheduler.timers.size)
            assertTrue(tool.verify(args))
            assertEquals("timer.cancel", result.inverse!!.toolId)
        }
    }

    @Test
    fun timerCreateRejectsZeroDuration() {
        runBlocking {
            val tool = TimerCreateTool(store, scheduler, clock)
            val result = tool.execute(Args.of("durationMillis" to ArgValue.Number(0L)), "u1")
            assertTrue(!result.ok)
        }
    }

    @Test
    fun timerCreateDoesNotDuplicateRunningTimer() {
        runBlocking {
            val tool = TimerCreateTool(store, scheduler, clock)
            val args = Args.of("durationMillis" to ArgValue.Number(15L * 60_000L))

            tool.execute(args, "u1")
            val second = tool.execute(args, "u2")

            assertTrue(second.ok)
            assertTrue(second.alreadyDone)
            assertTrue(second.message.contains("уже идёт"))
            assertNull(second.inverse)
            assertEquals(1, store.timers().size)
            assertEquals(1, scheduler.timers.size)
        }
    }

    @Test
    fun timerListShowsRunningAndEmpty() {
        runBlocking {
            val list = TimerListTool(store)
            val empty = list.execute(Args.EMPTY, "u1")
            assertTrue(empty.ok)
            assertTrue(empty.message.contains("Таймеров нет"))

            store.addTimer(TimerItem(durationMillis = 15L * 60_000L, startedAtMillis = 0L, endsAtMillis = 15L * 60_000L))
            store.addTimer(TimerItem(durationMillis = 60_000L, startedAtMillis = 0L, endsAtMillis = 60_000L))
            store.addTimer(TimerItem(durationMillis = 300_000L, startedAtMillis = 0L, endsAtMillis = 300_000L, active = false))

            val result = list.execute(Args.EMPTY, "u2")
            assertTrue(result.ok)
            assertEquals("Таймеры: 1 минуту, 15 минут.", result.message)
            assertEquals(0, list.spec.level(Args.EMPTY, net.jarvis.agent.core.DeviceState()))
            assertTrue(list.spec.allowedWhenLocked)
            assertTrue(list.verify(Args.EMPTY))
        }
    }

    @Test
    fun timerCancelCancelsSingleTimer() {
        runBlocking {
            val created = store.addTimer(
                TimerItem(durationMillis = 60_000L, startedAtMillis = 0L, endsAtMillis = 60_000L),
            )
            val tool = TimerCancelTool(store, scheduler)

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertTrue(!store.timer(created.id)!!.active)
            assertTrue(scheduler.cancelledTimers.contains(created.id))
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun timerCancelClarifiesWhenSeveralRun() {
        runBlocking {
            store.addTimer(TimerItem(durationMillis = 60_000L, startedAtMillis = 0L, endsAtMillis = 60_000L))
            store.addTimer(TimerItem(durationMillis = 120_000L, startedAtMillis = 0L, endsAtMillis = 120_000L))
            val clarification = TimerCancelTool(store, scheduler).clarify(Args.EMPTY)

            assertNotNull(clarification)
            assertTrue(clarification!!.question.contains("Какой таймер"))
        }
    }

    @Test
    fun timerCancelAllIsLevelTwo() {
        val tool = TimerCancelTool(store, scheduler)
        assertEquals(1, tool.spec.level(Args.EMPTY, net.jarvis.agent.core.DeviceState()))
        assertEquals(2, tool.spec.level(Args.of("all" to ArgValue.Flag(true)), net.jarvis.agent.core.DeviceState()))
    }

    @Test
    fun timerCancelWhenNothingRuns() {
        runBlocking {
            val result = TimerCancelTool(store, scheduler).execute(Args.EMPTY, "u1")
            assertTrue(result.ok)
            assertTrue(result.message.contains("Таймеров нет"))
        }
    }

    @Test
    fun reminderCreateSchedules() {
        runBlocking {
            val tool = ReminderCreateTool(store, scheduler, clock)
            val triggerAt = tomorrow.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val args = Args.of(
                "triggerAtMillis" to ArgValue.Number(triggerAt),
                "text" to ArgValue.Text("позвонить маме"),
            )

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("завтра в 10:00"))
            assertTrue(result.message.contains("позвонить маме"))
            assertEquals(1, scheduler.reminders.size)
            assertTrue(tool.verify(args))
        }
    }

    @Test
    fun reminderListShowsActiveInOrder() {
        runBlocking {
            val tool = ReminderListTool(store, clock)
            val empty = tool.execute(Args.EMPTY, "u1")
            assertTrue(empty.ok)
            assertTrue(empty.message.contains("Напоминаний нет"))

            val at = tomorrow.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            store.addReminder(Reminder(triggerAtMillis = at + 3_600_000L, text = "купить хлеб", createdAtMillis = 0L))
            store.addReminder(Reminder(triggerAtMillis = at, text = "позвонить маме", createdAtMillis = 0L))
            store.addReminder(Reminder(triggerAtMillis = at, text = "старое", createdAtMillis = 0L, done = true))

            val result = tool.execute(Args.EMPTY, "u2")
            assertTrue(result.ok)
            assertEquals(
                "Напоминания: позвонить маме — завтра в 10:00; купить хлеб — завтра в 11:00.",
                result.message,
            )
            assertEquals(0, tool.spec.level(Args.EMPTY, net.jarvis.agent.core.DeviceState()))
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun reminderCancelMarksDone() {
        runBlocking {
            val created = store.addReminder(
                Reminder(triggerAtMillis = 1_000L, text = "позвонить маме", createdAtMillis = 0L),
            )
            val tool = ReminderCancelTool(store, scheduler)

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertTrue(store.reminder(created.id)!!.done)
            assertTrue(scheduler.cancelledReminders.contains(created.id))
        }
    }

    @Test
    fun noteCreateStoresNote() {
        runBlocking {
            val tool = NoteCreateTool(store, clock)
            val args = Args.of("text" to ArgValue.Text("купить хлеб"))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals(1, store.notes().size)
            assertTrue(tool.verify(args))
            assertEquals("note.delete", result.inverse!!.toolId)
        }
    }

    @Test
    fun noteCreateRejectsBlankText() {
        runBlocking {
            val result = NoteCreateTool(store, clock).execute(Args.of("text" to ArgValue.Text("  ")), "u1")
            assertTrue(!result.ok)
        }
    }

    @Test
    fun noteDeleteSingleNote() {
        runBlocking {
            store.addNote(Note(text = "купить хлеб", createdAtMillis = 1L))
            val tool = NoteDeleteTool(store)

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertEquals(0, store.notes().size)
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun noteDeleteClarifiesWhenSeveralNotes() {
        runBlocking {
            store.addNote(Note(text = "купить хлеб", createdAtMillis = 1L))
            store.addNote(Note(text = "позвонить маме", createdAtMillis = 2L))
            val clarification = NoteDeleteTool(store).clarify(Args.EMPTY)

            assertNotNull(clarification)
            assertTrue(clarification!!.question.contains("Какую заметку"))
        }
    }

    @Test
    fun noteDeleteBySelector() {
        runBlocking {
            store.addNote(Note(text = "купить хлеб", createdAtMillis = 1L))
            store.addNote(Note(text = "ремонт квартиры", createdAtMillis = 2L))
            val tool = NoteDeleteTool(store)
            val args = Args.of("selector" to ArgValue.Text("ремонт"))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals(1, store.notes().size)
            assertEquals("купить хлеб", store.notes()[0].text)
            assertTrue(tool.verify(args))
        }
    }

    @Test
    fun noteDeleteDescribeMatchesPlural() {
        val tool = NoteDeleteTool(store, clock)
        assertEquals("удалить заметку", tool.describe(Args.EMPTY))
        assertEquals("удалить все заметки", tool.describe(Args.of("all" to ArgValue.Flag(true))))
        assertEquals("удалить заметку про хлеб", tool.describe(Args.of("selector" to ArgValue.Text("хлеб"))))
    }

    @Test
    fun noteDeleteAll() {
        runBlocking {
            store.addNote(Note(text = "раз", createdAtMillis = 1L))
            store.addNote(Note(text = "два", createdAtMillis = 2L))
            val tool = NoteDeleteTool(store)

            val result = tool.execute(Args.of("all" to ArgValue.Flag(true)), "u1")

            assertTrue(result.ok)
            assertEquals(0, store.notes().size)
        }
    }

    @Test
    fun noteDeleteWhenEmptyFails() {
        runBlocking {
            val result = NoteDeleteTool(store).execute(Args.EMPTY, "u1")
            assertTrue(!result.ok)
            assertTrue(result.message.contains("Заметок нет"))
        }
    }

    @Test
    fun noteDeleteIsLevelThree() {
        assertEquals(3, NoteDeleteTool(store).spec.level(Args.EMPTY, net.jarvis.agent.core.DeviceState()))
    }

    @Test
    fun alarmRulesNextOccurrenceForDailyAlarm() {
        val alarm = Alarm(hour = 7, minute = 0, daysMask = 127)
        val next = AlarmRules.nextOccurrence(alarm, now)
        assertEquals(tomorrow, next!!.toLocalDate())
        assertEquals(7, next.hour)
    }

    @Test
    fun alarmRulesNextOccurrenceForWeekdays() {
        val alarm = Alarm(hour = 7, minute = 0, daysMask = 31)
        val next = AlarmRules.nextOccurrence(alarm, now)
        assertNotNull(next)
        assertTrue(next!!.dayOfWeek.value in 1..5)
    }

    @Test
    fun alarmRulesSkipDayRemovesOccurrence() {
        val alarm = Alarm(hour = 7, minute = 0, daysMask = 127, skipEpochDay = tomorrow.toEpochDay())

        val next = AlarmRules.nextOccurrence(alarm, now)

        assertNotNull(next)
        assertEquals(tomorrow.plusDays(1), next!!.toLocalDate())
        assertTrue(!AlarmRules.occursOn(alarm, tomorrow, now))
    }

    @Test
    fun timeFormatDuration() {
        assertEquals("15 минут", TimeFormat.duration(15L * 60_000L))
        assertEquals("1 час 30 минут", TimeFormat.duration(90L * 60_000L))
        assertEquals("1 минуту", TimeFormat.duration(60_000L))
        assertEquals("2 минуты", TimeFormat.duration(120_000L))
        assertEquals("1 секунду", TimeFormat.duration(1_000L))
    }

    @Test
    fun timeFormatDateTime() {
        assertEquals("сегодня в 10:00", TimeFormat.dateTime(now.toLocalDate().atTime(10, 0), now))
        assertEquals("завтра в 10:00", TimeFormat.dateTime(tomorrow.atTime(10, 0), now))
    }

    @Test
    fun reminderCancelAllMarksEverythingDone() {
        runBlocking {
            val first = store.addReminder(Reminder(triggerAtMillis = 1_000L, text = "позвонить маме"))
            val second = store.addReminder(Reminder(triggerAtMillis = 2_000L, text = "позвонить маме"))
            val tool = ReminderCancelTool(store, scheduler, clock)
            val args = Args.of("all" to ArgValue.Flag(true))

            assertNull("с all уточнение не нужно", tool.clarify(args))
            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals("Отменил напоминаний: 2.", result.message)
            assertTrue(store.reminder(first.id)!!.done)
            assertTrue(store.reminder(second.id)!!.done)
            assertTrue(scheduler.cancelledReminders.containsAll(listOf(first.id, second.id)))
            assertTrue(tool.verify(args))
        }
    }

    @Test
    fun reminderCancelAllWithNoneSaysNoReminders() {
        runBlocking {
            val result = ReminderCancelTool(store, scheduler, clock)
                .execute(Args.of("all" to ArgValue.Flag(true)), "u1")

            assertTrue(result.ok)
            assertEquals("Напоминаний нет.", result.message)
        }
    }

    @Test
    fun reminderCancelClarifiesWithTimeAndNumbersIdentical() {
        runBlocking {
            val at = now.toLocalDate().atTime(11, 14)
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val first = store.addReminder(Reminder(triggerAtMillis = at, text = "позвонить маме"))
            val second = store.addReminder(Reminder(triggerAtMillis = at, text = "позвонить маме"))
            val tool = ReminderCancelTool(store, scheduler, clock)

            val clarification = tool.clarify(Args.EMPTY)

            assertNotNull(clarification)
            assertEquals(2, clarification!!.options.size)
            assertTrue(clarification.options[0] != clarification.options[1])
            assertTrue(clarification.options[0].startsWith("1) "))
            assertTrue(clarification.options[0].contains("позвонить маме"))
            assertTrue(clarification.options[0].contains("сегодня в 11:14"))
            assertEquals(listOf(first.id, second.id), clarification.optionIds)
            assertTrue(clarification.allowAll)
            assertTrue(clarification.question.contains("1) "))
        }
    }

    @Test
    fun reminderCancelClarifiesDifferentTimesWithoutNumbers() {
        runBlocking {
            val ten = now.toLocalDate().atTime(10, 0)
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val eleven = now.toLocalDate().atTime(11, 14)
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            store.addReminder(Reminder(triggerAtMillis = eleven, text = "позвонить маме"))
            store.addReminder(Reminder(triggerAtMillis = ten, text = "позвонить маме"))
            val tool = ReminderCancelTool(store, scheduler, clock)

            val clarification = tool.clarify(Args.EMPTY)

            assertNotNull(clarification)
            assertEquals(
                listOf("позвонить маме — сегодня в 10:00", "позвонить маме — сегодня в 11:14"),
                clarification!!.options,
            )
        }
    }

    @Test
    fun noteDeleteNumbersIdenticalTextsAndCarriesIds() {
        runBlocking {
            val first = store.addNote(Note(text = "купить хлеб", createdAtMillis = clock.nowMillis()))
            val second = store.addNote(Note(text = "купить хлеб", createdAtMillis = clock.nowMillis()))
            val tool = NoteDeleteTool(store, clock)

            val clarification = tool.clarify(Args.EMPTY)

            assertNotNull(clarification)
            assertEquals(2, clarification!!.options.size)
            assertTrue(clarification.options[0] != clarification.options[1])
            assertTrue(clarification.options[0].startsWith("1) "))
            assertEquals(listOf(first.id, second.id), clarification.optionIds)
            assertTrue(clarification.allowAll)
        }
    }
}
