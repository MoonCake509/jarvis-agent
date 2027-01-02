package net.jarvis.agent.tools.local.db

import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.JsonValue
import net.jarvis.agent.sync.ApplyOutcome
import net.jarvis.agent.sync.LwwDecision
import net.jarvis.agent.sync.PushAck
import net.jarvis.agent.sync.SyncEntityType
import net.jarvis.agent.sync.SyncLocalPort
import net.jarvis.agent.sync.SyncLww
import net.jarvis.agent.sync.SyncRecord
import net.jarvis.agent.sync.SyncTime

/**
 * Локальная сторона синхронизации поверх Room.
 *
 * pending: дозаводит метки для строк без них (данные до синхронизации или
 * записанные в обход RoomLocalStore), отдаёт dirty-записи по возрастанию времени.
 * acknowledge: принимает ответы сервера — снимает dirty, записывает version,
 * baseVersion, время сервера и хэш отправленной нагрузки.
 * apply: разрешает LWW по миллисекундам updated_at: пришедшая запись новее —
 * применяем (tombstone удаляет строку, meta остаётся), устарела — пропускаем,
 * равное время — побеждает локальная, если она изменена (dirty), иначе
 * принимаем серверную (эхо своей отправки или проигранный stale push).
 */
class RoomSyncLocalPort(
    private val dao: JarvisDao,
    private val deviceId: String,
    private val clock: Clock,
) : SyncLocalPort {

    override suspend fun pending(limit: Int): List<SyncRecord> {
        if (limit <= 0) return emptyList()
        backfillSyncMeta()
        resendJournalWithoutText()
        return dao.dirtySyncMeta(limit).map { meta -> buildRecord(meta) }
    }

    /**
     * Журнал уходит на сервер только метаданными (блок 21, H1). Записи, отправленные
     * прежними версиями с текстом фразы, помечаем к отправке заново: сервер перезапишет
     * их метаданными, и текст там не останется.
     */
    private suspend fun resendJournalWithoutText() {
        for (meta in dao.syncMetaByType(SyncEntityType.JOURNAL.wire)) {
            if (meta.dirty || meta.deleted) continue
            val payload = currentPayload(meta) ?: continue
            if (syncPayloadHash(payload) == meta.lastPushedHash) continue
            dao.upsertSyncMeta(meta.copy(dirty = true))
        }
    }

    override suspend fun acknowledge(acks: List<PushAck>) {
        for (ack in acks) {
            val meta = dao.syncMetaByRemote(ack.id) ?: continue
            // Для applied и unchanged это наша версия и нормализованное время;
            // для stale — версия и время сервера: своё изменение проиграло, и
            // ближайший pull с тем же временем примет серверную копию.
            val updatedAtMillis = SyncTime.parseOrNull(ack.updatedAt) ?: meta.localUpdatedAtMillis
            val payload = if (meta.deleted) null else currentPayload(meta)
            dao.upsertSyncMeta(
                meta.copy(
                    localUpdatedAtMillis = updatedAtMillis,
                    version = ack.version,
                    baseVersion = ack.version,
                    dirty = false,
                    lastPushedHash = syncPayloadHash(payload),
                ),
            )
        }
    }

    override suspend fun apply(records: List<SyncRecord>): ApplyOutcome {
        var applied = 0
        var unchanged = 0
        var skipped = 0
        var conflicts = 0
        for (record in records) {
            when (applyOne(record)) {
                ApplyResult.APPLIED -> applied++
                ApplyResult.UNCHANGED -> unchanged++
                ApplyResult.SKIPPED -> skipped++
                ApplyResult.CONFLICT -> conflicts++
            }
        }
        return ApplyOutcome(applied = applied, unchanged = unchanged, skipped = skipped, conflicts = conflicts)
    }

    override suspend fun counts(): Map<SyncEntityType, Int> = linkedMapOf(
        SyncEntityType.NOTE to dao.notes().size,
        SyncEntityType.JOURNAL to dao.journalSize(),
        SyncEntityType.REMINDER to dao.reminders().size,
        SyncEntityType.ALARM to dao.alarms().size,
        SyncEntityType.TASK to dao.tasks().size,
        // list: пункты плюс заголовки списков (пустой список — тоже запись).
        SyncEntityType.LIST to dao.allListItems().size + dao.lists().size,
    )

    private suspend fun applyOne(record: SyncRecord): ApplyResult {
        val incomingMillis = SyncTime.parseOrNull(record.updatedAt) ?: return ApplyResult.SKIPPED
        val incomingVersion = record.version ?: 0L
        val meta = dao.syncMetaByRemote(record.id)
        if (meta == null) {
            // Запись с другого устройства: tombstone без локальной строки применять не к чему.
            if (record.deleted) return ApplyResult.SKIPPED
            val payload = record.payload ?: return ApplyResult.SKIPPED
            val localId = insertNewLocal(record.type, payload) ?: return ApplyResult.SKIPPED
            dao.upsertSyncMeta(
                SyncMetaEntity(
                    type = record.type.wire,
                    localId = localId,
                    remoteId = record.id,
                    localUpdatedAtMillis = incomingMillis,
                    version = incomingVersion,
                    baseVersion = incomingVersion,
                    dirty = false,
                    deleted = false,
                    lastPushedHash = syncPayloadHash(payload),
                ),
            )
            return ApplyResult.APPLIED
        }
        val localType = SyncEntityType.fromWire(meta.type) ?: return ApplyResult.SKIPPED
        if (localType != record.type) return ApplyResult.SKIPPED
        val decision = SyncLww.decide(meta.localUpdatedAtMillis, meta.dirty, incomingMillis)
        if (decision == LwwDecision.KEEP_LOCAL) {
            // Равное время при dirty — конфликт, клиент выигрывает; иначе локальная просто новее.
            return if (incomingMillis == meta.localUpdatedAtMillis) ApplyResult.CONFLICT else ApplyResult.SKIPPED
        }
        if (record.deleted) {
            deleteLocal(localType, meta.localId)
            dao.upsertSyncMeta(
                meta.copy(
                    localUpdatedAtMillis = incomingMillis,
                    version = incomingVersion,
                    baseVersion = incomingVersion,
                    dirty = false,
                    deleted = true,
                    lastPushedHash = "",
                ),
            )
            // Если метка удаления уже стояла и строки не было — данные не изменились.
            return if (meta.deleted) ApplyResult.UNCHANGED else ApplyResult.APPLIED
        }
        val payload = record.payload ?: return ApplyResult.SKIPPED
        val changed = writeLocal(localType, meta.localId, payload) ?: return ApplyResult.SKIPPED
        dao.upsertSyncMeta(
            meta.copy(
                localUpdatedAtMillis = incomingMillis,
                version = incomingVersion,
                baseVersion = incomingVersion,
                dirty = false,
                deleted = false,
                lastPushedHash = syncPayloadHash(payload),
            ),
        )
        return if (changed) ApplyResult.APPLIED else ApplyResult.UNCHANGED
    }

    /**
     * Строки, появившиеся до синхронизации или записанные в обход RoomLocalStore,
     * не имеют метки: заводим её при первом pending, иначе изменение потеряется.
     */
    private suspend fun backfillSyncMeta() {
        backfillType(SyncEntityType.NOTE, dao.notes().map { it.id })
        backfillType(SyncEntityType.JOURNAL, dao.journalIds())
        backfillType(SyncEntityType.REMINDER, dao.reminders().map { it.id })
        backfillType(SyncEntityType.ALARM, dao.alarms().map { it.id })
        backfillType(SyncEntityType.TASK, dao.tasks().map { it.id })
        backfillType(
            SyncEntityType.LIST,
            dao.allListItems().map { it.id } + dao.lists().map { SyncLocalIds.listHeader(it.id) },
        )
    }

    private suspend fun backfillType(type: SyncEntityType, localIds: List<Long>) {
        val known = dao.syncMetaByType(type.wire).map { it.localId }.toSet()
        val now = clock.nowMillis()
        for (localId in localIds) {
            if (localId in known) continue
            dao.upsertSyncMeta(
                SyncMetaEntity(
                    type = type.wire,
                    localId = localId,
                    remoteId = syncRemoteId(deviceId, type, localId),
                    localUpdatedAtMillis = now,
                    version = 0L,
                    baseVersion = 0L,
                    dirty = true,
                    deleted = false,
                    lastPushedHash = "",
                ),
            )
        }
    }

    private suspend fun buildRecord(meta: SyncMetaEntity): SyncRecord {
        val type = SyncEntityType.fromWire(meta.type)
            ?: throw IllegalStateException("неизвестный тип в sync_meta: " + meta.type)
        val updatedAt = SyncTime.format(meta.localUpdatedAtMillis)
        // Нулевая версия значит, что запись ещё не была на сервере: base_version не шлём.
        val baseVersion = meta.baseVersion.takeIf { it > 0L }
        if (meta.deleted) {
            return SyncRecord(
                type = type,
                id = meta.remoteId,
                updatedAt = updatedAt,
                deleted = true,
                baseVersion = baseVersion,
                payload = null,
            )
        }
        val payload = currentPayload(meta)
            // Строка исчезла, а метки удаления нет: шлём tombstone, иначе удаление потеряется.
            ?: return SyncRecord(
                type = type,
                id = meta.remoteId,
                updatedAt = updatedAt,
                deleted = true,
                baseVersion = baseVersion,
                payload = null,
            )
        return SyncRecord(
            type = type,
            id = meta.remoteId,
            updatedAt = updatedAt,
            deleted = false,
            baseVersion = baseVersion,
            payload = payload,
        )
    }

    /** Текущая полезная нагрузка локальной строки; null — строки нет или тип неизвестен. */
    private suspend fun currentPayload(meta: SyncMetaEntity): JsonValue? {
        val type = SyncEntityType.fromWire(meta.type) ?: return null
        return when (type) {
            SyncEntityType.NOTE -> dao.note(meta.localId)?.let { SyncPayloads.note(it) }
            SyncEntityType.JOURNAL -> dao.journalEntry(meta.localId)?.let { SyncPayloads.journal(it) }
            SyncEntityType.REMINDER -> dao.reminder(meta.localId)?.let { SyncPayloads.reminder(it) }
            SyncEntityType.ALARM -> dao.alarm(meta.localId)?.let { SyncPayloads.alarm(it) }
            SyncEntityType.TASK -> dao.task(meta.localId)?.let { SyncPayloads.task(it) }
            SyncEntityType.LIST ->
                if (SyncLocalIds.isListHeader(meta.localId)) {
                    dao.list(SyncLocalIds.listIdOf(meta.localId))?.let { SyncPayloads.listHeader(it) }
                } else {
                    dao.listItem(meta.localId)?.let { SyncPayloads.listItem(it) }
                }
        }
    }

    /** Вставка новой строки с другого устройства; возвращает localId для sync_meta. */
    private suspend fun insertNewLocal(type: SyncEntityType, payload: JsonValue): Long? = when (type) {
        SyncEntityType.NOTE -> SyncPayloads.noteFrom(payload, 0L)?.let { dao.insertNote(it) }
        SyncEntityType.JOURNAL -> SyncPayloads.journalFrom(payload, 0L)?.let { dao.insertJournal(it) }
        SyncEntityType.REMINDER -> SyncPayloads.reminderFrom(payload, 0L)?.let { dao.insertReminder(it) }
        SyncEntityType.ALARM -> SyncPayloads.alarmFrom(payload, 0L)?.let { dao.insertAlarm(it) }
        SyncEntityType.TASK -> SyncPayloads.taskFrom(payload, 0L)?.let { dao.insertTask(it) }
        SyncEntityType.LIST ->
            if (isListHeaderPayload(payload)) {
                SyncPayloads.listHeaderFrom(payload, 0L)?.let { entity ->
                    SyncLocalIds.listHeader(dao.insertList(entity))
                }
            } else {
                SyncPayloads.listItemFrom(payload, 0L)?.let { dao.insertListItem(it) }
            }
    }

    /**
     * Запись входящей строки поверх существующей: true — данные изменились,
     * false — уже совпадали, null — payload не разобран (запись пропускаем).
     */
    private suspend fun writeLocal(type: SyncEntityType, localId: Long, payload: JsonValue): Boolean? =
        when (type) {
            SyncEntityType.NOTE -> {
                val next = SyncPayloads.noteFrom(payload, localId) ?: return null
                val existing = dao.note(localId)
                when {
                    existing == next -> false
                    existing == null -> { dao.insertNote(next); true }
                    else -> { dao.updateNote(next); true }
                }
            }
            SyncEntityType.JOURNAL -> {
                val next = SyncPayloads.journalFrom(payload, localId) ?: return null
                // Текст фразы и результата в синхронизации не участвует: сохраняем локальный.
                val existing = dao.journalEntry(localId)
                val merged = if (existing == null) {
                    next
                } else {
                    next.copy(phrase = existing.phrase, parse = existing.parse, result = existing.result)
                }
                if (existing == merged) {
                    false
                } else {
                    dao.upsertJournal(merged)
                    true
                }
            }
            SyncEntityType.REMINDER -> {
                val next = SyncPayloads.reminderFrom(payload, localId) ?: return null
                val existing = dao.reminder(localId)
                when {
                    existing == next -> false
                    existing == null -> { dao.insertReminder(next); true }
                    else -> { dao.updateReminder(next); true }
                }
            }
            SyncEntityType.ALARM -> {
                val next = SyncPayloads.alarmFrom(payload, localId) ?: return null
                val existing = dao.alarm(localId)
                when {
                    existing == next -> false
                    existing == null -> { dao.insertAlarm(next); true }
                    else -> { dao.updateAlarm(next); true }
                }
            }
            SyncEntityType.TASK -> {
                val next = SyncPayloads.taskFrom(payload, localId) ?: return null
                val existing = dao.task(localId)
                when {
                    existing == next -> false
                    existing == null -> { dao.insertTask(next); true }
                    else -> { dao.updateTask(next); true }
                }
            }
            SyncEntityType.LIST -> {
                if (SyncLocalIds.isListHeader(localId)) {
                    val listId = SyncLocalIds.listIdOf(localId)
                    val next = SyncPayloads.listHeaderFrom(payload, listId) ?: return null
                    val existing = dao.list(listId)
                    when {
                        existing == next -> false
                        existing == null -> { dao.insertList(next); true }
                        else -> { dao.updateList(next); true }
                    }
                } else {
                    val next = SyncPayloads.listItemFrom(payload, localId) ?: return null
                    val existing = dao.listItem(localId)
                    when {
                        existing == next -> false
                        existing == null -> { dao.insertListItem(next); true }
                        else -> { dao.updateListItem(next); true }
                    }
                }
            }
        }

    private suspend fun deleteLocal(type: SyncEntityType, localId: Long) {
        when (type) {
            SyncEntityType.NOTE -> dao.deleteNote(localId)
            SyncEntityType.JOURNAL -> dao.deleteJournal(localId)
            SyncEntityType.REMINDER -> dao.deleteReminder(localId)
            SyncEntityType.ALARM -> dao.deleteAlarm(localId)
            SyncEntityType.TASK -> dao.deleteTask(localId)
            SyncEntityType.LIST ->
                if (SyncLocalIds.isListHeader(localId)) {
                    dao.deleteListById(SyncLocalIds.listIdOf(localId))
                } else {
                    dao.deleteListItem(localId)
                }
        }
    }

    private fun isListHeaderPayload(payload: JsonValue): Boolean = payload.getString("kind") == KIND_LIST

    private enum class ApplyResult { APPLIED, UNCHANGED, SKIPPED, CONFLICT }

    private companion object {
        const val KIND_LIST = "list"
    }
}
