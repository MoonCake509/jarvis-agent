package net.jarvis.agent.sync

import net.jarvis.agent.core.JsonValue
import net.jarvis.agent.server.JarvisServerClient
import net.jarvis.agent.server.ServerFailure
import net.jarvis.agent.server.ServerResult

/**
 * Серверный порт синхронизации поверх JarvisServerClient. Методы клиента
 * синхронные (HttpURLConnection), поэтому здесь обычные вызовы без переключения
 * потоков: движок вызывает порт из корутины, а тайм-аут задан в ServerEndpoint.
 */
class HttpSyncRemote(private val client: JarvisServerClient) : SyncRemotePort {

    override suspend fun push(device: String, changes: List<SyncRecord>): SyncRemoteResult<PushResult> =
        call({ client.post(PUSH_PATH, SyncJson.pushBody(device, changes)) }, SyncJson::pushResult)

    override suspend fun pull(
        cursor: String?,
        limit: Int,
        types: Set<SyncEntityType>?,
    ): SyncRemoteResult<PullResult> {
        val query = LinkedHashMap<String, String>()
        if (!cursor.isNullOrBlank()) query["cursor"] = cursor
        query["limit"] = limit.toString()
        if (!types.isNullOrEmpty()) {
            query["types"] = types.sortedBy { it.wire }.joinToString(",") { it.wire }
        }
        return call({ client.get(PULL_PATH, query) }, SyncJson::pullResult)
    }

    override suspend fun status(): SyncRemoteResult<SyncStatusInfo> =
        call({ client.get(STATUS_PATH) }, SyncJson::statusInfo)

    override suspend fun conflicts(limit: Int): SyncRemoteResult<List<SyncConflict>> =
        call({ client.get(CONFLICTS_PATH, mapOf("limit" to limit.toString())) }, SyncJson::conflicts)

    private fun <T> call(
        request: () -> ServerResult<JsonValue>,
        parse: (JsonValue) -> T,
    ): SyncRemoteResult<T> = when (val result = request()) {
        is ServerResult.Ok -> try {
            SyncRemoteResult.Ok(parse(result.value))
        } catch (e: RuntimeException) {
            SyncRemoteResult.Failed(
                ServerFailure.BadResponse("не разобрал ответ синхронизации: " + e.javaClass.simpleName),
            )
        }
        is ServerResult.Failed -> SyncRemoteResult.Failed(result.failure)
    }

    companion object {
        const val PUSH_PATH = "/api/v1/sync/push"
        const val PULL_PATH = "/api/v1/sync/pull"
        const val STATUS_PATH = "/api/v1/sync/status"
        const val CONFLICTS_PATH = "/api/v1/sync/conflicts"
    }
}
