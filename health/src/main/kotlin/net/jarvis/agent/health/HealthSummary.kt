package net.jarvis.agent.health

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Тексты для голоса и экрана настроек: чистые функции, проверяются на JVM. */
object HealthSummary {

    private val clock: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun stepsText(steps: Long): String = "За сегодня шагов: " + steps + "."

    fun caloriesText(kilocalories: Double): String =
        "За сегодня сожжено " + Math.round(kilocalories) + " ккал."

    fun sleepText(night: SleepNight, zone: ZoneId): String =
        "Последний сон: " + durationText(night.endMillis - night.startMillis) +
            ", с " + clockText(night.startMillis, zone) + " до " + clockText(night.endMillis, zone) + "."

    fun heartRateText(summary: HeartRateSummary): String =
        "Пульс за сегодня: в среднем " + summary.average + " уд/мин, от " + summary.min +
            " до " + summary.max + ", измерений: " + summary.samples + "."

    fun statusText(status: HealthStatus): String = when (status) {
        HealthStatus.READY -> "Health Connect подключён: шаги, калории, сон и пульс читаются."
        HealthStatus.NO_PERMISSIONS -> "Health Connect установлен, но разрешения не выданы."
        HealthStatus.UPDATE_REQUIRED -> "Health Connect нужно обновить: без обновления данные не читаются."
        HealthStatus.NOT_INSTALLED -> "Health Connect не установлен: данные здоровья недоступны."
    }

    fun durationText(millis: Long): String {
        val totalMinutes = (millis / 60_000L).coerceAtLeast(0L)
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        if (hours <= 0L) return minutes.toString() + " мин"
        if (minutes == 0L) return hours.toString() + " ч"
        return hours.toString() + " ч " + minutes.toString() + " мин"
    }

    fun clockText(millis: Long, zone: ZoneId): String =
        clock.format(Instant.ofEpochMilli(millis).atZone(zone))
}
