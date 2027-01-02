package net.jarvis.agent.tools.local

import java.time.Instant

/**
 * Блок 21 (M7): будильники, созданные до 1.1.2.
 *
 * В 1.1.0 и 1.1.1 будильник без даты и без дней недели (`daysMask == 0`) после
 * срабатывания переставлялся на следующий день — то есть звонил ежедневно.
 * В 1.1.2 (ADR-111) такой будильник стал разовым. Чтобы поведение владельца не
 * изменилось, при обновлении базы старые будильники помечаются как «каждый
 * день», а новые разовые получают явный признак [Alarm.oneShot].
 */
object AlarmLegacyMigration {

    /** Маска «каждый день»: понедельник … воскресенье. */
    const val EVERY_DAY_MASK = 0b1111111

    /**
     * Момент выпуска 1.1.2 (тег `v1.1.2`, 2027-01-02T10:49:08+03:00): с этого
     * момента будильник без даты и без дней недели — разовый.
     */
    val CUTOFF_MILLIS: Long = Instant.parse("2027-01-02T07:49:08Z").toEpochMilli()

    /** Будильник без даты и без дней недели, созданный до 1.1.2: он звонил ежедневно. */
    fun isLegacyDaily(daysMask: Int, dateEpochDay: Long?, createdAtMillis: Long): Boolean =
        dateEpochDay == null && daysMask == 0 && createdAtMillis < CUTOFF_MILLIS

    /** Пометить старый будильник как ежедневный; остальные не трогать. */
    fun apply(alarm: Alarm): Alarm =
        if (!isLegacyDaily(alarm.daysMask, alarm.dateEpochDay, alarm.createdAtMillis)) alarm
        else alarm.copy(daysMask = EVERY_DAY_MASK, oneShot = false)
}