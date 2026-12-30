package net.jarvis.agent.tools.local.db

/**
 * Двойник JarvisDao для JVM-тестов: те же таблицы в памяти с поведением Room
 * (автоинкремент id, @Update по существующему id, REPLACE по уникальному
 * remoteId в sync_meta). Room в JVM не поднимаем, а корректность SQL запросов
 * DAO проверяет KSP при сборке. Строки кладутся напрямую в таблицы без меток
 * синхронизации — это позволяет проверять и «старые» данные без sync_meta.
 */
class FakeJarvisDao : JarvisDao {

    private class Table<T>(private val idOf: (T) -> Long, private val withId: (T, Long) -> T) {
        val rows = LinkedHashMap<Long, T>()
        private var seq = 0L

        fun insert(entity: T): Long {
            val given = idOf(entity)
            val id = if (given == 0L) seq + 1 else given
            if (id > seq) seq = id
            rows[id] = withId(entity, id)
            return id
        }

        fun update(entity: T): Int {
            val id = idOf(entity)
            if (!rows.containsKey(id)) return 0
            rows[id] = entity
            return 1
        }

        fun delete(id: Long): Int = if (rows.remove(id) != null) 1 else 0

        fun get(id: Long): T? = rows[id]

        fun all(): List<T> = rows.values.toList()
    }

    private val alarms = Table<AlarmEntity>({ it.id }, { e, id -> e.copy(id = id) })
    private val timers = Table<TimerEntity>({ it.id }, { e, id -> e.copy(id = id) })
    private val reminders = Table<ReminderEntity>({ it.id }, { e, id -> e.copy(id = id) })
    private val notes = Table<NoteEntity>({ it.id }, { e, id -> e.copy(id = id) })
    private val tasks = Table<TaskEntity>({ it.id }, { e, id -> e.copy(id = id) })
    private val listItems = Table<ListItemEntity>({ it.id }, { e, id -> e.copy(id = id) })
    private val lists = Table<ListEntity>({ it.id }, { e, id -> e.copy(id = id) })
    private val journal = Table<JournalEntity>({ it.id }, { e, id -> e.copy(id = id) })
    private val syncMeta = LinkedHashMap<Pair<String, Long>, SyncMetaEntity>()

    // --- alarms ---

    override suspend fun alarms(): List<AlarmEntity> = alarms.all().sortedWith(compareBy({ it.hour }, { it.minute }, { it.id }))

    override suspend fun alarm(id: Long): AlarmEntity? = alarms.get(id)

    override suspend fun insertAlarm(entity: AlarmEntity): Long = alarms.insert(entity)

    override suspend fun updateAlarm(entity: AlarmEntity): Int = alarms.update(entity)

    override suspend fun deleteAlarm(id: Long): Int = alarms.delete(id)

    // --- timers ---

    override suspend fun timers(): List<TimerEntity> = timers.all().sortedBy { it.id }

    override suspend fun timer(id: Long): TimerEntity? = timers.get(id)

    override suspend fun insertTimer(entity: TimerEntity): Long = timers.insert(entity)

    override suspend fun updateTimer(entity: TimerEntity): Int = timers.update(entity)

    // --- reminders ---

    override suspend fun reminders(): List<ReminderEntity> =
        reminders.all().sortedWith(compareBy({ it.triggerAtMillis }, { it.id }))

    override suspend fun reminder(id: Long): ReminderEntity? = reminders.get(id)

    override suspend fun insertReminder(entity: ReminderEntity): Long = reminders.insert(entity)

    override suspend fun updateReminder(entity: ReminderEntity): Int = reminders.update(entity)

    override suspend fun deleteReminder(id: Long): Int = reminders.delete(id)

    // --- notes ---

    override suspend fun notes(): List<NoteEntity> = notes.all().sortedBy { it.id }

    override suspend fun note(id: Long): NoteEntity? = notes.get(id)

    override suspend fun insertNote(entity: NoteEntity): Long = notes.insert(entity)

    override suspend fun updateNote(entity: NoteEntity): Int = notes.update(entity)

    override suspend fun deleteNote(id: Long): Int = notes.delete(id)

    // --- tasks ---

    override suspend fun tasks(): List<TaskEntity> = tasks.all().sortedBy { it.id }

    override suspend fun task(id: Long): TaskEntity? = tasks.get(id)

    override suspend fun insertTask(entity: TaskEntity): Long = tasks.insert(entity)

    override suspend fun updateTask(entity: TaskEntity): Int = tasks.update(entity)

    override suspend fun deleteTask(id: Long): Int = tasks.delete(id)

    // --- list items ---

    override suspend fun listItems(listName: String): List<ListItemEntity> =
        listItems.all().filter { it.listName == listName }.sortedBy { it.id }

    override suspend fun allListItems(): List<ListItemEntity> = listItems.all().sortedBy { it.id }

    override suspend fun listItem(id: Long): ListItemEntity? = listItems.get(id)

    override suspend fun insertListItem(entity: ListItemEntity): Long = listItems.insert(entity)

    override suspend fun updateListItem(entity: ListItemEntity): Int = listItems.update(entity)

    override suspend fun deleteListItem(id: Long): Int = listItems.delete(id)

    override suspend fun clearList(listName: String): Int {
        val ids = listItems.all().filter { it.listName == listName }.map { it.id }
        ids.forEach { listItems.delete(it) }
        return ids.size
    }

    // --- lists ---

    override suspend fun lists(): List<ListEntity> = lists.all().sortedBy { it.name }

    override suspend fun listByName(name: String): ListEntity? = lists.all().firstOrNull { it.name == name }

    override suspend fun list(id: Long): ListEntity? = lists.get(id)

    override suspend fun insertList(entity: ListEntity): Long = lists.insert(entity)

    override suspend fun updateList(entity: ListEntity): Int = lists.update(entity)

    override suspend fun deleteList(name: String): Int {
        val ids = lists.all().filter { it.name == name }.map { it.id }
        ids.forEach { lists.delete(it) }
        return ids.size
    }

    override suspend fun deleteListById(id: Long): Int = lists.delete(id)

    // --- journal ---

    override suspend fun insertJournal(entity: JournalEntity): Long = journal.insert(entity)

    override suspend fun upsertJournal(entity: JournalEntity) {
        journal.rows[entity.id] = entity
    }

    override suspend fun journalEntry(id: Long): JournalEntity? = journal.get(id)

    override suspend fun journalIds(): List<Long> = journal.all().map { it.id }.sorted()

    override suspend fun deleteJournal(id: Long): Int = journal.delete(id)

    override suspend fun recentJournal(limit: Int): List<JournalEntity> =
        journal.all().sortedByDescending { it.id }.take(limit)

    override suspend fun journalSize(): Int = journal.rows.size

    override suspend fun lastForeignJournal(except: String?): JournalEntity? =
        journal.all().filter { except == null || it.utteranceId != except }.sortedByDescending { it.id }.firstOrNull()

    override suspend fun journalByUtterance(utteranceId: String): List<JournalEntity> =
        journal.all().filter { it.utteranceId == utteranceId }.sortedByDescending { it.id }

    override suspend fun deleteJournalByUtterance(utteranceId: String): Int {
        val ids = journal.all().filter { it.utteranceId == utteranceId }.map { it.id }
        ids.forEach { journal.delete(it) }
        return ids.size
    }

    // --- sync_meta ---

    override suspend fun syncMeta(type: String, localId: Long): SyncMetaEntity? = syncMeta[type to localId]

    override suspend fun syncMetaByRemote(remoteId: String): SyncMetaEntity? =
        syncMeta.values.firstOrNull { it.remoteId == remoteId }

    override suspend fun syncMetaByType(type: String): List<SyncMetaEntity> =
        syncMeta.values.filter { it.type == type }.sortedBy { it.localId }

    override suspend fun dirtySyncMeta(limit: Int): List<SyncMetaEntity> =
        syncMeta.values
            .filter { it.dirty }
            .sortedWith(compareBy({ it.localUpdatedAtMillis }, { it.type }, { it.localId }))
            .take(limit)

    override suspend fun upsertSyncMeta(entity: SyncMetaEntity) {
        // REPLACE: уникальный индекс по remoteId вытесняет прежнюю строку с тем же remoteId.
        val sameRemote = syncMeta.values.firstOrNull {
            it.remoteId == entity.remoteId && (it.type != entity.type || it.localId != entity.localId)
        }
        if (sameRemote != null) syncMeta.remove(sameRemote.type to sameRemote.localId)
        syncMeta[entity.type to entity.localId] = entity
    }

    override suspend fun deleteSyncMeta(type: String, localId: Long) {
        syncMeta.remove(type to localId)
    }
}
