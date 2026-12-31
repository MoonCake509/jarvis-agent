package net.jarvis.agent.tools.local

import java.time.LocalDateTime
import java.util.Locale

/** Русские подписи времени и длительности без локализованных форматтеров. */
object TimeFormat {

    private val months = listOf(
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря",
    )

    fun time(hour: Int, minute: Int): String = String.format(Locale.US, "%d:%02d", hour, minute)

    fun duration(millis: Long): String {
        if (millis <= 0L) return "0 минут"
        val totalSeconds = millis / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        val parts = mutableListOf<String>()
        if (hours > 0) parts += hours.toString() + " " + plural(hours, "час", "часа", "часов")
        if (minutes > 0) parts += minutes.toString() + " " + plural(minutes, "минуту", "минуты", "минут")
        if (hours == 0L && minutes == 0L && seconds > 0) {
            parts += seconds.toString() + " " + plural(seconds, "секунду", "секунды", "секунд")
        }
        return parts.joinToString(" ")
    }

    fun dateTime(at: LocalDateTime, now: LocalDateTime): String {
        val date = at.toLocalDate()
        val today = now.toLocalDate()
        val day = when {
            date == today -> "сегодня"
            date == today.plusDays(1) -> "завтра"
            date == today.plusDays(2) -> "послезавтра"
            else -> date.dayOfMonth.toString() + " " + months[date.monthValue - 1]
        }
        return day + " в " + time(at.hour, at.minute)
    }

    private fun plural(value: Long, one: String, few: String, many: String): String {
        val mod100 = value % 100L
        val mod10 = value % 10L
        return when {
            mod100 in 11L..14L -> many
            mod10 == 1L -> one
            mod10 in 2L..4L -> few
            else -> many
        }
    }
}
