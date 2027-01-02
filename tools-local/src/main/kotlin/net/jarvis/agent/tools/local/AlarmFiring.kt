package net.jarvis.agent.tools.local

import java.time.LocalDateTime

/** Что делать с будильником после срабатывания. */
sealed class AlarmAfterFire {
    /** Повторяющийся: поставить следующее срабатывание, в базе ничего не менять. */
    data class Reschedule(val alarm: Alarm) : AlarmAfterFire()

    /** Разовый: выключить, следующего срабатывания нет. */
    data class Disable(val alarm: Alarm) : AlarmAfterFire()

    /** Будильника нет или он уже выключен. */
    object Ignore : AlarmAfterFire()
}

/**
 * Правила после срабатывания будильника (блок 17, уточнено в блоке 20 и 21):
 * повторяющийся переставляется на следующее срабатывание, разовый выключается.
 *
 * Повторяющийся — будильник с днями недели (`daysMask != 0`: «каждый день» —
 * 0b1111111, «по будням» — 0b0011111) и старый будильник 1.1.0/1.1.1 без даты,
 * без дней недели и без признака [Alarm.oneShot] (он звонил ежедневно).
 * Разовый — будильник с датой и будильник «просто на время» с явным признаком
 * `oneShot` («на 7 утра», «через минуту»): он звонит один раз и выключается.
 */
object AlarmFiring {

    fun afterFire(alarm: Alarm?): AlarmAfterFire = when {
        alarm == null || !alarm.enabled -> AlarmAfterFire.Ignore
        alarm.dateEpochDay != null -> AlarmAfterFire.Disable(alarm.copy(enabled = false))
        alarm.daysMask != 0 -> AlarmAfterFire.Reschedule(alarm)
        alarm.oneShot -> AlarmAfterFire.Disable(alarm.copy(enabled = false))
        else -> AlarmAfterFire.Reschedule(alarm)
    }

    /** Применить правило к хранилищу и планировщику. Возвращает, что сделано. */
    suspend fun persist(alarmId: Long, store: LocalStore, scheduler: AlarmScheduler): AlarmAfterFire {
        val alarm = store.alarm(alarmId) ?: return AlarmAfterFire.Ignore
        return when (val plan = afterFire(alarm)) {
            is AlarmAfterFire.Reschedule -> {
                scheduler.scheduleAlarm(plan.alarm)
                plan
            }
            is AlarmAfterFire.Disable -> {
                store.updateAlarm(plan.alarm)
                scheduler.cancelAlarm(plan.alarm.id)
                plan
            }
            AlarmAfterFire.Ignore -> plan
        }
    }
}

/** Кодирование будильника в строку кэша расписания (защищённое хранилище устройства). */
object AlarmCacheCodec {
    private const val SEP = "\t"

    fun encode(alarm: Alarm): String = listOf(
        alarm.id.toString(),
        alarm.hour.toString(),
        alarm.minute.toString(),
        alarm.enabled.toString(),
        alarm.daysMask.toString(),
        alarm.dateEpochDay?.toString() ?: "",
        alarm.skipEpochDay?.toString() ?: "",
        alarm.createdAtMillis.toString(),
        alarm.label.replace('\t', ' ').replace('\n', ' '),
        alarm.oneShot.toString(),
    ).joinToString(SEP)

    fun decode(text: String): Alarm? {
        val p = text.split(SEP, limit = 10)
        if (p.size < 9) return null
        val id = p[0].toLongOrNull() ?: return null
        val hour = p[1].toIntOrNull() ?: return null
        val minute = p[2].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return Alarm(
            id = id,
            hour = hour,
            minute = minute,
            enabled = p[3].toBooleanStrictOrNull() ?: true,
            daysMask = p[4].toIntOrNull() ?: 0,
            dateEpochDay = p[5].toLongOrNull(),
            skipEpochDay = p[6].toLongOrNull(),
            createdAtMillis = p[7].toLongOrNull() ?: 0L,
            label = p[8],
            // Старые строки кэша признака не содержат: такой будильник — не разовый.
            oneShot = p.getOrNull(9)?.toBooleanStrictOrNull() ?: false,
        )
    }
}

/** Что поднять после перезагрузки: включённые будильники с будущим срабатыванием. */
object AlarmBootRestore {
    fun due(alarms: List<Alarm>, now: LocalDateTime): List<Alarm> =
        alarms.filter { alarm -> alarm.enabled && AlarmRules.nextOccurrence(alarm, now) != null }
}
