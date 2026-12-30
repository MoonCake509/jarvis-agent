package net.jarvis.agent.sync

import net.jarvis.agent.server.ServerFailure

/** Результат обращения к серверу синхронизации: данные или честная причина отказа. */
sealed class SyncRemoteResult<out T> {
    data class Ok<T>(val value: T) : SyncRemoteResult<T>()
    data class Failed(val failure: ServerFailure) : SyncRemoteResult<Nothing>()

    val ok: Boolean get() = this is Ok

    fun valueOrNull(): T? = (this as? Ok)?.value

    fun failureOrNull(): ServerFailure? = (this as? Failed)?.failure
}

/**
 * Локальная сторона синхронизации. pending отдаёт dirty-записи (и заводит
 * недостающие метки для строк, появившихся до синхронизации), acknowledge
 * принимает ответы сервера, apply применяет входящие записи по LWW.
 */
interface SyncLocalPort {
    suspend fun pending(limit: Int): List<SyncRecord>
    suspend fun acknowledge(acks: List<PushAck>)
    suspend fun apply(records: List<SyncRecord>): ApplyOutcome
    suspend fun counts(): Map<SyncEntityType, Int>
}

interface SyncRemotePort {
    suspend fun push(device: String, changes: List<SyncRecord>): SyncRemoteResult<PushResult>
    suspend fun pull(cursor: String?, limit: Int, types: Set<SyncEntityType>?): SyncRemoteResult<PullResult>
    suspend fun status(): SyncRemoteResult<SyncStatusInfo>
    suspend fun conflicts(limit: Int): SyncRemoteResult<List<SyncConflict>>
}

/** Настройки и состояние синхронизации на устройстве. */
interface SyncStateStore {
    suspend fun enabled(): Boolean
    suspend fun setEnabled(value: Boolean)
    suspend fun cursor(): String?
    suspend fun setCursor(value: String?)
    suspend fun lastPushMillis(): Long?
    suspend fun setLastPushMillis(value: Long)
    suspend fun lastPullMillis(): Long?
    suspend fun setLastPullMillis(value: Long)
}

class InMemorySyncStateStore(enabled: Boolean = true) : SyncStateStore {

    private var enabled: Boolean = enabled
    private var cursor: String? = null
    private var lastPushMillis: Long? = null
    private var lastPullMillis: Long? = null

    override suspend fun enabled(): Boolean = enabled

    override suspend fun setEnabled(value: Boolean) { enabled = value }

    override suspend fun cursor(): String? = cursor

    override suspend fun setCursor(value: String?) { cursor = value }

    override suspend fun lastPushMillis(): Long? = lastPushMillis

    override suspend fun setLastPushMillis(value: Long) { lastPushMillis = value }

    override suspend fun lastPullMillis(): Long? = lastPullMillis

    override suspend fun setLastPullMillis(value: Long) { lastPullMillis = value }
}
