package net.jarvis.agent.tools.local

import java.time.LocalDate
import java.time.LocalDateTime

/** Правила срабатывания будильника: разовый, ежедневный, по дням недели, пропуск дня. */
object AlarmRules {

    fun nextOccurrence(alarm: Alarm, now: LocalDateTime): LocalDateTime? {
        if (!alarm.enabled) return null

        if (alarm.dateEpochDay != null) {
            val date = LocalDate.ofEpochDay(alarm.dateEpochDay)
            if (alarm.skipEpochDay != null && alarm.skipEpochDay == alarm.dateEpochDay) return null
            val at = date.atTime(alarm.hour, alarm.minute)
            return if (at.isAfter(now)) at else null
        }

        if (alarm.daysMask == 0) {
            var at = now.toLocalDate().atTime(alarm.hour, alarm.minute)
            if (!at.isAfter(now)) at = at.plusDays(1)
            if (alarm.skipEpochDay != null && alarm.skipEpochDay == at.toLocalDate().toEpochDay()) return null
            return at
        }

        for (offset in 0..7) {
            val date = now.toLocalDate().plusDays(offset.toLong())
            val bit = 1 shl (date.dayOfWeek.value - 1)
            if (alarm.daysMask and bit == 0) continue
            if (alarm.skipEpochDay != null && alarm.skipEpochDay == date.toEpochDay()) continue
            val at = date.atTime(alarm.hour, alarm.minute)
            if (at.isAfter(now)) return at
        }
        return null
    }

    fun occursOn(alarm: Alarm, date: LocalDate, now: LocalDateTime): Boolean {
        if (!alarm.enabled) return false
        if (alarm.dateEpochDay != null) {
            if (alarm.dateEpochDay != date.toEpochDay()) return false
            return alarm.skipEpochDay != date.toEpochDay()
        }
        if (alarm.daysMask == 0) {
            val next = nextOccurrence(alarm, now) ?: return false
            return next.toLocalDate() == date
        }
        val bit = 1 shl (date.dayOfWeek.value - 1)
        if (alarm.daysMask and bit == 0) return false
        return alarm.skipEpochDay != date.toEpochDay()
    }
}
