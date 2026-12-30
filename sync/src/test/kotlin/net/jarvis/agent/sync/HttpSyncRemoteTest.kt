package net.jarvis.agent.sync

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.Json
import net.jarvis.agent.server.HttpJarvisServerClient
import net.jarvis.agent.server.InMemoryServerSettings
import net.jarvis.agent.server.ServerEndpoint
import net.jarvis.agent.server.ServerFailure
import net.jarvis.agent.server.TransportResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpSyncRemoteTest {

    private val endpoint = ServerEndpoint("http://localhost:8150", "secret-token")

    private fun remoteOf(vararg results: TransportResult): Pair<HttpSyncRemote, RecordingTransport> {
        val transport = RecordingTransport(*results)
        val client = HttpJarvisServerClient(InMemoryServerSettings(endpoint), transport)
        return HttpSyncRemote(client) to transport
    }

    private fun change(
        type: SyncEntityType = SyncEntityType.NOTE,
        id: String = "phone:note:1",
        deleted: Boolean = false,
        baseVersion: Long? = 2L,
        payload: net.jarvis.agent.core.JsonValue? = Json.obj("text" to Json.str("Привет")),
    ) = SyncRecord(
        type = type,
        id = id,
        updatedAt = "2026-12-30T10:00:00",
        deleted = deleted,
        baseVersion = baseVersion,
        payload = payload,
    )

    // --- push ---

    @Test
    fun pushSendsJsonBodyToSyncPush() = runBlocking {
        val (remote, transport) = remoteOf(replyOf(200, "{\"cursor\":42,\"applied\":1,\"unchanged\":0,\"stale\":0,\"results\":[]}"))
        val result = remote.push("phone-1", listOf(change()))
        assertTrue(result.ok)
        val request = transport.last()
        assertEquals("POST", request.method)
        assertEquals("http://localhost:8150/api/v1/sync/push", request.url)
        assertEquals("Bearer secret-token", request.headers["Authorization"])
        assertEquals("application/json", request.headers["Content-Type"])
        assertEquals(
            "{\"device\":\"phone-1\",\"changes\":[{\"type\":\"note\",\"id\":\"phone:note:1\"," +
                "\"updated_at\":\"2026-12-30T10:00:00\",\"deleted\":false,\"base_version\":2," +
                "\"payload\":{\"text\":\"Привет\"}}]}",
            request.body,
        )
    }

    @Test
    fun pushTombstoneSendsNullPayloadAndBaseVersion() = runBlocking {
        val (remote, transport) = remoteOf(replyOf(200, "{\"cursor\":1,\"applied\":1,\"unchanged\":0,\"stale\":0,\"results\":[]}"))
        remote.push(
            "phone-1",
            listOf(change(type = SyncEntityType.TASK, id = "task-1", deleted = true, baseVersion = null, payload = null)),
        )
        assertEquals(
            "{\"device\":\"phone-1\",\"changes\":[{\"type\":\"task\",\"id\":\"task-1\"," +
                "\"updated_at\":\"2026-12-30T10:00:00\",\"deleted\":true,\"base_version\":null,\"payload\":null}]}",
            transport.last().body,
        )
    }

    @Test
    fun pushParsesAppliedResult() = runBlocking {
        val (remote, _) = remoteOf(
            replyOf(
                200,
                "{\"cursor\":42,\"applied\":1,\"unchanged\":0,\"stale\":0,\"results\":" +
                    "[{\"type\":\"note\",\"id\":\"n-1\",\"status\":\"applied\",\"version\":3,\"updated_at\":\"2026-12-30T10:00:00\"}]}",
            ),
        )
        val result = remote.push("phone-1", listOf(change(id = "n-1")))
        val value = result.valueOrNull()!!
        assertEquals(42L, value.cursor)
        assertEquals(1, value.applied)
        assertEquals(0, value.unchanged)
        assertEquals(0, value.stale)
        assertEquals(1, value.results.size)
        val ack = value.results[0]
        assertEquals(SyncEntityType.NOTE, ack.type)
        assertEquals("n-1", ack.id)
        assertEquals(PushStatus.APPLIED, ack.status)
        assertEquals(3L, ack.version)
        assertEquals("2026-12-30T10:00:00", ack.updatedAt)
    }

    @Test
    fun pushParsesUnchangedAndStaleStatuses() = runBlocking {
        val (remote, _) = remoteOf(
            replyOf(
                200,
                "{\"cursor\":7,\"applied\":0,\"unchanged\":1,\"stale\":1,\"results\":[" +
                    "{\"type\":\"note\",\"id\":\"n-1\",\"status\":\"unchanged\",\"version\":1,\"updated_at\":\"2026-12-30T10:00:00\"}," +
                    "{\"type\":\"task\",\"id\":\"t-1\",\"status\":\"stale\",\"version\":4,\"updated_at\":\"2026-12-30T12:00:00\"}]}",
            ),
        )
        val value = remote.push("phone-1", listOf(change())).valueOrNull()!!
        assertEquals(1, value.unchanged)
        assertEquals(1, value.stale)
        assertEquals(PushStatus.UNCHANGED, value.results[0].status)
        assertEquals(PushStatus.STALE, value.results[1].status)
        assertEquals(4L, value.results[1].version)
    }

    @Test
    fun pushValidationErrorMapsToHttpFailure() = runBlocking {
        val (remote, _) = remoteOf(
            replyOf(422, "{\"error\":{\"code\":\"validation_error\",\"message\":\"payload слишком большой\"}}"),
        )
        val failure = remote.push("phone-1", listOf(change())).failureOrNull()
        assertTrue(failure is ServerFailure.Http)
        val http = failure as ServerFailure.Http
        assertEquals(422, http.code)
        assertEquals("validation_error", http.errorCode)
        assertEquals("payload слишком большой", http.reason)
        assertEquals("payload слишком большой", http.message())
    }

    @Test
    fun pushUnauthorizedOn401() = runBlocking {
        val (remote, _) = remoteOf(replyOf(401, "{\"error\":{\"code\":\"unauthorized\"}}"))
        assertEquals(ServerFailure.Unauthorized, remote.push("phone-1", listOf(change())).failureOrNull())
    }

    @Test
    fun pushTimeoutIsMapped() = runBlocking {
        val (remote, _) = remoteOf(TransportResult.Timeout)
        assertEquals(ServerFailure.Timeout, remote.push("phone-1", listOf(change())).failureOrNull())
    }

    @Test
    fun pushNetworkErrorIsMapped() = runBlocking {
        val (remote, _) = remoteOf(TransportResult.Network("ConnectException"))
        val failure = remote.push("phone-1", listOf(change())).failureOrNull()
        assertTrue(failure is ServerFailure.Network)
        assertEquals("ConnectException", (failure as ServerFailure.Network).reason)
    }

    @Test
    fun pushWithoutCursorInResponseIsBadResponse() = runBlocking {
        val (remote, _) = remoteOf(replyOf(200, "{}"))
        val failure = remote.push("phone-1", listOf(change())).failureOrNull()
        assertTrue(failure is ServerFailure.BadResponse)
        assertEquals("bad_response", failure!!.code())
    }

    @Test
    fun pushUnknownStatusInResultsIsBadResponse() = runBlocking {
        val (remote, _) = remoteOf(
            replyOf(200, "{\"cursor\":1,\"results\":[{\"type\":\"note\",\"id\":\"n\",\"status\":\"teleported\",\"version\":1,\"updated_at\":\"2026-12-30T10:00:00\"}]}"),
        )
        assertTrue(remote.push("phone-1", listOf(change())).failureOrNull() is ServerFailure.BadResponse)
    }

    // --- pull ---

    @Test
    fun pullSendsCursorLimitAndSortedTypes() = runBlocking {
        val (remote, transport) = remoteOf(replyOf(200, "{\"cursor\":7,\"has_more\":false,\"changes\":[]}"))
        remote.pull("5", 200, setOf(SyncEntityType.TASK, SyncEntityType.NOTE))
        val request = transport.last()
        assertEquals("GET", request.method)
        assertEquals(
            "http://localhost:8150/api/v1/sync/pull?cursor=5&limit=200&types=note%2Ctask",
            request.url,
        )
        assertNull(request.body)
    }

    @Test
    fun pullOmitsCursorAndTypesWhenAbsent() = runBlocking {
        val (remote, transport) = remoteOf(replyOf(200, "{\"cursor\":0,\"has_more\":false,\"changes\":[]}"))
        remote.pull(null, 50, null)
        assertEquals("http://localhost:8150/api/v1/sync/pull?limit=50", transport.last().url)
    }

    @Test
    fun pullParsesChangesIncludingTombstoneAndSkipsForeignTypes() = runBlocking {
        val (remote, _) = remoteOf(
            replyOf(
                200,
                "{\"cursor\":7,\"has_more\":true,\"server_time\":\"2026-12-30T12:00:00\",\"changes\":[" +
                    "{\"type\":\"note\",\"id\":\"n-1\",\"updated_at\":\"2026-12-30T10:00:00\",\"deleted\":false,\"version\":2,\"payload\":{\"text\":\"Привет\"}}," +
                    "{\"type\":\"task\",\"id\":\"t-1\",\"updated_at\":\"2026-12-30T11:00:00\",\"deleted\":true,\"version\":1,\"payload\":null}," +
                    "{\"type\":\"event\",\"id\":\"e-1\",\"updated_at\":\"2026-12-30T11:00:00\",\"deleted\":false,\"version\":1,\"payload\":{}}]}",
            ),
        )
        val value = remote.pull(null, 200, SyncEntityType.SYNCED).valueOrNull()!!
        assertEquals(7L, value.cursor)
        assertTrue(value.hasMore)
        assertEquals("2026-12-30T12:00:00", value.serverTime)
        assertEquals(2, value.changes.size)
        val note = value.changes[0]
        assertEquals(SyncEntityType.NOTE, note.type)
        assertEquals("n-1", note.id)
        assertEquals("2026-12-30T10:00:00", note.updatedAt)
        assertFalse(note.deleted)
        assertEquals(2L, note.version)
        assertNull(note.baseVersion)
        assertEquals("Привет", note.payload?.getString("text"))
        val task = value.changes[1]
        assertTrue(task.deleted)
        assertNull(task.payload)
    }

    @Test
    fun pullWithoutCursorIsBadResponse() = runBlocking {
        val (remote, _) = remoteOf(replyOf(200, "{\"has_more\":false,\"changes\":[]}"))
        assertTrue(remote.pull(null, 10, null).failureOrNull() is ServerFailure.BadResponse)
    }

    @Test
    fun pullServerErrorMapsToHttp() = runBlocking {
        val (remote, _) = remoteOf(
            replyOf(503, "{\"error\":{\"code\":\"busy\",\"message\":\"Сервер занят\"}}"),
        )
        val failure = remote.pull("0", 10, null).failureOrNull()
        assertTrue(failure is ServerFailure.Http)
        assertEquals(503, (failure as ServerFailure.Http).code)
        assertEquals("Сервер занят", failure.reason)
    }

    // --- status ---

    @Test
    fun statusParsesExtendedFieldsAndSkipsForeignTypes() = runBlocking {
        val (remote, transport) = remoteOf(
            replyOf(
                200,
                "{\"notes\":2,\"journal\":5,\"last_sync\":\"2026-12-30T10:00:00\",\"server_time\":\"2026-12-30T10:01:00\"," +
                    "\"cursor\":42,\"entities\":{\"note\":3,\"journal\":4,\"reminder\":1,\"alarm\":0,\"task\":2,\"list\":1,\"setting\":7,\"event\":9}," +
                    "\"conflicts\":2,\"last_push\":\"2026-12-30T10:00:30\",\"last_pull\":\"2026-12-30T10:01:00\"}",
            ),
        )
        val info = remote.status().valueOrNull()!!
        val request = transport.last()
        assertEquals("http://localhost:8150/api/v1/sync/status", request.url)
        assertEquals(2, info.notes)
        assertEquals(5, info.journal)
        assertEquals("2026-12-30T10:00:00", info.lastSync)
        assertEquals("2026-12-30T10:01:00", info.serverTime)
        assertEquals(42L, info.cursor)
        assertEquals(2, info.conflicts)
        assertEquals("2026-12-30T10:00:30", info.lastPush)
        assertEquals("2026-12-30T10:01:00", info.lastPull)
        assertEquals(6, info.entities.size)
        assertEquals(3, info.entities[SyncEntityType.NOTE])
        assertEquals(4, info.entities[SyncEntityType.JOURNAL])
        assertEquals(1, info.entities[SyncEntityType.REMINDER])
        assertEquals(0, info.entities[SyncEntityType.ALARM])
        assertEquals(2, info.entities[SyncEntityType.TASK])
        assertEquals(1, info.entities[SyncEntityType.LIST])
    }

    @Test
    fun statusNotConfiguredWithoutEndpoint() = runBlocking {
        val transport = RecordingTransport(replyOf(200, "{}"))
        val remote = HttpSyncRemote(HttpJarvisServerClient(InMemoryServerSettings(null), transport))
        assertEquals(ServerFailure.NotConfigured, remote.status().failureOrNull())
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun statusUnauthorizedOn401() = runBlocking {
        val (remote, _) = remoteOf(replyOf(401, ""))
        assertEquals(ServerFailure.Unauthorized, remote.status().failureOrNull())
    }

    // --- conflicts ---

    @Test
    fun conflictsSendsLimitAndParsesItems() = runBlocking {
        val (remote, transport) = remoteOf(
            replyOf(
                200,
                "{\"items\":[" +
                    "{\"id\":5,\"type\":\"note\",\"entity_id\":\"phone:note:1\",\"incoming_updated_at\":\"2026-12-30T10:00:00\"," +
                    "\"stored_updated_at\":\"2026-12-30T12:00:00\",\"incoming_version\":1,\"stored_version\":1," +
                    "\"resolution\":\"kept_server\",\"at\":\"2026-12-30T12:00:01\"}," +
                    "{\"id\":4,\"type\":\"event\",\"entity_id\":\"e-1\",\"incoming_version\":null}],\"total\":2}",
            ),
        )
        val items = remote.conflicts(10).valueOrNull()!!
        assertEquals("http://localhost:8150/api/v1/sync/conflicts?limit=10", transport.last().url)
        assertEquals(1, items.size)
        val item = items[0]
        assertEquals(5L, item.id)
        assertEquals(SyncEntityType.NOTE, item.type)
        assertEquals("phone:note:1", item.entityId)
        assertEquals("2026-12-30T10:00:00", item.incomingUpdatedAt)
        assertEquals("2026-12-30T12:00:00", item.storedUpdatedAt)
        assertEquals(1L, item.incomingVersion)
        assertEquals(1L, item.storedVersion)
        assertEquals("kept_server", item.resolution)
        assertEquals("2026-12-30T12:00:01", item.at)
    }

    @Test
    fun conflictsWithoutItemsIsEmptyList() = runBlocking {
        val (remote, _) = remoteOf(replyOf(200, "{\"total\":0}"))
        assertEquals(emptyList<SyncConflict>(), remote.conflicts(50).valueOrNull())
    }
}
