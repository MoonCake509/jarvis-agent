package net.jarvis.agent.tools.local

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

private class FireScheduler : AlarmScheduler {
    val scheduledAlarms = mutableListOf<Alarm>()
    val cancelledAlarms = mutableListOf<Long>()

    override fun canScheduleExactAlarms(): Boolean = true

    override fun scheduleAlarm(alarm: Alarm): ScheduleResult {
        scheduledAlarms += alarm
        return ScheduleResult.Scheduled
    }

    override fun cancelAlarm(alarmId: Long) {
        cancelledAlarms += alarmId
    }

    override fun scheduleTimer(timer: TimerItem): ScheduleResult = ScheduleResult.Scheduled
    override fun cancelTimer(timerId: Long) = Unit
    override fun scheduleReminder(reminder: Reminder): ScheduleResult = ScheduleResult.Scheduled
    override fun cancelReminder(reminderId: Long) = Unit
}

/**
 * Блок 17: после срабатывания повторяющийся будильник переставляется на
 * следующее срабатывание, разовый выключается; после перезагрузки
 * поднимаются только включённые будильники с будущим срабатыванием.
 */
class AlarmFiringTest {

    @Test
    fun dailyRepeatingAlarmReschedulesAfterFire() = runBlocking {
        val store = InMemoryLocalStore()
        val scheduler = FireScheduler()
        val alarm = store.addAlarm(Alarm(hour = 8, minute = 25, daysMask = 0))

        val result = AlarmFiring.persist(alarm.id, store, scheduler)

        assertTrue(result is AlarmAfterFire.Reschedule)
        assertTrue(store.alarm(alarm.id)!!.enabled)
        assertEquals(listOf(alarm.id), scheduler.scheduledAlarms.map { it.id })
        assertTrue(scheduler.cancelledAlarms.isEmpty())
    }

    @Test
    fun weekdayRepeatingAlarmReschedulesAfterFire() = runBlocking {
        val store = InMemoryLocalStore()
        val scheduler = FireScheduler()
        val alarm = store.addAlarm(Alarm(hour = 7, minute = 0, daysMask = 0b0011111))

        val result = AlarmFiring.persist(alarm.id, store, scheduler)

        assertTrue(result is AlarmAfterFire.Reschedule)
        assertTrue(store.alarm(alarm.id)!!.enabled)
        assertEquals(0b0011111, scheduler.scheduledAlarms.single().daysMask)
    }

    @Test
    fun oneShotAlarmDisablesAfterFire() = runBlocking {
        val store = InMemoryLocalStore()
        val scheduler = FireScheduler()
        val alarm = store.addAlarm(Alarm(hour = 8, minute = 25, dateEpochDay = 20_000L))

        val result = AlarmFiring.persist(alarm.id, store, scheduler)

        assertTrue(result is AlarmAfterFire.Disable)
        assertFalse(store.alarm(alarm.id)!!.enabled)
        assertEquals(listOf(alarm.id), scheduler.cancelledAlarms)
        assertTrue(scheduler.scheduledAlarms.isEmpty())
    }

    @Test
    fun disabledOrMissingAlarmIsIgnored() = runBlocking {
        val store = InMemoryLocalStore()
        val scheduler = FireScheduler()
        val alarm = store.addAlarm(Alarm(hour = 7, minute = 0, enabled = false))

        assertTrue(AlarmFiring.afterFire(alarm) is AlarmAfterFire.Ignore)
        assertEquals(AlarmAfterFire.Ignore, AlarmFiring.persist(alarm.id, store, scheduler))
        assertEquals(AlarmAfterFire.Ignore, AlarmFiring.persist(999L, store, scheduler))
        assertTrue(scheduler.scheduledAlarms.isEmpty())
        assertTrue(scheduler.cancelledAlarms.isEmpty())
    }

    @Test
    fun bootRestoreSchedulesOnlyEnabledFutureAlarms() {
        val now = LocalDateTime.of(2026, 12, 30, 9, 0)
        val daily = Alarm(id = 1, hour = 8, minute = 25)
        val evening = Alarm(id = 2, hour = 21, minute = 0)
        val disabled = Alarm(id = 3, hour = 22, minute = 0, enabled = false)
        val expiredOneShot = Alarm(
            id = 4,
            hour = 8,
            minute = 0,
            dateEpochDay = now.toLocalDate().minusDays(1).toEpochDay(),
        )
        val futureOneShot = Alarm(
            id = 5,
            hour = 8,
            minute = 0,
            dateEpochDay = now.toLocalDate().plusDays(2).toEpochDay(),
        )

        val due = AlarmBootRestore.due(listOf(daily, evening, disabled, expiredOneShot, futureOneShot), now)

        assertEquals(listOf(1L, 2L, 5L), due.map { it.id })
    }

    @Test
    fun cacheCodecRoundTripKeepsAlarm() {
        val original = Alarm(
            id = 7,
            hour = 6,
            minute = 45,
            enabled = true,
            daysMask = 62,
            dateEpochDay = null,
            skipEpochDay = 20_100L,
            createdAtMillis = 123456L,
            label = "На работу",
        )

        assertEquals(original, AlarmCacheCodec.decode(AlarmCacheCodec.encode(original)))

        val oneShot = Alarm(id = 8, hour = 23, minute = 59, dateEpochDay = 20_000L, label = "Таб\tлетка")
        assertEquals("Таб летка", AlarmCacheCodec.decode(AlarmCacheCodec.encode(oneShot))!!.label)
        assertNull(AlarmCacheCodec.decode("мусор"))
    }
}
