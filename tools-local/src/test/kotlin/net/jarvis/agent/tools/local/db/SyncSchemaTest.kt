package net.jarvis.agent.tools.local.db

import androidx.room.Database
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue
import net.jarvis.agent.sync.SyncEntityType
import net.jarvis.agent.tools.local.AlarmLegacyMigration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Сверка миграции 2 → 3 с SyncMetaEntity и проверка правил идентификаторов и payload. */
class SyncSchemaTest {

    @Test
    fun syncMetaEntityFieldsMatchMigrationSql() {
        val fields = SyncMetaEntity::class.java.declaredFields.filter { !it.isSynthetic }
        assertEquals(
            setOf(
                "type",
                "localId",
                "remoteId",
                "localUpdatedAtMillis",
                "version",
                "baseVersion",
                "dirty",
                "deleted",
                "lastPushedHash",
            ),
            fields.map { it.name }.toSet(),
        )
        for (field in fields) {
            val sqlType = when (field.type) {
                Long::class.javaPrimitiveType, Boolean::class.javaPrimitiveType -> "INTEGER"
                String::class.java -> "TEXT"
                else -> throw AssertionError("неожиданный тип поля " + field.name + ": " + field.type)
            }
            assertTrue(
                "в SQL миграции нет колонки " + field.name + " типа " + sqlType,
                JarvisSchema.CREATE_SYNC_META.contains("`" + field.name + "` " + sqlType + " NOT NULL"),
            )
        }
    }

    @Test
    fun migrationSqlDeclaresCompositePrimaryKeyAndUniqueRemoteIdIndex() {
        assertTrue(JarvisSchema.CREATE_SYNC_META.contains("PRIMARY KEY(`type`, `localId`)"))
        assertEquals(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_sync_meta_remoteId` ON `sync_meta` (`remoteId`)",
            JarvisSchema.CREATE_SYNC_META_INDEX,
        )
        // Колонок ровно столько же, сколько полей: лишних в SQL нет.
        val columnCount = Regex("NOT NULL").findAll(JarvisSchema.CREATE_SYNC_META).count()
        assertEquals(9, columnCount)
    }

    @Test
    fun migrationIsRegisteredFrom2To3() {
        val migration = JarvisDatabase.MIGRATION_2_3
        assertEquals(2, migration.startVersion)
        assertEquals(3, migration.endVersion)
        val previous = JarvisDatabase.MIGRATION_1_2
        assertEquals(1, previous.startVersion)
        assertEquals(2, previous.endVersion)
        // Блок 21 (M7): миграция 3 → 4 зарегистрирована.
        val alarmFlag = JarvisDatabase.MIGRATION_3_4
        assertEquals(3, alarmFlag.startVersion)
        assertEquals(4, alarmFlag.endVersion)
        assertEquals(4, JarvisDatabase.VERSION)
    }

    @Test
    fun databaseAnnotationListsSyncMetaAtVersion4() {
        // Аннотация @Database может не попасть в runtime; когда доступна — сверяем версию и таблицу.
        val annotation = JarvisDatabase::class.java.getAnnotation(Database::class.java)
        if (annotation != null) {
            assertEquals(4, annotation.version)
            assertTrue(annotation.entities.contains(SyncMetaEntity::class))
        }
    }

    @Test
    fun remoteIdAndListLocalIdRules() {
        assertEquals("test-dev:note:5", syncRemoteId("test-dev", SyncEntityType.NOTE, 5L))
        assertEquals("test-dev:list:-3", syncRemoteId("test-dev", SyncEntityType.LIST, SyncLocalIds.listHeader(3L)))
        assertEquals(-3L, SyncLocalIds.listHeader(3L))
        assertTrue(SyncLocalIds.isListHeader(-3L))
        assertFalse(SyncLocalIds.isListHeader(0L))
        assertFalse(SyncLocalIds.isListHeader(3L))
        assertEquals(3L, SyncLocalIds.listIdOf(-3L))
        assertEquals(3L, SyncLocalIds.listIdOf(3L))
    }

    @Test
    fun payloadHashIsStableAndContentDependent() {
        val first = SyncPayloads.note(NoteEntity(id = 1L, text = "а", createdAtMillis = 1L))
        val second = SyncPayloads.note(NoteEntity(id = 2L, text = "а", createdAtMillis = 1L))
        val other = SyncPayloads.note(NoteEntity(id = 1L, text = "б", createdAtMillis = 1L))
        assertEquals(syncPayloadHash(first), syncPayloadHash(second))
        assertTrue(syncPayloadHash(first) != syncPayloadHash(other))
        assertEquals("", syncPayloadHash(null))
        assertEquals(64, syncPayloadHash(first).length)
    }

    @Test
    fun payloadCodecsRoundTrip() {
        val note = NoteEntity(id = 3L, text = "Купить", createdAtMillis = 10L)
        assertEquals(note, SyncPayloads.noteFrom(SyncPayloads.note(note), 3L))

        val alarm = AlarmEntity(
            id = 2L, hour = 8, minute = 25, enabled = false, daysMask = 65, label = "работа",
            dateEpochDay = 20_000L, skipEpochDay = 20_001L, createdAtMillis = 5L, oneShot = false,
        )
        assertEquals(alarm, SyncPayloads.alarmFrom(SyncPayloads.alarm(alarm), 2L))
        assertEquals(LocalDate.ofEpochDay(20_000L).toString(), SyncPayloads.alarm(alarm).getString("date"))

        val reminder = ReminderEntity(id = 4L, triggerAtMillis = 99_000L, text = "позвонить", done = true, createdAtMillis = 5L)
        assertEquals(reminder, SyncPayloads.reminderFrom(SyncPayloads.reminder(reminder), 4L))

        val task = TaskEntity(id = 5L, text = "отчёт", dueAtMillis = 86_400_000L, done = true, createdAtMillis = 5L)
        assertEquals(task, SyncPayloads.taskFrom(SyncPayloads.task(task), 5L))
        assertEquals(
            Instant.ofEpochMilli(86_400_000L).atZone(ZoneId.systemDefault()).toLocalDate().toString(),
            SyncPayloads.task(task).getString("due"),
        )

        val item = ListItemEntity(id = 6L, listName = "дом", text = "пол", checked = true, createdAtMillis = 5L)
        assertEquals(item, SyncPayloads.listItemFrom(SyncPayloads.listItem(item), 6L))
        assertEquals("item", SyncPayloads.listItem(item).getString("kind"))

        val header = ListEntity(id = 7L, name = "дача", createdAtMillis = 5L)
        assertEquals(header, SyncPayloads.listHeaderFrom(SyncPayloads.listHeader(header), 7L))
        assertEquals("list", SyncPayloads.listHeader(header).getString("kind"))

        // Блок 21 (H1): журнал синхронизируется только метаданными.
        val journal = JournalEntity(
            id = 8L, timestampMillis = 100L, utteranceId = "u", phrase = "фраза владельца",
            parse = "note.create {text=купить хлеб}", confidence = 0.8, level = 2,
            decision = "выполнено", result = "Записал заметку: купить хлеб.",
        )
        val journalPayload = SyncPayloads.journal(journal)
        assertEquals("note.create", journalPayload.getString("toolId"))
        assertEquals(true, journalPayload.getBool("ok"))
        assertNull(journalPayload.get("phrase"))
        assertNull(journalPayload.get("parse"))
        assertNull(journalPayload.get("result"))
        val restored = SyncPayloads.journalFrom(journalPayload, 8L)!!
        assertEquals(8L, restored.id)
        assertEquals(100L, restored.timestampMillis)
        assertEquals("u", restored.utteranceId)
        assertEquals("note.create", restored.parse)
        assertEquals(2, restored.level)
        assertEquals("выполнено", restored.decision)
        assertEquals("", restored.phrase)
        assertEquals("", restored.result)
    }

    @Test
    fun payloadDecodersReturnNullOnMissingRequiredFields() {
        val empty = Json.obj("x" to Json.num(1L))
        assertNull(SyncPayloads.noteFrom(empty, 1L))
        assertNull(SyncPayloads.reminderFrom(empty, 1L))
        assertNull(SyncPayloads.reminderFrom(Json.obj("triggerAtMillis" to Json.num(1L)), 1L))
        assertNull(SyncPayloads.alarmFrom(Json.obj("hour" to Json.num(7)), 1L))
        assertNull(SyncPayloads.taskFrom(empty, 1L))
        assertNull(SyncPayloads.listItemFrom(Json.obj("listName" to Json.str("дом")), 1L))
        assertNull(SyncPayloads.listHeaderFrom(empty, 1L))
        assertNull(SyncPayloads.journalFrom(Json.obj("timestampMillis" to Json.num(1L)), 1L))
    }

    /** Блок 21 (M7): SQL миграции 3 → 4 совпадает с полем AlarmEntity. */
    @Test
    fun migration3To4SqlMatchesAlarmEntity() {
        assertTrue(JarvisSchema.ADD_ALARM_ONE_SHOT.contains("`oneShot` INTEGER NOT NULL DEFAULT 0"))
        assertTrue(JarvisSchema.LEGACY_ALARMS_DAILY.contains("`createdAtMillis` < " + AlarmLegacyMigration.CUTOFF_MILLIS))
        assertTrue(JarvisSchema.NEW_ALARMS_ONE_SHOT.contains("`createdAtMillis` >= " + AlarmLegacyMigration.CUTOFF_MILLIS))
        assertTrue(JarvisSchema.MARK_CHANGED_ALARMS_DIRTY.contains("`type` = 'alarm'"))
        val field = AlarmEntity::class.java.declaredFields.first { it.name == "oneShot" }
        assertEquals(Boolean::class.javaPrimitiveType, field.type)
    }

    /** Блок 21 (M7): нагрузка несёт признак разового; нагрузка прежней версии — ежедневная. */
    @Test
    fun alarmPayloadOneShotRules() {
        val oneShot = AlarmEntity(
            id = 3L, hour = 7, minute = 0, enabled = true, daysMask = 0, label = "разовый",
            dateEpochDay = null, skipEpochDay = null,
            createdAtMillis = AlarmLegacyMigration.CUTOFF_MILLIS, oneShot = true,
        )
        val payload = SyncPayloads.alarm(oneShot)
        assertEquals(true, payload.getBool("oneShot"))
        assertEquals(oneShot, SyncPayloads.alarmFrom(payload, 3L))

        val old = Json.obj(
            "hour" to Json.num(7),
            "minute" to Json.num(0),
            "enabled" to Json.bool(true),
            "daysMask" to Json.num(0),
            "label" to Json.str("старый"),
            "dateEpochDay" to JsonValue.Null,
            "skipEpochDay" to JsonValue.Null,
            "createdAtMillis" to Json.num(0L),
        )
        val restored = SyncPayloads.alarmFrom(old, 4L)!!
        assertEquals(AlarmLegacyMigration.EVERY_DAY_MASK, restored.daysMask)
        assertFalse(restored.oneShot)
    }
}
