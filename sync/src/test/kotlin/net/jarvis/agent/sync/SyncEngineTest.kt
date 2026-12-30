package net.jarvis.agent.sync

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.server.ServerFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncEngineTest {

    private val device = "phone-1"
    private val clock = FixedClock(5_000L)
    private val t1 = 1_800_000_000_000L
    private val t2 = t1 + 60_000L
    private val t3 = t1 + 120_000L

    private val local = FakeLocalPort()
    private val remote = FakeRemotePort()
    private val state = InMemorySyncStateStore()

    private fun engineOf(
        pushBatchLimit: Int = 20,
        pullLimit: Int = 200,
        maxPullPages: Int = SyncEngine.MAX_PULL_PAGES,
    ): SyncEngine = SyncEngine(local, remote, state, device, clock, pushBatchLimit, pullLimit, maxPullPages)

    private fun at(millis: Long): String = SyncTime.format(millis)

    // --- выключенная синхронизация ---

    @Test
    fun disabledReturnsDisabledReport() = runBlocking {
        state.setEnabled(false)
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1)
        val report = engineOf().syncNow()
        assertTrue(report.disabled)
        assertFalse(report.ok)
        assertTrue(remote.pushCalls.isEmpty())
        assertTrue(remote.pullCalls.isEmpty())
        assertEquals(0, local.pendingCalls)
    }

    @Test
    fun disabledKeepsCursor() = runBlocking {
        state.setEnabled(false)
        state.setCursor("7")
        val report = engineOf().syncNow()
        assertEquals("7", report.cursor)
        assertEquals("7", state.cursor())
        assertNull(state.lastPullMillis())
    }

    // --- пустой обмен ---

    @Test
    fun emptySyncSavesPullTimeAndCursor() = runBlocking {
        val report = engineOf().syncNow()
        assertTrue(report.ok)
        assertEquals(0, report.pushed)
        assertEquals(0, report.pulled)
        assertEquals(1, report.pages)
        assertEquals("0", state.cursor())
        assertEquals(5_000L, state.lastPullMillis())
        assertNull(state.lastPushMillis())
        assertTrue(remote.pushCalls.isEmpty())
    }

    @Test
    fun reportIncludesCounts() = runBlocking {
        local.countsValue = mapOf(SyncEntityType.NOTE to 2, SyncEntityType.TASK to 1)
        val report = engineOf().syncNow()
        assertEquals(mapOf(SyncEntityType.NOTE to 2, SyncEntityType.TASK to 1), report.counts)
    }

    // --- push ---

    @Test
    fun pushSendsDeviceAndRecords() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1, payload = textPayload("привет"))
        val report = engineOf().syncNow()
        assertEquals(1, remote.pushCalls.size)
        assertEquals(device, remote.pushCalls[0].device)
        val change = remote.pushCalls[0].changes[0]
        assertEquals(SyncEntityType.NOTE, change.type)
        assertEquals("dev:note:1", change.id)
        assertEquals(at(t1), change.updatedAt)
        assertFalse(change.deleted)
        assertNull(change.baseVersion)
        assertEquals(textPayload("привет"), change.payload)
        assertEquals(1, report.pushed)
        assertEquals(1, report.serverApplied)
    }

    @Test
    fun pushAcksClearDirtyAndWriteVersion() = runBlocking {
        val entry = local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1)
        engineOf().syncNow()
        assertFalse(entry.dirty)
        assertEquals(1L, entry.version)
        assertEquals(1L, entry.baseVersion)
    }

    @Test
    fun pushSendsBaseVersionFromLastKnownServerVersion() = runBlocking {
        local.addLocal(SyncEntityType.TASK, "dev:task:4", t1, version = 4L, baseVersion = 4L)
        engineOf().syncNow()
        assertEquals(4L, remote.pushCalls[0].changes[0].baseVersion)
        assertEquals(5L, local.entries["dev:task:4"]!!.version)
    }

    @Test
    fun pushSendsTombstoneWithoutPayload() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:2", t1, deleted = true)
        engineOf().syncNow()
        val change = remote.pushCalls[0].changes[0]
        assertTrue(change.deleted)
        assertNull(change.payload)
    }

    @Test
    fun pushSplitsIntoBatchesOfBatchLimit() = runBlocking {
        for (i in 1..5) local.addLocal(SyncEntityType.NOTE, "dev:note:$i", t1 + i)
        val report = engineOf(pushBatchLimit = 2).syncNow()
        assertEquals(3, remote.pushCalls.size)
        assertEquals(listOf(2, 2, 1), remote.pushCalls.map { it.changes.size })
        assertEquals(5, report.pushed)
        assertTrue(local.entries.values.none { it.dirty })
    }

    @Test
    fun pushUnchangedAckIsCounted() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1, version = 3L)
        remote.pushHandler = { _, changes ->
            SyncRemoteResult.Ok(
                PushResult(
                    cursor = 1, applied = 0, unchanged = 1, stale = 0,
                    results = listOf(PushAck(SyncEntityType.NOTE, changes[0].id, PushStatus.UNCHANGED, 3L, at(t1))),
                ),
            )
        }
        val report = engineOf().syncNow()
        assertEquals(1, report.serverUnchanged)
        assertEquals(0, report.serverApplied)
        assertEquals(0, report.conflicts)
        assertFalse(local.entries["dev:note:1"]!!.dirty)
        assertEquals(3L, local.entries["dev:note:1"]!!.version)
    }

    @Test
    fun pushStaleAckCountsConflictAndClearsDirty() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1, version = 1L)
        remote.pushHandler = { _, changes ->
            SyncRemoteResult.Ok(
                PushResult(
                    cursor = 9, applied = 0, unchanged = 0, stale = 1,
                    results = listOf(PushAck(SyncEntityType.NOTE, changes[0].id, PushStatus.STALE, 5L, at(t2))),
                ),
            )
        }
        val report = engineOf().syncNow()
        assertEquals(1, report.serverStale)
        assertEquals(1, report.conflicts)
        val entry = local.entries["dev:note:1"]!!
        assertFalse(entry.dirty)
        assertEquals(5L, entry.version)
        assertEquals(5L, entry.baseVersion)
        assertEquals(t2, entry.updatedAtMillis)
    }

    @Test
    fun pushUnauthorizedFailsHonestly() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1)
        remote.pushHandler = { _, _ -> SyncRemoteResult.Failed(ServerFailure.Unauthorized) }
        val report = engineOf().syncNow()
        assertEquals(ServerFailure.Unauthorized, report.failure)
        assertFalse(report.ok)
        assertEquals(0, report.pushed)
        assertTrue(local.entries["dev:note:1"]!!.dirty)
        assertNull(state.lastPushMillis())
        assertTrue(remote.pullCalls.isEmpty())
    }

    @Test
    fun pushTimeoutFailsHonestly() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1)
        remote.pushHandler = { _, _ -> SyncRemoteResult.Failed(ServerFailure.Timeout) }
        val report = engineOf().syncNow()
        assertEquals(ServerFailure.Timeout, report.failure)
        assertFalse(report.ok)
        assertTrue(local.entries["dev:note:1"]!!.dirty)
    }

    @Test
    fun pushNetworkErrorFailsHonestly() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1)
        remote.pushHandler = { _, _ -> SyncRemoteResult.Failed(ServerFailure.Network("ConnectException")) }
        val report = engineOf().syncNow()
        val failure = report.failure
        assertTrue(failure is ServerFailure.Network)
        assertEquals("ConnectException", (failure as ServerFailure.Network).reason)
        assertEquals("network", failure.code())
    }

    @Test
    fun secondPushBatchFailureKeepsFirstAck() = runBlocking {
        for (i in 1..3) local.addLocal(SyncEntityType.NOTE, "dev:note:$i", t1 + i)
        var calls = 0
        val auto = remote.pushHandler
        remote.pushHandler = { d, changes ->
            calls++
            if (calls == 2) SyncRemoteResult.Failed(ServerFailure.Timeout) else auto(d, changes)
        }
        val report = engineOf(pushBatchLimit = 2).syncNow()
        assertEquals(ServerFailure.Timeout, report.failure)
        assertEquals(2, report.pushed)
        assertFalse(local.entries["dev:note:1"]!!.dirty)
        assertFalse(local.entries["dev:note:2"]!!.dirty)
        assertTrue(local.entries["dev:note:3"]!!.dirty)
        assertEquals(5_000L, state.lastPushMillis())
        assertTrue(remote.pullCalls.isEmpty())
    }

    // --- pull и LWW ---

    @Test
    fun pullAppliesNewerServerRecord() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1, payload = textPayload("старое"), dirty = false, version = 1L)
        remote.pullHandler = { _, _, _ ->
            SyncRemoteResult.Ok(
                PullResult(1, false, at(t1), listOf(serverRecord(SyncEntityType.NOTE, "dev:note:1", at(t2), version = 2L, payload = textPayload("сервер")))),
            )
        }
        val report = engineOf().syncNow()
        assertEquals(1, report.pulled)
        assertEquals(1, report.applied)
        val entry = local.entries["dev:note:1"]!!
        assertEquals(textPayload("сервер"), entry.payload)
        assertEquals(2L, entry.version)
        assertEquals(t2, entry.updatedAtMillis)
    }

    @Test
    fun pullKeepsLocalWhenLocalIsNewer() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t2, payload = textPayload("моё"))
        remote.pullHandler = { _, _, _ ->
            SyncRemoteResult.Ok(
                PullResult(1, false, null, listOf(serverRecord(SyncEntityType.NOTE, "dev:note:1", at(t1), version = 1L, payload = textPayload("сервер")))),
            )
        }
        val report = engineOf().syncNow()
        // push прошёл (запись применилась), а затем пришла более старая серверная — её пропускаем.
        assertEquals(1, report.skipped)
        assertEquals(0, report.applied)
        assertEquals(0, report.conflicts)
        assertEquals(textPayload("моё"), local.entries["dev:note:1"]!!.payload)
    }

    @Test
    fun pullTieWithDirtyLocalWinsAsConflict() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1, payload = textPayload("моё"))
        // push отвечает без ack (results пуст): запись остаётся dirty и доходит до pull.
        remote.pushHandler = { _, _ -> SyncRemoteResult.Ok(PushResult(0, 0, 0, 0, emptyList())) }
        remote.pullHandler = { _, _, _ ->
            SyncRemoteResult.Ok(
                PullResult(1, false, null, listOf(serverRecord(SyncEntityType.NOTE, "dev:note:1", at(t1), version = 2L, payload = textPayload("сервер")))),
            )
        }
        val report = engineOf().syncNow()
        assertEquals(1, report.conflicts)
        assertEquals(textPayload("моё"), local.entries["dev:note:1"]!!.payload)
        assertTrue(local.entries["dev:note:1"]!!.dirty)
    }

    @Test
    fun pullTieWithCleanLocalAdoptsEchoWithoutConflict() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1, payload = textPayload("текст"), dirty = true, version = 1L)
        val echo = serverRecord(SyncEntityType.NOTE, "dev:note:1", at(t1), version = 2L, payload = textPayload("текст"))
        remote.pullHandler = { _, _, _ -> SyncRemoteResult.Ok(PullResult(4, false, null, listOf(echo))) }
        val report = engineOf().syncNow()
        // push применился (версия 2), затем pull принёс эхо с тем же временем и содержимым.
        assertEquals(0, report.applied)
        assertEquals(0, report.conflicts)
        val entry = local.entries["dev:note:1"]!!
        assertEquals(2L, entry.version)
        assertFalse(entry.dirty)
    }

    @Test
    fun pullTieWithCleanLocalAdoptsServerContent() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1, payload = textPayload("старое"), dirty = false, version = 1L)
        remote.pullHandler = { _, _, _ ->
            SyncRemoteResult.Ok(
                PullResult(1, false, null, listOf(serverRecord(SyncEntityType.NOTE, "dev:note:1", at(t1), version = 3L, payload = textPayload("сервер")))),
            )
        }
        val report = engineOf().syncNow()
        assertEquals(1, report.applied)
        assertEquals(0, report.conflicts)
        assertEquals(textPayload("сервер"), local.entries["dev:note:1"]!!.payload)
        assertEquals(3L, local.entries["dev:note:1"]!!.version)
    }

    @Test
    fun pullTombstoneDeletesLocal() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1, dirty = false, version = 1L)
        remote.pullHandler = { _, _, _ ->
            SyncRemoteResult.Ok(
                PullResult(1, false, null, listOf(serverRecord(SyncEntityType.NOTE, "dev:note:1", at(t2), deleted = true, version = 2L))),
            )
        }
        val report = engineOf().syncNow()
        assertEquals(1, report.applied)
        val entry = local.entries["dev:note:1"]!!
        assertTrue(entry.deleted)
        assertEquals(2L, entry.version)
        assertNull(entry.payload)
    }

    @Test
    fun pullOlderTombstoneIsSkippedWhenLocalDirtyAndNewer() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t2, payload = textPayload("моё"))
        // push без ack оставляет запись dirty, чтобы проверить именно локальный LWW в pull.
        remote.pushHandler = { _, _ -> SyncRemoteResult.Ok(PushResult(0, 0, 0, 0, emptyList())) }
        remote.pullHandler = { _, _, _ ->
            SyncRemoteResult.Ok(
                PullResult(1, false, null, listOf(serverRecord(SyncEntityType.NOTE, "dev:note:1", at(t1), deleted = true, version = 2L))),
            )
        }
        val report = engineOf().syncNow()
        assertEquals(1, report.skipped)
        assertFalse(local.entries["dev:note:1"]!!.deleted)
        assertTrue(local.entries["dev:note:1"]!!.dirty)
    }

    @Test
    fun pullNewRecordIsCreatedLocally() = runBlocking {
        remote.pullHandler = { _, _, _ ->
            SyncRemoteResult.Ok(
                PullResult(2, false, null, listOf(serverRecord(SyncEntityType.NOTE, "other:note:9", at(t1), version = 1L, payload = textPayload("с другого"))) ),
            )
        }
        val report = engineOf().syncNow()
        assertEquals(1, report.applied)
        assertEquals(textPayload("с другого"), local.entries["other:note:9"]!!.payload)
        assertFalse(local.entries["other:note:9"]!!.dirty)
    }

    @Test
    fun pullTombstoneForUnknownRecordIsSkipped() = runBlocking {
        remote.pullHandler = { _, _, _ ->
            SyncRemoteResult.Ok(
                PullResult(1, false, null, listOf(serverRecord(SyncEntityType.NOTE, "other:note:9", at(t1), deleted = true, version = 2L))),
            )
        }
        val report = engineOf().syncNow()
        assertEquals(1, report.skipped)
        assertTrue(local.entries.isEmpty())
    }

    // --- пагинация ---

    @Test
    fun pullPaginatesWhileHasMore() = runBlocking {
        remote.pullHandler = { cursor, _, _ ->
            if (cursor == null) {
                SyncRemoteResult.Ok(
                    PullResult(2, true, null, listOf(
                        serverRecord(SyncEntityType.NOTE, "other:note:1", at(t1), payload = textPayload("1")),
                        serverRecord(SyncEntityType.NOTE, "other:note:2", at(t1), payload = textPayload("2")),
                    )),
                )
            } else {
                SyncRemoteResult.Ok(
                    PullResult(4, false, null, listOf(serverRecord(SyncEntityType.NOTE, "other:note:3", at(t1), payload = textPayload("3")))),
                )
            }
        }
        val report = engineOf().syncNow()
        assertEquals(2, report.pages)
        assertEquals(3, report.pulled)
        assertEquals(3, report.applied)
        assertEquals(listOf(null, "2"), remote.pullCalls.map { it.cursor })
        assertEquals("4", state.cursor())
        assertEquals(3, local.entries.size)
    }

    @Test
    fun pullPassesLimitAndSyncedTypes() = runBlocking {
        engineOf(pullLimit = 50).syncNow()
        val call = remote.pullCalls[0]
        assertEquals(50, call.limit)
        assertEquals(SyncEntityType.SYNCED, call.types)
        assertEquals(6, call.types?.size)
        // setting и event клиент не синхронизирует: в перечисление они не входят.
        assertNull(SyncEntityType.fromWire("event"))
        assertNull(SyncEntityType.fromWire("setting"))
        assertFalse(call.types!!.any { it.wire == "event" || it.wire == "setting" })
    }

    @Test
    fun pullStopsAtMaxPagesAndContinuesNextRun() = runBlocking {
        remote.pullHandler = { cursor, _, _ ->
            val next = (cursor?.toLongOrNull() ?: 0L) + 1L
            SyncRemoteResult.Ok(
                PullResult(next, true, null, listOf(serverRecord(SyncEntityType.NOTE, "other:note:$next", at(t1), payload = textPayload("x$next")))),
            )
        }
        val report = engineOf(maxPullPages = 2).syncNow()
        assertTrue(report.ok)
        assertEquals(2, report.pages)
        assertEquals("2", state.cursor())
        assertEquals(2, remote.pullCalls.size)
        engineOf(maxPullPages = 2).syncNow()
        assertEquals("2", remote.pullCalls[2].cursor)
    }

    @Test
    fun pullStartsFromSavedCursor() = runBlocking {
        state.setCursor("5")
        engineOf().syncNow()
        assertEquals("5", remote.pullCalls[0].cursor)
    }

    // --- ошибки и повторные прогоны ---

    @Test
    fun pullFailureKeepsSavedCursor() = runBlocking {
        state.setCursor("5")
        remote.pullHandler = { _, _, _ -> SyncRemoteResult.Failed(ServerFailure.Timeout) }
        val report = engineOf().syncNow()
        assertEquals(ServerFailure.Timeout, report.failure)
        assertEquals("5", report.cursor)
        assertEquals("5", state.cursor())
        assertNull(state.lastPullMillis())
    }

    @Test
    fun pullFailureAfterPushKeepsAckedPush() = runBlocking {
        val entry = local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1)
        remote.pullHandler = { _, _, _ -> SyncRemoteResult.Failed(ServerFailure.Network("UnknownHostException")) }
        val report = engineOf().syncNow()
        assertTrue(report.failure is ServerFailure.Network)
        assertEquals(1, report.pushed)
        assertFalse(entry.dirty)
        assertEquals(1L, entry.version)
        assertNull(state.cursor())
    }

    @Test
    fun cursorIsNotSavedWhenApplyFails() = runBlocking {
        state.setCursor("3")
        local.applyThrows = true
        remote.pullHandler = { _, _, _ ->
            SyncRemoteResult.Ok(
                PullResult(9, false, null, listOf(serverRecord(SyncEntityType.NOTE, "other:note:1", at(t1), payload = textPayload("x")))),
            )
        }
        val result = runCatching { engineOf().syncNow() }
        assertTrue(result.isFailure)
        assertEquals("3", state.cursor())
    }

    @Test
    fun rerunAfterPullFailureDoesNotDuplicateRecords() = runBlocking {
        val page = PullResult(1, false, null, listOf(serverRecord(SyncEntityType.NOTE, "other:note:1", at(t1), version = 1L, payload = textPayload("x"))))
        remote.pullHandler = { _, _, _ -> SyncRemoteResult.Failed(ServerFailure.Timeout) }
        val failed = engineOf().syncNow()
        assertFalse(failed.ok)
        assertTrue(local.entries.isEmpty())

        // Сервер отдаёт страницу только начиная с нулевого курсора — как настоящий.
        remote.pullHandler = { cursor, _, _ ->
            if (cursor == null) {
                SyncRemoteResult.Ok(page)
            } else {
                SyncRemoteResult.Ok(PullResult(page.cursor, false, null, emptyList()))
            }
        }
        val report = engineOf().syncNow()
        assertTrue(report.ok)
        assertEquals(1, report.applied)
        assertEquals(1, local.entries.size)

        val again = engineOf().syncNow()
        assertTrue(again.ok)
        assertEquals(0, again.pulled)
        assertEquals(1, local.entries.size)
    }

    @Test
    fun repeatedRunDoesNotPushSameRecordTwice() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1)
        engineOf().syncNow()
        val second = engineOf().syncNow()
        assertEquals(1, remote.pushCalls.size)
        assertEquals(0, second.pushed)
    }

    @Test
    fun lastPushAndPullTimesComeFromClock() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1)
        clock.set(7_000L)
        val report = engineOf().syncNow()
        assertEquals(7_000L, report.lastPushMillis)
        assertEquals(7_000L, report.lastPullMillis)
        assertEquals(7_000L, state.lastPushMillis())
        assertEquals(7_000L, state.lastPullMillis())
    }

    @Test
    fun stalePushThenPullConvergesToServer() = runBlocking {
        val entry = local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1, payload = textPayload("моё"), version = 1L)
        remote.pushHandler = { _, changes ->
            SyncRemoteResult.Ok(
                PushResult(
                    cursor = 5, applied = 0, unchanged = 0, stale = 1,
                    results = listOf(PushAck(SyncEntityType.NOTE, changes[0].id, PushStatus.STALE, 2L, at(t2))),
                ),
            )
        }
        remote.pullHandler = { _, _, _ ->
            SyncRemoteResult.Ok(
                PullResult(6, false, null, listOf(serverRecord(SyncEntityType.NOTE, "dev:note:1", at(t2), version = 2L, payload = textPayload("сервер")))),
            )
        }
        val report = engineOf().syncNow()
        assertTrue(report.ok)
        assertEquals(1, report.serverStale)
        assertEquals(1, report.conflicts)
        assertEquals(1, report.applied)
        assertEquals(textPayload("сервер"), entry.payload)
        assertFalse(entry.dirty)
        assertEquals(2L, entry.version)
    }

    @Test
    fun reportOkFalseOnlyWhenDisabledOrFailed() = runBlocking {
        assertTrue(engineOf().syncNow().ok)
        remote.pullHandler = { _, _, _ -> SyncRemoteResult.Failed(ServerFailure.BadResponse("мусор")) }
        val failed = engineOf().syncNow()
        assertFalse(failed.ok)
        assertTrue(failed.failure is ServerFailure.BadResponse)
    }
}
