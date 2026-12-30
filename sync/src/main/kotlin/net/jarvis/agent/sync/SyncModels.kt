package net.jarvis.agent.sync

import net.jarvis.agent.core.JsonValue
import net.jarvis.agent.server.ServerFailure

/**
 * Типы сущностей, которые клиент синхронизирует с сервером (wire-имена как в
 * контракте /api/v1/sync). setting и event клиент не синхронизирует, поэтому
 * в перечисление не входят: такие записи в ответах сервера пропускаются.
 */
enum class SyncEntityType(val wire: String) {
    NOTE("note"),
    JOURNAL("journal"),
    REMINDER("reminder"),
    ALARM("alarm"),
    TASK("task"),
    LIST("list");

    companion object {
        /** Все типы, которые клиент отправляет и принимает. */
        val SYNCED: Set<SyncEntityType> = values().toSet()

        fun fromWire(value: String?): SyncEntityType? {
            val normalized = value?.trim()?.lowercase() ?: return null
            return values().firstOrNull { it.wire == normalized }
        }
    }
}

/**
 * Одна запись обмена. На отправку (pending) заполнены baseVersion и payload;
 * из pull — version и payload. updatedAt — ISO-8601 в локальном времени
 * устройства без зоны (сервер хранит именно такой формат).
 */
data class SyncRecord(
    val type: SyncEntityType,
    val id: String,
    val updatedAt: String,
    val deleted: Boolean = false,
    val baseVersion: Long? = null,
    val payload: JsonValue? = null,
    val version: Long? = null,
)

/** Статус, которым сервер ответил на отправленную запись. */
enum class PushStatus(val wire: String) {
    APPLIED("applied"),
    UNCHANGED("unchanged"),
    STALE("stale");

    companion object {
        fun fromWire(value: String?): PushStatus? {
            val normalized = value?.trim()?.lowercase() ?: return null
            return values().firstOrNull { it.wire == normalized }
        }
    }
}

/** Ответ сервера по одной отправленной записи: им же снимается dirty на клиенте. */
data class PushAck(
    val type: SyncEntityType,
    val id: String,
    val status: PushStatus,
    val version: Long,
    val updatedAt: String,
)

data class PushResult(
    val cursor: Long,
    val applied: Int,
    val unchanged: Int,
    val stale: Int,
    val results: List<PushAck>,
)

data class PullResult(
    val cursor: Long,
    val hasMore: Boolean,
    val serverTime: String?,
    val changes: List<SyncRecord>,
)

/** Расширенный ответ /api/v1/sync/status; entities — только синхронизируемые типы. */
data class SyncStatusInfo(
    val notes: Int = 0,
    val journal: Int = 0,
    val lastSync: String? = null,
    val serverTime: String? = null,
    val cursor: Long = 0L,
    val entities: Map<SyncEntityType, Int> = emptyMap(),
    val conflicts: Int = 0,
    val lastPush: String? = null,
    val lastPull: String? = null,
)

data class SyncConflict(
    val id: Long,
    val type: SyncEntityType,
    val entityId: String,
    val incomingUpdatedAt: String?,
    val storedUpdatedAt: String?,
    val incomingVersion: Long?,
    val storedVersion: Long?,
    val resolution: String,
    val at: String?,
)

/**
 * Что сделал локальный порт с пачкой входящих записей:
 * applied — данные изменились; unchanged — совпало с локальным (в т.ч. эхо
 * собственной отправки); skipped — входящая устарела или не разобрана;
 * conflicts — время совпало, а локальная запись была изменена и победила (клиент).
 */
data class ApplyOutcome(
    val applied: Int = 0,
    val unchanged: Int = 0,
    val skipped: Int = 0,
    val conflicts: Int = 0,
)

/**
 * Итог одного прогона syncNow. conflicts — конфликты обмена: stale-ответы
 * сервера плюс локальные равновременные конфликты, где победил клиент.
 */
data class SyncReport(
    val disabled: Boolean = false,
    val pushed: Int = 0,
    val serverApplied: Int = 0,
    val serverUnchanged: Int = 0,
    val serverStale: Int = 0,
    val pulled: Int = 0,
    val applied: Int = 0,
    val skipped: Int = 0,
    val conflicts: Int = 0,
    val pages: Int = 0,
    val cursor: String? = null,
    val lastPushMillis: Long? = null,
    val lastPullMillis: Long? = null,
    val failure: ServerFailure? = null,
    val counts: Map<SyncEntityType, Int> = emptyMap(),
) {
    /** Успех только если синхронизация включена и обмен прошёл без отказа. */
    val ok: Boolean get() = !disabled && failure == null
}
