package net.jarvis.agent.tools.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Блок 21 (M7): будильники, созданные до 1.1.2, без даты и без дней недели
 * звонили ежедневно — миграция помечает их как «каждый день», а новые разовые
 * получают явный признак.
 */
class AlarmLegacyMigrationTest {

    private val before: Long = AlarmLegacyMigration.CUTOFF_MILLIS - 1L
    private val after: Long = AlarmLegacyMigration.CUTOFF_MILLIS

    @Test
    fun oldAlarmWithoutDateAndDaysIsLegacyDaily() {
        assertTrue(AlarmLegacyMigration.isLegacyDaily(daysMask = 0, dateEpochDay = null, createdAtMillis = before))
        assertTrue(AlarmLegacyMigration.isLegacyDaily(daysMask = 0, dateEpochDay = null, createdAtMillis = 0L))
    }

    @Test
    fun newAlarmWithoutDateAndDaysIsNotLegacy() {
        assertFalse(AlarmLegacyMigration.isLegacyDaily(daysMask = 0, dateEpochDay = null, createdAtMillis = after))
    }

    @Test
    fun alarmWithDateOrDaysIsNotLegacy() {
        assertFalse(AlarmLegacyMigration.isLegacyDaily(daysMask = 0, dateEpochDay = 20_000L, createdAtMillis = before))
        assertFalse(AlarmLegacyMigration.isLegacyDaily(daysMask = 0b0011111, dateEpochDay = null, createdAtMillis = before))
    }

    @Test
    fun applyMarksLegacyAlarmAsEveryDay() {
        val legacy = Alarm(id = 5, hour = 7, minute = 0, createdAtMillis = before)
        val migrated = AlarmLegacyMigration.apply(legacy)

        assertEquals(AlarmLegacyMigration.EVERY_DAY_MASK, migrated.daysMask)
        assertFalse(migrated.oneShot)
        assertEquals(legacy.id, migrated.id)
        assertEquals(legacy.createdAtMillis, migrated.createdAtMillis)
    }

    @Test
    fun applyKeepsOtherAlarms() {
        val withDate = Alarm(id = 6, hour = 7, minute = 0, dateEpochDay = 20_000L, createdAtMillis = before)
        assertEquals(withDate, AlarmLegacyMigration.apply(withDate))

        val withDays = Alarm(id = 7, hour = 7, minute = 0, daysMask = 0b0011111, createdAtMillis = before)
        assertEquals(withDays, AlarmLegacyMigration.apply(withDays))

        val newOneShot = Alarm(id = 8, hour = 7, minute = 0, oneShot = true, createdAtMillis = after)
        assertEquals(newOneShot, AlarmLegacyMigration.apply(newOneShot))
    }

    @Test
    fun cutoffIsReleaseMomentOf112() {
        assertEquals(Instant.parse("2027-01-02T07:49:08Z").toEpochMilli(), AlarmLegacyMigration.CUTOFF_MILLIS)
    }
}