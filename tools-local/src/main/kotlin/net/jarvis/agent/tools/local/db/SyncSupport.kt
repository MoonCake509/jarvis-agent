package net.jarvis.agent.tools.local.db

import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue
import net.jarvis.agent.sync.SyncEntityType
import java.security.MessageDigest

/** remoteId новой локальной записи: "<deviceId>:<type>:<localId>". */
internal fun syncRemoteId(deviceId: String, type: SyncEntityType, localId: Long): String =
    deviceId + ":" + type.wire + ":" + localId

/**
 * Пространство localId в типе list: пункты списка живут под своим id,
 * а заголовки списков (ListEntity) — под отрицательным id, иначе ключ
 * (type, localId) в sync_meta столкнулся бы у пункта и списка с одним номером.
 */
internal object SyncLocalIds {
    fun listHeader(listId: Long): Long = -listId

    fun isListHeader(localId: Long): Boolean = localId < 0L

    fun listIdOf(localId: Long): Long = if (localId < 0L) -localId else localId
}

/** Хэш полезной нагрузки для lastPushedHash: SHA-256 от канонического JSON. */
internal fun syncPayloadHash(payload: JsonValue?): String {
    if (payload == null) return ""
    val digest = MessageDigest.getInstance("SHA-256").digest(Json.write(payload).toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

/**
 * Пометка локальных изменений в sync_meta. Один класс на RoomLocalStore и
 * RoomJournal, чтобы правило было в одном месте: любая запись в синхронизируемую
 * таблицу ставит dirty = true и текущее время, удаление — ещё и deleted = true.
 */
internal class SyncMarker(
    private val dao: JarvisDao,
    private val clock: Clock,
    private val deviceId: String,
) {
    suspend fun markDirty(type: SyncEntityType, localId: Long) = touch(type, localId, deleted = false)

    suspend fun markDeleted(type: SyncEntityType, localId: Long) = touch(type, localId, deleted = true)

    private suspend fun touch(type: SyncEntityType, localId: Long, deleted: Boolean) {
        val now = clock.nowMillis()
        val existing = dao.syncMeta(type.wire, localId)
        val next = if (existing == null) {
            SyncMetaEntity(
                type = type.wire,
                localId = localId,
                remoteId = syncRemoteId(deviceId, type, localId),
                localUpdatedAtMillis = now,
                version = 0L,
                baseVersion = 0L,
                dirty = true,
                deleted = deleted,
                lastPushedHash = "",
            )
        } else {
            // version и baseVersion не трогаем: они про последнюю известную версию сервера.
            existing.copy(localUpdatedAtMillis = now, dirty = true, deleted = deleted)
        }
        dao.upsertSyncMeta(next)
    }
}
