package net.jarvis.agent.tools.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

@Dao
interface JarvisDao {

    @Query("SELECT * FROM alarms ORDER BY hour, minute, id")
    suspend fun alarms(): List<AlarmEntity>

    @Query("SELECT * FROM alarms WHERE id = :id")
    suspend fun alarm(id: Long): AlarmEntity?

    @Insert
    suspend fun insertAlarm(entity: AlarmEntity): Long

    @Update
    suspend fun updateAlarm(entity: AlarmEntity): Int

    @Query("DELETE FROM alarms WHERE id = :id")
    suspend fun deleteAlarm(id: Long): Int

    @Query("SELECT * FROM timers ORDER BY id")
    suspend fun timers(): List<TimerEntity>

    @Query("SELECT * FROM timers WHERE id = :id")
    suspend fun timer(id: Long): TimerEntity?

    @Insert
    suspend fun insertTimer(entity: TimerEntity): Long

    @Update
    suspend fun updateTimer(entity: TimerEntity): Int

    @Query("SELECT * FROM reminders ORDER BY triggerAtMillis, id")
    suspend fun reminders(): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE id = :id")
    suspend fun reminder(id: Long): ReminderEntity?

    @Insert
    suspend fun insertReminder(entity: ReminderEntity): Long

    @Update
    suspend fun updateReminder(entity: ReminderEntity): Int

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun deleteReminder(id: Long): Int

    @Query("SELECT * FROM notes ORDER BY id")
    suspend fun notes(): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun note(id: Long): NoteEntity?

    @Insert
    suspend fun insertNote(entity: NoteEntity): Long

    @Update
    suspend fun updateNote(entity: NoteEntity): Int

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteNote(id: Long): Int

    @Query("SELECT * FROM tasks ORDER BY id")
    suspend fun tasks(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun task(id: Long): TaskEntity?

    @Insert
    suspend fun insertTask(entity: TaskEntity): Long

    @Update
    suspend fun updateTask(entity: TaskEntity): Int

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteTask(id: Long): Int

    @Query("SELECT * FROM list_items WHERE listName = :listName ORDER BY id")
    suspend fun listItems(listName: String): List<ListItemEntity>

    @Query("SELECT * FROM list_items ORDER BY id")
    suspend fun allListItems(): List<ListItemEntity>

    @Query("SELECT * FROM list_items WHERE id = :id")
    suspend fun listItem(id: Long): ListItemEntity?

    @Insert
    suspend fun insertListItem(entity: ListItemEntity): Long

    @Update
    suspend fun updateListItem(entity: ListItemEntity): Int

    @Query("DELETE FROM list_items WHERE id = :id")
    suspend fun deleteListItem(id: Long): Int

    @Query("DELETE FROM list_items WHERE listName = :listName")
    suspend fun clearList(listName: String): Int

    @Query("SELECT * FROM lists ORDER BY name")
    suspend fun lists(): List<ListEntity>

    @Query("SELECT * FROM lists WHERE name = :name")
    suspend fun listByName(name: String): ListEntity?

    @Query("SELECT * FROM lists WHERE id = :id")
    suspend fun list(id: Long): ListEntity?

    @Insert
    suspend fun insertList(entity: ListEntity): Long

    @Update
    suspend fun updateList(entity: ListEntity): Int

    @Query("DELETE FROM lists WHERE name = :name")
    suspend fun deleteList(name: String): Int

    @Query("DELETE FROM lists WHERE id = :id")
    suspend fun deleteListById(id: Long): Int

    @Insert
    suspend fun insertJournal(entity: JournalEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertJournal(entity: JournalEntity)

    @Query("SELECT * FROM journal WHERE id = :id")
    suspend fun journalEntry(id: Long): JournalEntity?

    @Query("SELECT id FROM journal ORDER BY id")
    suspend fun journalIds(): List<Long>

    @Query("DELETE FROM journal WHERE id = :id")
    suspend fun deleteJournal(id: Long): Int

    @Query("SELECT * FROM journal ORDER BY id DESC LIMIT :limit")
    suspend fun recentJournal(limit: Int): List<JournalEntity>

    @Query("SELECT COUNT(*) FROM journal")
    suspend fun journalSize(): Int

    @Query("SELECT * FROM journal WHERE (:except IS NULL OR utteranceId != :except) ORDER BY id DESC LIMIT 1")
    suspend fun lastForeignJournal(except: String?): JournalEntity?

    @Query("SELECT * FROM journal WHERE utteranceId = :utteranceId ORDER BY id DESC")
    suspend fun journalByUtterance(utteranceId: String): List<JournalEntity>

    @Query("DELETE FROM journal WHERE utteranceId = :utteranceId")
    suspend fun deleteJournalByUtterance(utteranceId: String): Int

    // --- метки синхронизации (sync v2) ---

    @Query("SELECT * FROM sync_meta WHERE type = :type AND localId = :localId")
    suspend fun syncMeta(type: String, localId: Long): SyncMetaEntity?

    @Query("SELECT * FROM sync_meta WHERE remoteId = :remoteId")
    suspend fun syncMetaByRemote(remoteId: String): SyncMetaEntity?

    @Query("SELECT * FROM sync_meta WHERE type = :type ORDER BY localId")
    suspend fun syncMetaByType(type: String): List<SyncMetaEntity>

    @Query("SELECT * FROM sync_meta WHERE dirty = 1 ORDER BY localUpdatedAtMillis ASC, type ASC, localId ASC LIMIT :limit")
    suspend fun dirtySyncMeta(limit: Int): List<SyncMetaEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncMeta(entity: SyncMetaEntity)

    @Query("DELETE FROM sync_meta WHERE type = :type AND localId = :localId")
    suspend fun deleteSyncMeta(type: String, localId: Long)
}
