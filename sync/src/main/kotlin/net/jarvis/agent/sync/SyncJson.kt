package net.jarvis.agent.sync

import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue

/**
 * Сборка тел запросов и разбор ответов /api/v1/sync*. Формат — по контракту
 * server/jarvis_server/sync.py. Любое расхождение — исключением: вызывающий
 * (HttpSyncRemote) превращает его в честный BadResponse.
 */
internal object SyncJson {

    fun pushBody(device: String, changes: List<SyncRecord>): JsonValue = Json.obj(
        "device" to Json.str(device),
        "changes" to Json.arr(
            changes.map { change ->
                Json.obj(
                    "type" to Json.str(change.type.wire),
                    "id" to Json.str(change.id),
                    "updated_at" to Json.str(change.updatedAt),
                    "deleted" to Json.bool(change.deleted),
                    // base_version null — запись ещё ни разу не была на сервере.
                    "base_version" to (change.baseVersion?.let { Json.num(it) } ?: JsonValue.Null),
                    "payload" to (change.payload ?: JsonValue.Null),
                )
            },
        ),
    )

    fun pushResult(value: JsonValue): PushResult = PushResult(
        cursor = requireLong(value, "cursor"),
        applied = (value.getLong("applied") ?: 0L).toInt(),
        unchanged = (value.getLong("unchanged") ?: 0L).toInt(),
        stale = (value.getLong("stale") ?: 0L).toInt(),
        results = value.getArray("results").orEmpty().map { item ->
            val type = SyncEntityType.fromWire(item.getString("type"))
                ?: throw IllegalArgumentException("неизвестный тип в results")
            val status = PushStatus.fromWire(item.getString("status"))
                ?: throw IllegalArgumentException("неизвестный статус в results")
            PushAck(
                type = type,
                id = item.getString("id") ?: throw IllegalArgumentException("в results нет id"),
                status = status,
                version = requireLong(item, "version"),
                updatedAt = item.getString("updated_at")
                    ?: throw IllegalArgumentException("в results нет updated_at"),
            )
        },
    )

    fun pullResult(value: JsonValue): PullResult = PullResult(
        cursor = requireLong(value, "cursor"),
        hasMore = value.getBool("has_more") ?: false,
        serverTime = value.getString("server_time"),
        changes = value.getArray("changes").orEmpty().mapNotNull { change -> changeOf(change) },
    )

    fun statusInfo(value: JsonValue): SyncStatusInfo {
        val entities = LinkedHashMap<SyncEntityType, Int>()
        value.get("entities")?.asObj()?.entries?.forEach { (key, raw) ->
            val type = SyncEntityType.fromWire(key) ?: return@forEach
            entities[type] = raw.asLong()?.toInt() ?: 0
        }
        return SyncStatusInfo(
            notes = (value.getLong("notes") ?: 0L).toInt(),
            journal = (value.getLong("journal") ?: 0L).toInt(),
            lastSync = value.getString("last_sync"),
            serverTime = value.getString("server_time"),
            cursor = value.getLong("cursor") ?: 0L,
            entities = entities,
            conflicts = (value.getLong("conflicts") ?: 0L).toInt(),
            lastPush = value.getString("last_push"),
            lastPull = value.getString("last_pull"),
        )
    }

    fun conflicts(value: JsonValue): List<SyncConflict> =
        value.getArray("items").orEmpty().mapNotNull { item ->
            val type = SyncEntityType.fromWire(item.getString("type")) ?: return@mapNotNull null
            val id = item.getLong("id") ?: return@mapNotNull null
            SyncConflict(
                id = id,
                type = type,
                entityId = item.getString("entity_id") ?: "",
                incomingUpdatedAt = item.getString("incoming_updated_at"),
                storedUpdatedAt = item.getString("stored_updated_at"),
                incomingVersion = item.getLong("incoming_version"),
                storedVersion = item.getLong("stored_version"),
                resolution = item.getString("resolution") ?: "",
                at = item.getString("at"),
            )
        }

    private fun changeOf(change: JsonValue): SyncRecord? {
        // setting и event клиент не синхронизирует: если сервер всё же прислал их, пропускаем.
        val type = SyncEntityType.fromWire(change.getString("type")) ?: return null
        val id = change.getString("id")?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("в changes нет id")
        val updatedAt = change.getString("updated_at")
            ?: throw IllegalArgumentException("в changes нет updated_at")
        return SyncRecord(
            type = type,
            id = id,
            updatedAt = updatedAt,
            deleted = change.getBool("deleted") ?: false,
            payload = change.get("payload")?.takeIf { it !is JsonValue.Null },
            version = change.getLong("version"),
        )
    }

    private fun requireLong(value: JsonValue, key: String): Long =
        value.getLong(key) ?: throw IllegalArgumentException("в ответе нет " + key)
}
