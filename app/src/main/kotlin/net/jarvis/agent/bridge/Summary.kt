package net.jarvis.agent.bridge

import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.tools.local.AlarmRules
import net.jarvis.agent.tools.local.LocalStore
import net.jarvis.agent.tools.local.TimeFormat
import net.jarvis.agent.tools.system.BatteryReader
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Сводка главного экрана: что сейчас важно. */
data class SummaryUi(
    val title: String,
    val lines: List<String>,
    val details: List<String>,
)

/** Сводка из локальных данных и заряда батареи. */
class SummaryProvider(
    private val store: LocalStore,
    private val battery: BatteryReader,
    private val clock: Clock = SystemClock,
) {

    suspend fun build(): SummaryUi {
        val now = now()
        val alarms = store.alarms()
        val timers = store.timers().filter { it.active }
        val reminders = store.reminders().filter { !it.done }.sortedBy { it.triggerAtMillis }
        val notes = store.notes()

        val nextAlarm = alarms
            .mapNotNull { alarm -> AlarmRules.nextOccurrence(alarm, now)?.let { moment -> moment to alarm } }
            .minByOrNull { it.first }

        val title = when {
            nextAlarm != null -> "Будильник на " + TimeFormat.time(nextAlarm.second.hour, nextAlarm.second.minute)
            timers.isNotEmpty() -> "Таймер на " + TimeFormat.duration(timers.first().durationMillis)
            reminders.isNotEmpty() -> "Напоминание " + TimeFormat.dateTime(at(reminders.first().triggerAtMillis), now)
            else -> "Ничего не запланировано"
        }

        val lines = mutableListOf<String>()
        battery.read()?.let { status ->
            lines += "Заряд " + status.level + "%" + if (status.charging) ", заряжается" else ""
        }
        timers.forEach { timer -> lines += "Таймер на " + TimeFormat.duration(timer.durationMillis) }
        reminders.take(2).forEach { reminder -> lines += "Напомнить: " + reminder.text }

        val details = listOf(
            "Будильников: " + alarms.size,
            "Таймеров: " + timers.size,
            "Напоминаний: " + reminders.size,
            "Заметок: " + notes.size,
        )
        return SummaryUi(title = title, lines = lines, details = details)
    }

    private fun now(): LocalDateTime = at(clock.nowMillis())

    private fun at(millis: Long): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())
}
