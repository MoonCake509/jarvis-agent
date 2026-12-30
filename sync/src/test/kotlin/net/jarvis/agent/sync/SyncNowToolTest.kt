package net.jarvis.agent.sync

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.server.ServerFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncNowToolTest {

    private val device = "phone-1"
    private val clock = FixedClock(5_000L)
    private val t1 = 1_800_000_000_000L

    private val local = FakeLocalPort()
    private val remote = FakeRemotePort()
    private val state = InMemorySyncStateStore()

    private fun engineOf(pushBatchLimit: Int = 20): SyncEngine =
        SyncEngine(local, remote, state, device, clock, pushBatchLimit = pushBatchLimit)

    @Test
    fun specMatchesContract() = runBlocking {
        val tool = SyncNowTool(engineOf())
        assertEquals("sync.now", tool.spec.id)
        assertEquals(1, tool.spec.level(Args.EMPTY, DeviceState()))
        assertFalse(tool.spec.offline)
        assertEquals(ToolCategory.SECURITY, tool.spec.category)
        assertTrue(tool.spec.title.isNotBlank())
        assertTrue(tool.spec.args.fields.isEmpty())
        assertTrue(tool.spec.announced)
        assertTrue(tool.describe(Args.EMPTY).isNotBlank())
    }

    @Test
    fun syncToolsReturnsSingleSyncTool() = runBlocking {
        val tools = syncTools(engineOf())
        assertEquals(1, tools.size)
        assertEquals("sync.now", tools[0].spec.id)
    }

    @Test
    fun successReportsSentAcceptedAndConflicts() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1)
        remote.pullHandler = { _, _, _ ->
            SyncRemoteResult.Ok(
                PullResult(3, false, null, listOf(serverRecord(SyncEntityType.NOTE, "other:note:1", SyncTime.format(t1), payload = textPayload("чужое")))),
            )
        }
        val tool = SyncNowTool(engineOf())
        assertFalse(tool.verify(Args.EMPTY))
        val result = tool.execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertEquals("Синхронизация: отправлено 1, принято 1, конфликтов 0.", result.message)
        assertEquals("1", result.data["pushed"])
        assertEquals("1", result.data["applied"])
        assertEquals("0", result.data["conflicts"])
        assertEquals("3", result.data["cursor"])
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun successMessageIncludesConflicts() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1, version = 1L)
        remote.pushHandler = { _, changes ->
            SyncRemoteResult.Ok(
                PushResult(
                    cursor = 2, applied = 0, unchanged = 0, stale = 1,
                    results = listOf(
                        PushAck(SyncEntityType.NOTE, changes[0].id, PushStatus.STALE, 2L, SyncTime.format(t1 + 60_000)),
                    ),
                ),
            )
        }
        val result = SyncNowTool(engineOf()).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertEquals("Синхронизация: отправлено 1, принято 0, конфликтов 1.", result.message)
        assertEquals("1", result.data["conflicts"])
    }

    @Test
    fun disabledSyncGivesHonestText() = runBlocking {
        state.setEnabled(false)
        val tool = SyncNowTool(engineOf())
        val result = tool.execute(Args.EMPTY, "u1")
        assertFalse(result.ok)
        assertEquals("Синхронизация выключена в настройках.", result.message)
        assertEquals("disabled", result.failure)
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun serverFailureGivesHonestText() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1)
        remote.pushHandler = { _, _ -> SyncRemoteResult.Failed(ServerFailure.Unauthorized) }
        val tool = SyncNowTool(engineOf())
        val result = tool.execute(Args.EMPTY, "u1")
        assertFalse(result.ok)
        assertTrue(result.message.contains("Синхронизация не удалась."))
        assertTrue(result.message.contains("Сервер не принял токен."))
        assertEquals("unauthorized", result.failure)
        assertEquals("unauthorized", result.data["failure"])
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun failureAfterPartialPushMentionsSentCount() = runBlocking {
        local.addLocal(SyncEntityType.NOTE, "dev:note:1", t1)
        local.addLocal(SyncEntityType.NOTE, "dev:note:2", t1 + 1)
        var calls = 0
        val auto = remote.pushHandler
        remote.pushHandler = { d, changes ->
            calls++
            if (calls == 2) SyncRemoteResult.Failed(ServerFailure.Timeout) else auto(d, changes)
        }
        val result = SyncNowTool(engineOf(pushBatchLimit = 1)).execute(Args.EMPTY, "u1")
        assertFalse(result.ok)
        assertTrue(result.message.contains("Сервер не ответил вовремя."))
        assertTrue(result.message.contains("Успел отправить записей: 1."))
        assertEquals("timeout", result.failure)
        assertEquals("1", result.data["pushed"])
    }
}
