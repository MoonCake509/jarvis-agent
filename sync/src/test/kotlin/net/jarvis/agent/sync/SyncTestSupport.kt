package net.jarvis.agent.sync

import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue
import net.jarvis.agent.server.ServerReply
import net.jarvis.agent.server.ServerRequest
import net.jarvis.agent.server.ServerTransport
import net.jarvis.agent.server.TransportResult

/** Запись локального двойника: версия, dirty, tombstone и полезная нагрузка. */
data class LocalEntry(
    val type: SyncEntityType,
    val id: String,
    var updatedAtMillis: Long,
    var dirty: Boolean,
    var deleted: Boolean,
    var version: Long,
    var baseVersion: Long,
    var payload: JsonValue?,
)

/**
 * Двойник локального порта: тот же LWW и тот же смысл ack, что в RoomSyncLocalPort,
 * но в памяти — чтобы движок проверялся отдельно от Room.
 */
class FakeLocalPort : SyncLocalPort {

    val entries = LinkedHashMap<String, LocalEntry>()
    var countsValue: Map<SyncEntityType, Int> = emptyMap()
    var pendingCalls = 0
    var acknowledgeCalls = 0
    var applyCalls = 0
    var applyThrows = false

    fun addLocal(
        type: SyncEntityType,
        id: String,
        updatedAtMillis: Long,
        payload: JsonValue? = textPayload("локальное"),
        deleted: Boolean = false,
        dirty: Boolean = true,
        version: Long = 0L,
        baseVersion: Long = version,
    ): LocalEntry {
        val entry = LocalEntry(
            type = type,
            id = id,
            updatedAtMillis = updatedAtMillis,
            dirty = dirty,
            deleted = deleted,
            version = version,
            baseVersion = baseVersion,
            payload = if (deleted) null else payload,
        )
        entries[id] = entry
        return entry
    }

    override suspend fun pending(limit: Int): List<SyncRecord> {
        pendingCalls++
        return entries.values
            .filter { it.dirty }
            .sortedWith(compareBy({ it.updatedAtMillis }, { it.type.wire }, { it.id }))
            .take(limit)
            .map { entry ->
                SyncRecord(
                    type = entry.type,
                    id = entry.id,
                    updatedAt = SyncTime.format(entry.updatedAtMillis),
                    deleted = entry.deleted,
                    baseVersion = entry.baseVersion.takeIf { it > 0L },
                    payload = if (entry.deleted) null else entry.payload,
                )
            }
    }

    override suspend fun acknowledge(acks: List<PushAck>) {
        acknowledgeCalls++
        for (ack in acks) {
            val entry = entries[ack.id] ?: continue
            entry.dirty = false
            entry.version = ack.version
            entry.baseVersion = ack.version
            entry.updatedAtMillis = SyncTime.parseOrNull(ack.updatedAt) ?: entry.updatedAtMillis
        }
    }

    override suspend fun apply(records: List<SyncRecord>): ApplyOutcome {
        applyCalls++
        if (applyThrows) throw IllegalStateException("сбой локальной базы")
        var applied = 0
        var unchanged = 0
        var skipped = 0
        var conflicts = 0
        for (record in records) {
            val incomingMillis = SyncTime.parseOrNull(record.updatedAt)
            if (incomingMillis == null) {
                skipped++
                continue
            }
            val entry = entries[record.id]
            if (entry == null) {
                if (record.deleted) {
                    skipped++
                    continue
                }
                val version = record.version ?: 0L
                entries[record.id] = LocalEntry(
                    type = record.type,
                    id = record.id,
                    updatedAtMillis = incomingMillis,
                    dirty = false,
                    deleted = false,
                    version = version,
                    baseVersion = version,
                    payload = record.payload,
                )
                applied++
                continue
            }
            if (entry.type != record.type) {
                skipped++
                continue
            }
            val decision = SyncLww.decide(entry.updatedAtMillis, entry.dirty, incomingMillis)
            if (decision == LwwDecision.KEEP_LOCAL) {
                if (incomingMillis == entry.updatedAtMillis) conflicts++ else skipped++
                continue
            }
            val version = record.version ?: 0L
            if (record.deleted) {
                val wasDeleted = entry.deleted
                entry.deleted = true
                entry.payload = null
                entry.dirty = false
                entry.version = version
                entry.baseVersion = version
                entry.updatedAtMillis = incomingMillis
                if (wasDeleted) unchanged++ else applied++
                continue
            }
            val same = !entry.deleted && entry.payload == record.payload
            entry.deleted = false
            entry.payload = record.payload
            entry.dirty = false
            entry.version = version
            entry.baseVersion = version
            entry.updatedAtMillis = incomingMillis
            if (same) unchanged++ else applied++
        }
        return ApplyOutcome(applied = applied, unchanged = unchanged, skipped = skipped, conflicts = conflicts)
    }

    override suspend fun counts(): Map<SyncEntityType, Int> = countsValue
}

data class PushCall(val device: String, val changes: List<SyncRecord>)
data class PullCall(val cursor: String?, val limit: Int, val types: Set<SyncEntityType>?)

/** Двойник серверного порта: сценарии push/pull задаются из теста. */
class FakeRemotePort : SyncRemotePort {

    val pushCalls = mutableListOf<PushCall>()
    val pullCalls = mutableListOf<PullCall>()
    var statusCalls = 0
    var statusResult: SyncRemoteResult<SyncStatusInfo> = SyncRemoteResult.Ok(SyncStatusInfo())
    var conflictsResult: SyncRemoteResult<List<SyncConflict>> = SyncRemoteResult.Ok(emptyList())

    /** По умолчанию сервер применяет каждую запись и поднимает версию на единицу. */
    var pushHandler: suspend (String, List<SyncRecord>) -> SyncRemoteResult<PushResult> = { _, changes ->
        SyncRemoteResult.Ok(
            PushResult(
                cursor = changes.size.toLong(),
                applied = changes.size,
                unchanged = 0,
                stale = 0,
                results = changes.map { change ->
                    PushAck(
                        type = change.type,
                        id = change.id,
                        status = PushStatus.APPLIED,
                        version = (change.baseVersion ?: 0L) + 1L,
                        updatedAt = change.updatedAt,
                    )
                },
            ),
        )
    }

    /** По умолчанию сервер не отдаёт изменений и оставляет курсор на месте. */
    var pullHandler: suspend (String?, Int, Set<SyncEntityType>?) -> SyncRemoteResult<PullResult> = { cursor, _, _ ->
        SyncRemoteResult.Ok(
            PullResult(
                cursor = cursor?.toLongOrNull() ?: 0L,
                hasMore = false,
                serverTime = null,
                changes = emptyList(),
            ),
        )
    }

    override suspend fun push(device: String, changes: List<SyncRecord>): SyncRemoteResult<PushResult> {
        pushCalls += PushCall(device, changes)
        return pushHandler(device, changes)
    }

    override suspend fun pull(cursor: String?, limit: Int, types: Set<SyncEntityType>?): SyncRemoteResult<PullResult> {
        pullCalls += PullCall(cursor, limit, types)
        return pullHandler(cursor, limit, types)
    }

    override suspend fun status(): SyncRemoteResult<SyncStatusInfo> {
        statusCalls++
        return statusResult
    }

    override suspend fun conflicts(limit: Int): SyncRemoteResult<List<SyncConflict>> = conflictsResult
}

/** Транспорт-двойник для HttpSyncRemote: отдаёт заранее заданные ответы и помнит запросы. */
class RecordingTransport(vararg results: TransportResult) : ServerTransport {
    val requests = mutableListOf<ServerRequest>()
    private val queue = results.toMutableList()

    override fun execute(request: ServerRequest): TransportResult {
        requests += request
        return if (queue.isEmpty()) TransportResult.Reply(ServerReply(200, "{}")) else queue.removeAt(0)
    }

    fun last(): ServerRequest = requests.last()
}

fun textPayload(text: String): JsonValue = Json.obj("text" to Json.str(text))

fun serverRecord(
    type: SyncEntityType,
    id: String,
    updatedAt: String,
    deleted: Boolean = false,
    version: Long = 1L,
    payload: JsonValue? = null,
): SyncRecord = SyncRecord(
    type = type,
    id = id,
    updatedAt = updatedAt,
    deleted = deleted,
    payload = if (deleted) null else payload,
    version = version,
)

fun replyOf(code: Int, body: String): TransportResult = TransportResult.Reply(ServerReply(code, body))
