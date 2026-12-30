package net.jarvis.agent.tools.local.db

import net.jarvis.agent.core.Journal
import net.jarvis.agent.core.JournalEntry
import net.jarvis.agent.tools.local.Alarm
import net.jarvis.agent.tools.local.ListItem
import net.jarvis.agent.tools.local.LocalStore
import net.jarvis.agent.tools.local.Note
import net.jarvis.agent.tools.local.Reminder
import net.jarvis.agent.tools.local.TaskItem
import net.jarvis.agent.tools.local.TimerItem

class RoomLocalStore(private val dao: JarvisDao) : LocalStore {

    override suspend fun alarms(): List<Alarm> = dao.alarms().map { it.toModel() }

    override suspend fun alarm(id: Long): Alarm? = dao.alarm(id)?.toModel()

    override suspend fun addAlarm(alarm: Alarm): Alarm {
        val id = dao.insertAlarm(alarm.toEntity())
        return alarm.copy(id = id)
    }

    override suspend fun updateAlarm(alarm: Alarm): Boolean = dao.updateAlarm(alarm.toEntity()) > 0

    override suspend fun removeAlarm(id: Long): Boolean = dao.deleteAlarm(id) > 0

    override suspend fun timers(): List<TimerItem> = dao.timers().map { it.toModel() }

    override suspend fun timer(id: Long): TimerItem? = dao.timer(id)?.toModel()

    override suspend fun addTimer(timer: TimerItem): TimerItem {
        val id = dao.insertTimer(timer.toEntity())
        return timer.copy(id = id)
    }

    override suspend fun updateTimer(timer: TimerItem): Boolean = dao.updateTimer(timer.toEntity()) > 0

    override suspend fun reminders(): List<Reminder> = dao.reminders().map { it.toModel() }

    override suspend fun reminder(id: Long): Reminder? = dao.reminder(id)?.toModel()

    override suspend fun addReminder(reminder: Reminder): Reminder {
        val id = dao.insertReminder(reminder.toEntity())
        return reminder.copy(id = id)
    }

    override suspend fun updateReminder(reminder: Reminder): Boolean = dao.updateReminder(reminder.toEntity()) > 0

    override suspend fun removeReminder(id: Long): Boolean = dao.deleteReminder(id) > 0

    override suspend fun notes(): List<Note> = dao.notes().map { it.toModel() }

    override suspend fun note(id: Long): Note? = dao.note(id)?.toModel()

    override suspend fun addNote(note: Note): Note {
        val id = dao.insertNote(note.toEntity())
        return note.copy(id = id)
    }

    override suspend fun updateNote(note: Note): Boolean = dao.updateNote(note.toEntity()) > 0

    override suspend fun removeNote(id: Long): Boolean = dao.deleteNote(id) > 0

    override suspend fun tasks(): List<TaskItem> = dao.tasks().map { it.toModel() }

    override suspend fun task(id: Long): TaskItem? = dao.task(id)?.toModel()

    override suspend fun addTask(task: TaskItem): TaskItem {
        val id = dao.insertTask(task.toEntity())
        return task.copy(id = id)
    }

    override suspend fun updateTask(task: TaskItem): Boolean = dao.updateTask(task.toEntity()) > 0

    override suspend fun removeTask(id: Long): Boolean = dao.deleteTask(id) > 0

    override suspend fun listItems(listName: String): List<ListItem> = dao.listItems(listName).map { it.toModel() }

    override suspend fun allListItems(): List<ListItem> = dao.allListItems().map { it.toModel() }

    override suspend fun listItem(id: Long): ListItem? = dao.listItem(id)?.toModel()

    override suspend fun addListItem(item: ListItem): ListItem {
        val id = dao.insertListItem(item.toEntity())
        return item.copy(id = id)
    }

    override suspend fun updateListItem(item: ListItem): Boolean = dao.updateListItem(item.toEntity()) > 0

    override suspend fun removeListItem(id: Long): Boolean = dao.deleteListItem(id) > 0

    override suspend fun clearList(listName: String): Int = dao.clearList(listName)

    override suspend fun listNames(): List<String> {
        val created = dao.lists().map { it.name }
        val used = dao.allListItems().map { it.listName }
        return (created + used).distinct().sorted()
    }

    override suspend fun createList(name: String): Boolean {
        if (name.isBlank()) return false
        if (dao.listByName(name) != null) return false
        if (dao.listItems(name).isNotEmpty()) return false
        dao.insertList(ListEntity(id = 0L, name = name, createdAtMillis = 0L))
        return true
    }
}

private fun AlarmEntity.toModel() = Alarm(
    id = id,
    hour = hour,
    minute = minute,
    enabled = enabled,
    daysMask = daysMask,
    label = label,
    dateEpochDay = dateEpochDay,
    skipEpochDay = skipEpochDay,
    createdAtMillis = createdAtMillis,
)

private fun Alarm.toEntity() = AlarmEntity(
    id = id,
    hour = hour,
    minute = minute,
    enabled = enabled,
    daysMask = daysMask,
    label = label,
    dateEpochDay = dateEpochDay,
    skipEpochDay = skipEpochDay,
    createdAtMillis = createdAtMillis,
)

private fun TimerEntity.toModel() = TimerItem(
    id = id,
    durationMillis = durationMillis,
    startedAtMillis = startedAtMillis,
    endsAtMillis = endsAtMillis,
    label = label,
    active = active,
)

private fun TimerItem.toEntity() = TimerEntity(
    id = id,
    durationMillis = durationMillis,
    startedAtMillis = startedAtMillis,
    endsAtMillis = endsAtMillis,
    label = label,
    active = active,
)

private fun ReminderEntity.toModel() = Reminder(
    id = id,
    triggerAtMillis = triggerAtMillis,
    text = text,
    done = done,
    createdAtMillis = createdAtMillis,
)

private fun Reminder.toEntity() = ReminderEntity(
    id = id,
    triggerAtMillis = triggerAtMillis,
    text = text,
    done = done,
    createdAtMillis = createdAtMillis,
)

private fun NoteEntity.toModel() = Note(id = id, text = text, createdAtMillis = createdAtMillis)

private fun Note.toEntity() = NoteEntity(id = id, text = text, createdAtMillis = createdAtMillis)

private fun TaskEntity.toModel() = TaskItem(
    id = id,
    text = text,
    dueAtMillis = dueAtMillis,
    done = done,
    createdAtMillis = createdAtMillis,
)

private fun TaskItem.toEntity() = TaskEntity(
    id = id,
    text = text,
    dueAtMillis = dueAtMillis,
    done = done,
    createdAtMillis = createdAtMillis,
)

private fun ListItemEntity.toModel() = ListItem(
    id = id,
    listName = listName,
    text = text,
    checked = checked,
    createdAtMillis = createdAtMillis,
)

private fun ListItem.toEntity() = ListItemEntity(
    id = id,
    listName = listName,
    text = text,
    checked = checked,
    createdAtMillis = createdAtMillis,
)

/** Журнал действий агента в той же базе, что и локальные данные. */
class RoomJournal(private val dao: JarvisDao) : Journal {

    override suspend fun record(entry: JournalEntry): JournalEntry {
        val id = dao.insertJournal(
            JournalEntity(
                id = 0L,
                timestampMillis = entry.timestampMillis,
                utteranceId = entry.utteranceId,
                phrase = entry.phrase,
                parse = entry.parse,
                confidence = entry.confidence,
                level = entry.level,
                decision = entry.decision,
                result = entry.result,
            ),
        )
        return entry.copy(id = id)
    }

    override suspend fun recent(limit: Int): List<JournalEntry> = dao.recentJournal(limit).map { it.toEntry() }

    override suspend fun size(): Int = dao.journalSize()

    override suspend fun forgetLast(exceptUtteranceId: String?): List<JournalEntry> {
        val last = dao.lastForeignJournal(exceptUtteranceId) ?: return emptyList()
        val removed = dao.journalByUtterance(last.utteranceId).map { it.toEntry() }
        dao.deleteJournalByUtterance(last.utteranceId)
        return removed
    }
}

private fun JournalEntity.toEntry() = JournalEntry(
    id = id,
    timestampMillis = timestampMillis,
    utteranceId = utteranceId,
    phrase = phrase,
    parse = parse,
    confidence = confidence,
    level = level,
    decision = decision,
    result = result,
)
