package net.jarvis.agent.tools.local

/**
 * Свои будильники, таймеры и напоминания: системные часы не дают
 * ни перечислить, ни удалить будильник через интенты (spec §3).
 */
data class Alarm(
    val id: Long = 0L,
    val hour: Int,
    val minute: Int,
    val enabled: Boolean = true,
    /** Битовая маска дней недели: 1 — понедельник … 64 — воскресенье. 0 — разовый. */
    val daysMask: Int = 0,
    val label: String = "",
    /** Разовый будильник на конкретную дату. */
    val dateEpochDay: Long? = null,
    /** Пропустить ближайшее срабатывание в этот день. */
    val skipEpochDay: Long? = null,
    val createdAtMillis: Long = 0L,
    /**
     * Явный признак разового будильника без даты (блок 21, M7). Без даты, без дней
     * недели и без этого признака остаются только старые ежедневные будильники
     * 1.1.0/1.1.1 — они звонили каждый день.
     */
    val oneShot: Boolean = false,
)

data class TimerItem(
    val id: Long = 0L,
    val durationMillis: Long,
    val startedAtMillis: Long,
    val endsAtMillis: Long,
    val label: String = "",
    val active: Boolean = true,
)

data class Reminder(
    val id: Long = 0L,
    val triggerAtMillis: Long,
    val text: String,
    val done: Boolean = false,
    val createdAtMillis: Long = 0L,
)

data class Note(
    val id: Long = 0L,
    val text: String,
    val createdAtMillis: Long = 0L,
)

data class TaskItem(
    val id: Long = 0L,
    val text: String,
    val dueAtMillis: Long? = null,
    val done: Boolean = false,
    val createdAtMillis: Long = 0L,
)

data class ListItem(
    val id: Long = 0L,
    val listName: String,
    val text: String,
    val checked: Boolean = false,
    val createdAtMillis: Long = 0L,
)
