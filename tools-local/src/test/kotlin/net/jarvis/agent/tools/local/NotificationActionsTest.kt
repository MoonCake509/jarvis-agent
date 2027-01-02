package net.jarvis.agent.tools.local

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.tools.local.android.SystemAlarmScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** Планировщик-запись для действий уведомлений: результат напоминания задаётся тестом. */
private class TapScheduler : AlarmScheduler {
    val cancelledAlarms = mutableListOf<Long>()
    val cancelledTimers = mutableListOf<Long>()
    val cancelledReminders = mutableListOf<Long>()
    val scheduledAlarms = mutableListOf<Alarm>()
    val scheduledReminders = mutableListOf<Reminder>()
    var alarmResult: ScheduleResult = ScheduleResult.Scheduled
    var reminderResult: ScheduleResult = ScheduleResult.Scheduled

    override fun canScheduleExactAlarms(): Boolean = reminderResult != ScheduleResult.NoExactAlarmPermission

    override fun scheduleAlarm(alarm: Alarm): ScheduleResult {
        scheduledAlarms += alarm
        return alarmResult
    }

    override fun cancelAlarm(alarmId: Long) {
        cancelledAlarms += alarmId
    }

    override fun scheduleTimer(timer: TimerItem): ScheduleResult = ScheduleResult.Scheduled

    override fun cancelTimer(timerId: Long) {
        cancelledTimers += timerId
    }

    override fun scheduleReminder(reminder: Reminder): ScheduleResult {
        scheduledReminders += reminder
        return reminderResult
    }

    override fun cancelReminder(reminderId: Long) {
        cancelledReminders += reminderId
    }
}

class NotificationActionsTest {

    private val now = 1_800_000_000_000L
    private val clock = FixedClock(now)
    private val store = InMemoryLocalStore()
    private val scheduler = TapScheduler()
    private val actions = NotificationActions(store, scheduler, clock)

    @Test
    fun triggerActionsMapToKinds() {
        assertEquals(NotificationKind.ALARM, NotificationKind.byTrigger(SystemAlarmScheduler.ACTION_ALARM))
        assertEquals(NotificationKind.TIMER, NotificationKind.byTrigger(SystemAlarmScheduler.ACTION_TIMER))
        assertEquals(NotificationKind.REMINDER, NotificationKind.byTrigger(SystemAlarmScheduler.ACTION_REMINDER))
        assertNull(NotificationKind.byTrigger("net.jarvis.agent.UNKNOWN"))
        assertNull(NotificationKind.byTrigger(null))
        assertEquals(NotificationActions.TRIGGER_ALARM, SystemAlarmScheduler.ACTION_ALARM)
        assertEquals(NotificationActions.TRIGGER_TIMER, SystemAlarmScheduler.ACTION_TIMER)
        assertEquals(NotificationActions.TRIGGER_REMINDER, SystemAlarmScheduler.ACTION_REMINDER)
    }

    @Test
    fun alarmNotificationHasDisableButtonOnly() {
        val kind = NotificationKind.ALARM
        assertEquals("Будильник", kind.title)
        assertEquals(listOf(NotificationAction.ALARM_DISABLE), kind.buttons)
        assertEquals("Отключить", kind.buttons.single().label)
        assertEquals("net.jarvis.agent.action.ALARM_DISABLE", kind.buttons.single().wire)
    }

    @Test
    fun timerNotificationHasCancelButton() {
        val kind = NotificationKind.TIMER
        assertEquals("Таймер", kind.title)
        assertEquals(listOf(NotificationAction.TIMER_CANCEL), kind.buttons)
        assertEquals(listOf("Отменить таймер"), kind.buttons.map { it.label })
    }

    @Test
    fun reminderNotificationHasDoneAndSnoozeButtons() {
        val kind = NotificationKind.REMINDER
        assertEquals("Напоминание", kind.title)
        assertEquals(listOf(NotificationAction.REMINDER_DONE, NotificationAction.REMINDER_SNOOZE), kind.buttons)
        assertEquals(listOf("Выполнено", "Отложить 10 мин"), kind.buttons.map { it.label })
    }

    @Test
    fun alarmDisableTurnsAlarmOff() {
        runBlocking {
            val alarm = store.addAlarm(Alarm(hour = 8, minute = 25))
            val result = actions.perform(NotificationAction.ALARM_DISABLE, alarm.id)

            assertEquals(NotificationActionResult.DONE, result)
            assertFalse(store.alarm(alarm.id)!!.enabled)
            assertEquals(listOf(alarm.id), scheduler.cancelledAlarms)
        }
    }

    @Test
    fun alarmDisableIsIdempotent() {
        runBlocking {
            val alarm = store.addAlarm(Alarm(hour = 8, minute = 25))
            assertEquals(NotificationActionResult.DONE, actions.perform(NotificationAction.ALARM_DISABLE, alarm.id))
            assertEquals(NotificationActionResult.NOOP, actions.perform(NotificationAction.ALARM_DISABLE, alarm.id))

            assertFalse(store.alarm(alarm.id)!!.enabled)
            assertEquals(listOf(alarm.id), scheduler.cancelledAlarms)
        }
    }

    @Test
    fun timerCancelDeactivatesTimer() {
        runBlocking {
            val timer = store.addTimer(
                TimerItem(durationMillis = 60_000L, startedAtMillis = now - 60_000L, endsAtMillis = now),
            )
            val result = actions.perform(NotificationAction.TIMER_CANCEL, timer.id)

            assertEquals(NotificationActionResult.DONE, result)
            assertFalse(store.timer(timer.id)!!.active)
            assertEquals(listOf(timer.id), scheduler.cancelledTimers)
        }
    }

    @Test
    fun timerCancelIsIdempotent() {
        runBlocking {
            val timer = store.addTimer(
                TimerItem(durationMillis = 60_000L, startedAtMillis = now - 60_000L, endsAtMillis = now),
            )
            assertEquals(NotificationActionResult.DONE, actions.perform(NotificationAction.TIMER_CANCEL, timer.id))
            assertEquals(NotificationActionResult.NOOP, actions.perform(NotificationAction.TIMER_CANCEL, timer.id))

            assertFalse(store.timer(timer.id)!!.active)
            assertEquals(listOf(timer.id), scheduler.cancelledTimers)
        }
    }

    @Test
    fun reminderDoneMarksDone() {
        runBlocking {
            val reminder = store.addReminder(Reminder(triggerAtMillis = now - 1_000L, text = "позвонить маме"))
            val result = actions.perform(NotificationAction.REMINDER_DONE, reminder.id)

            assertEquals(NotificationActionResult.DONE, result)
            assertTrue(store.reminder(reminder.id)!!.done)
            assertEquals(listOf(reminder.id), scheduler.cancelledReminders)
        }
    }

    @Test
    fun reminderDoneIsIdempotent() {
        runBlocking {
            val reminder = store.addReminder(Reminder(triggerAtMillis = now - 1_000L, text = "позвонить маме"))
            assertEquals(NotificationActionResult.DONE, actions.perform(NotificationAction.REMINDER_DONE, reminder.id))
            assertEquals(NotificationActionResult.NOOP, actions.perform(NotificationAction.REMINDER_DONE, reminder.id))

            assertTrue(store.reminder(reminder.id)!!.done)
            assertEquals(listOf(reminder.id), scheduler.cancelledReminders)
        }
    }

    @Test
    fun reminderSnoozeMovesTriggerTenMinutesFromNow() {
        runBlocking {
            val reminder = store.addReminder(
                Reminder(triggerAtMillis = now - 45 * 60_000L, text = "позвонить маме"),
            )
            val result = actions.perform(NotificationAction.REMINDER_SNOOZE, reminder.id)

            assertEquals(NotificationActionResult.DONE, result)
            val updated = store.reminder(reminder.id)!!
            assertEquals(now + 10 * 60_000L, updated.triggerAtMillis)
            assertFalse(updated.done)
            assertEquals(listOf(reminder.id), scheduler.cancelledReminders)
            assertEquals(listOf(now + 10 * 60_000L), scheduler.scheduledReminders.map { it.triggerAtMillis })
        }
    }

    @Test
    fun reminderSnoozeIsIdempotent() {
        runBlocking {
            val reminder = store.addReminder(Reminder(triggerAtMillis = now - 1_000L, text = "позвонить маме"))
            assertEquals(NotificationActionResult.DONE, actions.perform(NotificationAction.REMINDER_SNOOZE, reminder.id))
            assertEquals(NotificationActionResult.NOOP, actions.perform(NotificationAction.REMINDER_SNOOZE, reminder.id))

            assertEquals(now + 10 * 60_000L, store.reminder(reminder.id)!!.triggerAtMillis)
            assertEquals(1, scheduler.scheduledReminders.size)
        }
    }

    @Test
    fun snoozeOfDoneReminderIsNoOp() {
        runBlocking {
            val reminder = store.addReminder(
                Reminder(triggerAtMillis = now - 1_000L, text = "позвонить маме", done = true),
            )
            assertEquals(NotificationActionResult.NOOP, actions.perform(NotificationAction.REMINDER_SNOOZE, reminder.id))

            assertEquals(now - 1_000L, store.reminder(reminder.id)!!.triggerAtMillis)
            assertTrue(scheduler.scheduledReminders.isEmpty())
            assertTrue(scheduler.cancelledReminders.isEmpty())
        }
    }

    @Test
    fun snoozeRollsBackWhenSchedulerRefuses() {
        runBlocking {
            val reminder = store.addReminder(Reminder(triggerAtMillis = now - 1_000L, text = "позвонить маме"))
            scheduler.reminderResult = ScheduleResult.NoExactAlarmPermission

            val result = actions.perform(NotificationAction.REMINDER_SNOOZE, reminder.id)

            assertEquals(NotificationActionResult.FAILED, result)
            assertEquals(now - 1_000L, store.reminder(reminder.id)!!.triggerAtMillis)
            assertFalse(store.reminder(reminder.id)!!.done)
        }
    }

    @Test
    fun missingRecordIsNoOp() {
        runBlocking {
            for (action in NotificationAction.entries) {
                assertEquals(action.name, NotificationActionResult.NOOP, actions.perform(action, 999L))
            }
            assertTrue(scheduler.cancelledAlarms.isEmpty())
            assertTrue(scheduler.cancelledTimers.isEmpty())
            assertTrue(scheduler.cancelledReminders.isEmpty())
            assertTrue(scheduler.scheduledReminders.isEmpty())
        }
    }

    @Test
    fun unknownActionIsIgnored() {
        assertNull(NotificationAction.byWire("net.jarvis.agent.action.UNKNOWN"))
        assertNull(NotificationAction.byWire(null))
        assertNull(NotificationActions.parseTap("net.jarvis.agent.action.UNKNOWN", 1L, 2))
        assertNull(NotificationActions.parseTap(NotificationAction.ALARM_DISABLE.wire, -1L, 2))
        assertNull(NotificationActions.parseTap(null, 1L, 2))
    }

    @Test
    fun tapCarriesRecordIdToReceiver() {
        val notificationId = NotificationActions.notificationId("Напоминание", "позвонить маме")
        assertEquals(("Напоминание" + "позвонить маме").hashCode(), notificationId)
        for (action in NotificationAction.entries) {
            val tap = NotificationActions.parseTap(action.wire, 42L, notificationId)
            assertNotNull(tap)
            assertEquals(action, tap!!.action)
            assertEquals(42L, tap.recordId)
            assertEquals(notificationId, tap.notificationId)
        }
        assertEquals("id", NotificationActions.EXTRA_ID)
        assertEquals(SystemAlarmScheduler.EXTRA_ID, NotificationActions.EXTRA_ID)
        assertEquals("notificationId", NotificationActions.EXTRA_NOTIFICATION_ID)
    }

    @Test
    fun requestCodeDiffersByActionAndRecord() {
        val base = NotificationActions.requestCode(NotificationAction.ALARM_DISABLE, 1L)
        val nextRecord = NotificationActions.requestCode(NotificationAction.ALARM_DISABLE, 2L)
        val done = NotificationActions.requestCode(NotificationAction.REMINDER_DONE, 1L)
        val snooze = NotificationActions.requestCode(NotificationAction.REMINDER_SNOOZE, 1L)

        assertEquals(base + 1, nextRecord)
        assertEquals(base, NotificationActions.requestCode(NotificationAction.ALARM_DISABLE, 1L))
        assertEquals(4, setOf(base, nextRecord, done, snooze).size)
    }
    @Test
    fun notificationIdIsUniquePerRecord() {
        val first = NotificationActions.notificationId(NotificationKind.ALARM, 1L, "Будильник", "8:25")
        val second = NotificationActions.notificationId(NotificationKind.ALARM, 2L, "Будильник", "8:25")
        val timer = NotificationActions.notificationId(NotificationKind.TIMER, 1L, "Таймер", "15 минут")

        assertTrue(first != second)
        assertTrue(first != timer)
        // Без записи (старый путь) id прежний — по заголовку и тексту.
        assertEquals(
            NotificationActions.notificationId("Будильник", "8:25"),
            NotificationActions.notificationId(null, -1L, "Будильник", "8:25"),
        )
    }

    @Test
    fun alarmSnoozeSchedulesOneShotTenMinutesFromNow() {
        runBlocking {
            val alarm = store.addAlarm(Alarm(hour = 8, minute = 25, label = "Подъём"))

            val result = actions.perform(NotificationAction.ALARM_SNOOZE, alarm.id)

            assertEquals(NotificationActionResult.DONE, result)
            val scheduled = scheduler.scheduledAlarms.single()
            val expected = Instant.ofEpochMilli(now + 10 * 60_000L)
                .atZone(ZoneId.systemDefault())
                .toLocalDateTime()
            assertEquals(expected.hour, scheduled.hour)
            assertEquals(expected.minute, scheduled.minute)
            assertEquals(expected.toLocalDate().toEpochDay(), scheduled.dateEpochDay)
            assertTrue(scheduled.label.contains("отложен"))
            assertTrue(store.alarm(scheduled.id) != null)
        }
    }

    /** Блок 20: разовый будильник после срабатывания выключен — «Отключить» не падает. */
    @Test
    fun disableAfterOneShotAlarmFiredIsNoOp() {
        runBlocking {
            val alarm = store.addAlarm(Alarm(hour = 7, minute = 0, oneShot = true))
            val plan = AlarmFiring.persist(alarm.id, store, scheduler)

            assertTrue(plan is AlarmAfterFire.Disable)
            assertFalse(store.alarm(alarm.id)!!.enabled)

            val result = actions.perform(NotificationAction.ALARM_DISABLE, alarm.id)

            assertEquals(NotificationActionResult.NOOP, result)
            assertFalse(store.alarm(alarm.id)!!.enabled)
            assertEquals(1, store.alarms().size)
        }
    }

    /** Блок 20: «Отложить 10 мин» работает и после того, как разовый будильник выключился. */
    @Test
    fun snoozeAfterOneShotAlarmFiredCreatesNewOneShot() {
        runBlocking {
            val alarm = store.addAlarm(Alarm(hour = 7, minute = 0, label = "Подъём", oneShot = true))
            AlarmFiring.persist(alarm.id, store, scheduler)

            val result = actions.perform(NotificationAction.ALARM_SNOOZE, alarm.id)

            assertEquals(NotificationActionResult.DONE, result)
            assertFalse("исходный будильник остаётся выключенным", store.alarm(alarm.id)!!.enabled)
            val snoozed = scheduler.scheduledAlarms.single()
            assertTrue(snoozed.id != alarm.id)
            assertTrue("отложенный будильник — разовый, с датой", snoozed.dateEpochDay != null)
        }
    }

    @Test
    fun alarmSnoozeRollsBackWhenSchedulerRefuses() {
        runBlocking {
            val alarm = store.addAlarm(Alarm(hour = 8, minute = 25))
            scheduler.alarmResult = ScheduleResult.NoExactAlarmPermission

            val result = actions.perform(NotificationAction.ALARM_SNOOZE, alarm.id)

            assertEquals(NotificationActionResult.FAILED, result)
            assertEquals(1, store.alarms().size)
        }
    }
}
