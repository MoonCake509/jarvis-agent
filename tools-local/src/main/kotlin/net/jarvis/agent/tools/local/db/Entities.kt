package net.jarvis.agent.tools.local.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "alarms")
data class AlarmEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val hour: Int,
    val minute: Int,
    val enabled: Boolean,
    val daysMask: Int,
    val label: String,
    val dateEpochDay: Long?,
    val skipEpochDay: Long?,
    val createdAtMillis: Long,
    /** Явный признак разового будильника без даты (блок 21, M7). */
    @ColumnInfo(defaultValue = "0") val oneShot: Boolean,
)

@Entity(tableName = "timers")
data class TimerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val durationMillis: Long,
    val startedAtMillis: Long,
    val endsAtMillis: Long,
    val label: String,
    val active: Boolean,
)

@Entity(tableName = "reminders")
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val triggerAtMillis: Long,
    val text: String,
    val done: Boolean,
    val createdAtMillis: Long,
)

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val text: String,
    val createdAtMillis: Long,
)

@Entity(tableName = "tasks")
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val text: String,
    val dueAtMillis: Long?,
    val done: Boolean,
    val createdAtMillis: Long,
)

@Entity(tableName = "list_items")
data class ListItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val listName: String,
    val text: String,
    val checked: Boolean,
    val createdAtMillis: Long,
)

/** Список, созданный владельцем: пустой список без пунктов тоже существует. */
@Entity(tableName = "lists")
data class ListEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val createdAtMillis: Long,
)

@Entity(tableName = "journal")
data class JournalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestampMillis: Long,
    val utteranceId: String,
    val phrase: String,
    val parse: String,
    val confidence: Double,
    val level: Int,
    val decision: String,
    val result: String,
)

/**
 * Метка синхронизации локальной записи (блок 6, sync v2). Живёт и после
 * удаления самой строки: tombstone (deleted = true) должен доехать до сервера
 * и других устройств. Ключ — (type, localId), где type — wire-имя типа
 * (note, journal, reminder, alarm, task, list). remoteId — идентификатор
 * записи на сервере: "<deviceId>:<type>:<localId>" для рождённых здесь.
 * dirty — есть неотправленные изменения, version/baseVersion — версии сервера,
 * lastPushedHash — хэш последней отправленной полезной нагрузки.
 */
@Entity(
    tableName = "sync_meta",
    primaryKeys = ["type", "localId"],
    indices = [Index(value = ["remoteId"], unique = true, name = "index_sync_meta_remoteId")],
)
data class SyncMetaEntity(
    val type: String,
    val localId: Long,
    val remoteId: String,
    val localUpdatedAtMillis: Long,
    val version: Long,
    val baseVersion: Long,
    val dirty: Boolean,
    val deleted: Boolean,
    val lastPushedHash: String,
)
