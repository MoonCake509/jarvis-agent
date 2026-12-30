package net.jarvis.agent.tools.local

/**
 * Хранилище локальных данных. Реализации: Room на телефоне и
 * InMemoryLocalStore для тестов. Интерфейс не знает про Android.
 */
interface LocalStore {

    suspend fun alarms(): List<Alarm>
    suspend fun alarm(id: Long): Alarm?
    suspend fun addAlarm(alarm: Alarm): Alarm
    suspend fun updateAlarm(alarm: Alarm): Boolean
    suspend fun removeAlarm(id: Long): Boolean

    suspend fun timers(): List<TimerItem>
    suspend fun timer(id: Long): TimerItem?
    suspend fun addTimer(timer: TimerItem): TimerItem
    suspend fun updateTimer(timer: TimerItem): Boolean

    suspend fun reminders(): List<Reminder>
    suspend fun reminder(id: Long): Reminder?
    suspend fun addReminder(reminder: Reminder): Reminder
    suspend fun updateReminder(reminder: Reminder): Boolean
    suspend fun removeReminder(id: Long): Boolean

    suspend fun notes(): List<Note>
    suspend fun note(id: Long): Note?
    suspend fun addNote(note: Note): Note
    suspend fun updateNote(note: Note): Boolean
    suspend fun removeNote(id: Long): Boolean

    suspend fun tasks(): List<TaskItem>
    suspend fun task(id: Long): TaskItem?
    suspend fun addTask(task: TaskItem): TaskItem
    suspend fun updateTask(task: TaskItem): Boolean
    suspend fun removeTask(id: Long): Boolean

    suspend fun listItems(listName: String): List<ListItem>
    suspend fun allListItems(): List<ListItem>
    suspend fun listItem(id: Long): ListItem?
    suspend fun addListItem(item: ListItem): ListItem
    suspend fun updateListItem(item: ListItem): Boolean
    suspend fun removeListItem(id: Long): Boolean
    suspend fun clearList(listName: String): Int

    /** Имена списков: созданные и те, в которых есть пункты. */
    suspend fun listNames(): List<String>

    /** Пустой список с именем; false — такой список уже есть. */
    suspend fun createList(name: String): Boolean
}

class InMemoryLocalStore : LocalStore {

    private val alarms = LinkedHashMap<Long, Alarm>()
    private val timers = LinkedHashMap<Long, TimerItem>()
    private val reminders = LinkedHashMap<Long, Reminder>()
    private val notes = LinkedHashMap<Long, Note>()
    private val tasks = LinkedHashMap<Long, TaskItem>()
    private val listItems = LinkedHashMap<Long, ListItem>()
    private val lists = LinkedHashSet<String>()
    private var nextId = 1L

    private fun nextId(): Long = nextId++

    override suspend fun alarms(): List<Alarm> = alarms.values.toList()

    override suspend fun alarm(id: Long): Alarm? = alarms[id]

    override suspend fun addAlarm(alarm: Alarm): Alarm {
        val stored = alarm.copy(id = nextId())
        alarms[stored.id] = stored
        return stored
    }

    override suspend fun updateAlarm(alarm: Alarm): Boolean {
        if (!alarms.containsKey(alarm.id)) return false
        alarms[alarm.id] = alarm
        return true
    }

    override suspend fun removeAlarm(id: Long): Boolean = alarms.remove(id) != null

    override suspend fun timers(): List<TimerItem> = timers.values.toList()

    override suspend fun timer(id: Long): TimerItem? = timers[id]

    override suspend fun addTimer(timer: TimerItem): TimerItem {
        val stored = timer.copy(id = nextId())
        timers[stored.id] = stored
        return stored
    }

    override suspend fun updateTimer(timer: TimerItem): Boolean {
        if (!timers.containsKey(timer.id)) return false
        timers[timer.id] = timer
        return true
    }

    override suspend fun reminders(): List<Reminder> = reminders.values.toList()

    override suspend fun reminder(id: Long): Reminder? = reminders[id]

    override suspend fun addReminder(reminder: Reminder): Reminder {
        val stored = reminder.copy(id = nextId())
        reminders[stored.id] = stored
        return stored
    }

    override suspend fun updateReminder(reminder: Reminder): Boolean {
        if (!reminders.containsKey(reminder.id)) return false
        reminders[reminder.id] = reminder
        return true
    }

    override suspend fun removeReminder(id: Long): Boolean = reminders.remove(id) != null

    override suspend fun notes(): List<Note> = notes.values.toList()

    override suspend fun note(id: Long): Note? = notes[id]

    override suspend fun addNote(note: Note): Note {
        val stored = note.copy(id = nextId())
        notes[stored.id] = stored
        return stored
    }

    override suspend fun updateNote(note: Note): Boolean {
        if (!notes.containsKey(note.id)) return false
        notes[note.id] = note
        return true
    }

    override suspend fun removeNote(id: Long): Boolean = notes.remove(id) != null

    override suspend fun tasks(): List<TaskItem> = tasks.values.toList()

    override suspend fun task(id: Long): TaskItem? = tasks[id]

    override suspend fun addTask(task: TaskItem): TaskItem {
        val stored = task.copy(id = nextId())
        tasks[stored.id] = stored
        return stored
    }

    override suspend fun updateTask(task: TaskItem): Boolean {
        if (!tasks.containsKey(task.id)) return false
        tasks[task.id] = task
        return true
    }

    override suspend fun removeTask(id: Long): Boolean = tasks.remove(id) != null

    override suspend fun listItems(listName: String): List<ListItem> =
        listItems.values.filter { it.listName == listName }

    override suspend fun allListItems(): List<ListItem> = listItems.values.toList()

    override suspend fun listItem(id: Long): ListItem? = listItems[id]

    override suspend fun addListItem(item: ListItem): ListItem {
        val stored = item.copy(id = nextId())
        listItems[stored.id] = stored
        lists += stored.listName
        return stored
    }

    override suspend fun updateListItem(item: ListItem): Boolean {
        if (!listItems.containsKey(item.id)) return false
        listItems[item.id] = item
        return true
    }

    override suspend fun removeListItem(id: Long): Boolean = listItems.remove(id) != null

    override suspend fun clearList(listName: String): Int {
        val ids = listItems.values.filter { it.listName == listName }.map { it.id }
        ids.forEach { listItems.remove(it) }
        return ids.size
    }

    override suspend fun listNames(): List<String> =
        (lists + listItems.values.map { it.listName }).distinct().sorted()

    override suspend fun createList(name: String): Boolean {
        if (name.isBlank()) return false
        if (lists.contains(name) || listItems.values.any { it.listName == name }) return false
        lists += name
        return true
    }
}
