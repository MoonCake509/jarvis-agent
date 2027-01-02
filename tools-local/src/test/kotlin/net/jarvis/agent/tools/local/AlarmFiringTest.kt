package net.jarvis.agent.tools.local

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
 * Блок 17 и блок 20: после срабатывания повторяющийся будильник (есть дни
 * недели) переставляется на следующее срабатывание, разовый выключается —
 * и с датой, и «просто на время» без дней недели; после перезагрузки
 * поднимаются только включённые будильники с будущим срабатыванием.
 */
class AlarmFiringTest {

    @Test
    fun everyDayAlarmReschedulesAfterFire() = runBlocking {
        val store = InMemoryLocalStore()
        val scheduler = FireScheduler()
        val alarm = store.addAlarm(Alarm(hour = 8, minute = 25, daysMask = 0b1111111))

        val result = AlarmFiring.persist(alarm.id, store, scheduler)

        assertTrue(result is AlarmAfterFire.Reschedule)
        assertTrue(store.alarm(alarm.id)!!.enabled)
        assertEquals(listOf(alarm.id), scheduler.scheduledAlarms.map { it.id })
        assertEquals(0b1111111, scheduler.scheduledAlarms.single().daysMask)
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
    fun oneShotWithDateDisablesAfterFire() = runBlocking {
        val store = InMemoryLocalStore()
        val scheduler = FireScheduler()
        val alarm = store.addAlarm(Alarm(hour = 8, minute = 25, dateEpochDay = 20_000L))

        val result = AlarmFiring.persist(alarm.id, store, scheduler)

        assertTrue(result is AlarmAfterFire.Disable)
        assertFalse(store.alarm(alarm.id)!!.enabled)
        assertEquals(listOf(alarm.id), scheduler.cancelledAlarms)
        assertTrue(scheduler.scheduledAlarms.isEmpty())
    }

    /** «Поставь будильник на 7 утра»: ни даты, ни дней недели, признак разового — один звонок. */
    @Test
    fun oneShotWithoutDateDisablesAfterFire() = runBlocking {
        val store = InMemoryLocalStore()
        val scheduler = FireScheduler()
        val alarm = store.addAlarm(Alarm(hour = 7, minute = 0, oneShot = true))

        val result = AlarmFiring.persist(alarm.id, store, scheduler)

        assertTrue(result is AlarmAfterFire.Disable)
        assertFalse(store.alarm(alarm.id)!!.enabled)
        assertEquals(listOf(alarm.id), scheduler.cancelledAlarms)
        assertTrue(scheduler.scheduledAlarms.isEmpty())
    }

    /** «Через минуту»: разовый будильник без даты не превращается в ежедневный. */
    @Test
    fun oneShotInAMinuteDoesNotRepeat() = runBlocking {
        val store = InMemoryLocalStore()
        val scheduler = FireScheduler()
        val inAMinute = LocalDateTime.now().plusMinutes(1)
        val alarm = store.addAlarm(Alarm(hour = inAMinute.hour, minute = inAMinute.minute, oneShot = true))

        val first = AlarmFiring.persist(alarm.id, store, scheduler)

        assertTrue(first is AlarmAfterFire.Disable)
        val stored = store.alarm(alarm.id)!!
        assertFalse(stored.enabled)
        assertNull(AlarmRules.nextOccurrence(stored, LocalDateTime.now()))
        // Повторного срабатывания нет: второй вызов ничего не переставляет.
        assertEquals(AlarmAfterFire.Ignore, AlarmFiring.persist(alarm.id, store, scheduler))
        assertTrue(scheduler.scheduledAlarms.isEmpty())
        assertEquals(listOf(alarm.id), scheduler.cancelledAlarms)
    }

    /** «Каждый день» после срабатывания остаётся включённым и имеет следующее срабатывание. */
    @Test
    fun everyDayAlarmKeepsNextOccurrence() = runBlocking {
        val store = InMemoryLocalStore()
        val scheduler = FireScheduler()
        val alarm = store.addAlarm(Alarm(hour = 7, minute = 0, daysMask = 0b1111111))

        AlarmFiring.persist(alarm.id, store, scheduler)

        val stored = store.alarm(alarm.id)!!
        assertTrue(stored.enabled)
        val now = LocalDateTime.of(2027, 1, 3, 7, 5)
        assertEquals(LocalDateTime.of(2027, 1, 4, 7, 0), AlarmRules.nextOccurrence(stored, now))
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
        val repeating = Alarm(id = 1, hour = 8, minute = 25, daysMask = 0b1111111)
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

        val due = AlarmBootRestore.due(listOf(repeating, evening, disabled, expiredOneShot, futureOneShot), now)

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

    /** Блок 21 (M7): старый будильник 1.1.0/1.1.1 без признака разового — ежедневный. */
    @Test
    fun legacyDailyAlarmWithoutFlagReschedulesAfterFire() = runBlocking {
        val store = InMemoryLocalStore()
        val scheduler = FireScheduler()
        val alarm = store.addAlarm(Alarm(hour = 7, minute = 0, createdAtMillis = 0L))

        val result = AlarmFiring.persist(alarm.id, store, scheduler)

        assertTrue(result is AlarmAfterFire.Reschedule)
        assertTrue(store.alarm(alarm.id)!!.enabled)
        assertEquals(listOf(alarm.id), scheduler.scheduledAlarms.map { it.id })
        assertTrue(scheduler.cancelledAlarms.isEmpty())
    }

    /** Миграция помечает старый будильник как «каждый день» — он остаётся ежедневным. */
    @Test
    fun migratedLegacyAlarmStaysDaily() = runBlocking {
        val store = InMemoryLocalStore()
        val scheduler = FireScheduler()
        val legacy = Alarm(hour = 7, minute = 0, createdAtMillis = AlarmLegacyMigration.CUTOFF_MILLIS - 1L)
        assertTrue(AlarmLegacyMigration.isLegacyDaily(legacy.daysMask, legacy.dateEpochDay, legacy.createdAtMillis))
        val alarm = store.addAlarm(AlarmLegacyMigration.apply(legacy))

        val result = AlarmFiring.persist(alarm.id, store, scheduler)

        assertTrue(result is AlarmAfterFire.Reschedule)
        val stored = store.alarm(alarm.id)!!
        assertEquals(AlarmLegacyMigration.EVERY_DAY_MASK, stored.daysMask)
        assertFalse(stored.oneShot)
    }

    /** Кэш расписания: признак разового сохраняется, старая строка без него — не разовая. */
    @Test
    fun cacheCodecKeepsOneShotAndReadsLegacyRows() {
        val oneShot = Alarm(id = 9, hour = 7, minute = 0, oneShot = true)
        assertEquals(oneShot, AlarmCacheCodec.decode(AlarmCacheCodec.encode(oneShot)))

        val restored = AlarmCacheCodec.decode("3\t7\t0\ttrue\t0\t\t\t0\tстарый")
        assertNotNull(restored)
        assertFalse(restored!!.oneShot)
    }
}
