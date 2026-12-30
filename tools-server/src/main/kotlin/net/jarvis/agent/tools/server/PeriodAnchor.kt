package net.jarvis.agent.tools.server

import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.SystemClock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Якорная дата периода: сегодня, вчера, прошлая неделя или прошлый месяц.
 * Сервер считает период от этой даты, поэтому «за прошлый месяц» — это
 * честный прошлый месяц, а не текущий.
 */
object PeriodAnchor {

    fun today(clock: Clock = SystemClock): LocalDate =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(clock.nowMillis()), ZoneId.systemDefault()).toLocalDate()

    fun anchor(period: String, previous: Boolean, clock: Clock = SystemClock): String {
        val base = today(clock)
        if (!previous) return base.toString()
        return when (period) {
            "week" -> base.minusWeeks(1).toString()
            "year" -> base.minusYears(1).toString()
            else -> base.minusMonths(1).withDayOfMonth(1).toString()
        }
    }
}