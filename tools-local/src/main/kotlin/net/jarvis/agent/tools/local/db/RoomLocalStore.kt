package net.jarvis.agent.tools.local.db

import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.Journal
import net.jarvis.agent.core.JournalEntry
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.sync.SyncDevice
import net.jarvis.agent.sync.SyncEntityType
import net.jarvis.agent.tools.local.Alarm
import net.jarvis.agent.tools.local.ListItem
import net.jarvis.agent.tools.local.LocalStore
import net.jarvis.agent.tools.local.Note
import net.jarvis.agent.tools.local.Reminder
import net.jarvis.agent.tools.local.TaskItem
import net.jarvis.agent.tools.local.TimerItem

/**
 * Room-хранилище локальных данных. Каждое изменение синхронизируемых таблиц
 * помечается в sync_meta (dirty = true, время из clock): заметки, напоминания,
 * будильники, задачи, пункты списков, списки и журнал. Удаление строки оставляет
 * tombstone в sync_meta. Таймеры не синхронизируются — их не помечаем.
 * Параметры clock и deviceId необязательные, чтобы прежний вызов RoomLocalStore(dao) работал.
 */
class RoomLocalStore(
    private val dao: JarvisDao,
    private val clock: Clock = SystemClock,
    private val deviceId: String = SyncDevice.DEFAULT_ID,
) : LocalStore {

    private val sync = SyncMarker(dao, clock, deviceId)

    override suspend fun alarms(): List<Alarm> = dao.alarms().map { it.toModel() }

    override suspend fun alarm(id: Long): Alarm? = dao.alarm(id)?.toModel()

    override suspend fun addAlarm(alarm: Alarm): Alarm {
        val id = dao.insertAlarm(alarm.toEntity())
        sync.markDirty(SyncEntityType.ALARM, id)
        return alarm.copy(id = id)
    }

    override suspend fun updateAlarm(alarm: Alarm): Boolean {
        val changed = dao.updateAlarm(alarm.toEntity()) > 0
        if (changed) sync.markDirty(SyncEntityType.ALARM, alarm.id)
        return changed
    }

    override suspend fun removeAlarm(id: Long): Boolean {
        val removed = dao.deleteAlarm(id) > 0
        if (removed) sync.markDeleted(SyncEntityType.ALARM, id)
        return removed
    }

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
        sync.markDirty(SyncEntityType.REMINDER, id)
        return reminder.copy(id = id)
    }

    override suspend fun updateReminder(reminder: Reminder): Boolean {
        val changed = dao.updateReminder(reminder.toEntity()) > 0
        if (changed) sync.markDirty(SyncEntityType.REMINDER, reminder.id)
        return changed
    }

    override suspend fun removeReminder(id: Long): Boolean {
        val removed = dao.deleteReminder(id) > 0
        if (removed) sync.markDeleted(SyncEntityType.REMINDER, id)
        return removed
    }

    override suspend fun notes(): List<Note> = dao.notes().map { it.toModel() }

    override suspend fun note(id: Long): Note? = dao.note(id)?.toModel()

    override suspend fun addNote(note: Note): Note {
        val id = dao.insertNote(note.toEntity())
        sync.markDirty(SyncEntityType.NOTE, id)
        return note.copy(id = id)
    }

    override suspend fun updateNote(note: Note): Boolean {
        val changed = dao.updateNote(note.toEntity()) > 0
        if (changed) sync.markDirty(SyncEntityType.NOTE, note.id)
        return changed
    }

    override suspend fun removeNote(id: Long): Boolean {
        val removed = dao.deleteNote(id) > 0
        if (removed) sync.markDeleted(SyncEntityType.NOTE, id)
        return removed
    }

    override suspend fun tasks(): List<TaskItem> = dao.tasks().map { it.toModel() }

    override suspend fun task(id: Long): TaskItem? = dao.task(id)?.toModel()

    override suspend fun addTask(task: TaskItem): TaskItem {
        val id = dao.insertTask(task.toEntity())
        sync.markDirty(SyncEntityType.TASK, id)
        return task.copy(id = id)
    }

    override suspend fun updateTask(task: TaskItem): Boolean {
        val changed = dao.updateTask(task.toEntity()) > 0
        if (changed) sync.markDirty(SyncEntityType.TASK, task.id)
        return changed
    }

    override suspend fun removeTask(id: Long): Boolean {
        val removed = dao.deleteTask(id) > 0
        if (removed) sync.markDeleted(SyncEntityType.TASK, id)
        return removed
    }

    override suspend fun listItems(listName: String): List<ListItem> = dao.listItems(listName).map { it.toModel() }

    override suspend fun allListItems(): List<ListItem> = dao.allListItems().map { it.toModel() }

    override suspend fun listItem(id: Long): ListItem? = dao.listItem(id)?.toModel()

    override suspend fun addListItem(item: ListItem): ListItem {
        val id = dao.insertListItem(item.toEntity())
        sync.markDirty(SyncEntityType.LIST, id)
        return item.copy(id = id)
    }

    override suspend fun updateListItem(item: ListItem): Boolean {
        val changed = dao.updateListItem(item.toEntity()) > 0
        if (changed) sync.markDirty(SyncEntityType.LIST, item.id)
        return changed
    }

    override suspend fun removeListItem(id: Long): Boolean {
        val removed = dao.deleteListItem(id) > 0
        if (removed) sync.markDeleted(SyncEntityType.LIST, id)
        return removed
    }

    override suspend fun clearList(listName: String): Int {
        // Сначала запоминаем состав списка: каждый удалённый пункт — отдельный tombstone.
        val items = dao.listItems(listName)
        val cleared = dao.clearList(listName)
        if (cleared > 0) {
            for (item in items) sync.markDeleted(SyncEntityType.LIST, item.id)
        }
        return cleared
    }

    override suspend fun listNames(): List<String> {
        val created = dao.lists().map { it.name }
        val used = dao.allListItems().map { it.listName }
        return (created + used).distinct().sorted()
    }

    override suspend fun createList(name: String): Boolean {
        if (name.isBlank()) return false
        if (dao.listByName(name) != null) return false
        if (dao.listItems(name).isNotEmpty()) return false
        val id = dao.insertList(ListEntity(id = 0L, name = name, createdAtMillis = 0L))
        // Заголовок списка хранится в типе list под отрицательным localId.
        sync.markDirty(SyncEntityType.LIST, SyncLocalIds.listHeader(id))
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
    oneShot = oneShot,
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
    oneShot = oneShot,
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
class RoomJournal(
    private val dao: JarvisDao,
    private val clock: Clock = SystemClock,
    private val deviceId: String = SyncDevice.DEFAULT_ID,
) : Journal {

    private val sync = SyncMarker(dao, clock, deviceId)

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
        // Журнал только пополняется: каждая запись — новая синхронизируемая строка.
        sync.markDirty(SyncEntityType.JOURNAL, id)
        return entry.copy(id = id)
    }

    override suspend fun recent(limit: Int): List<JournalEntry> = dao.recentJournal(limit).map { it.toEntry() }

    override suspend fun size(): Int = dao.journalSize()

    override suspend fun forgetLast(exceptUtteranceId: String?): List<JournalEntry> {
        val last = dao.lastForeignJournal(exceptUtteranceId) ?: return emptyList()
        val removed = dao.journalByUtterance(last.utteranceId).map { it.toEntry() }
        dao.deleteJournalByUtterance(last.utteranceId)
        // Забытые записи тоже удаляются на сервере и других устройствах — tombstone.
        for (entry in removed) sync.markDeleted(SyncEntityType.JOURNAL, entry.id)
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
