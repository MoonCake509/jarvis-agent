package net.jarvis.agent

import net.jarvis.agent.bridge.AppHomeSettings
import net.jarvis.agent.bridge.AppHomeTransport
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolRegistry
import net.jarvis.agent.di.Stage5Ports
import net.jarvis.agent.di.registerStage5
import net.jarvis.agent.server.ServerFailure
import net.jarvis.agent.settings.InMemorySettingsStore
import net.jarvis.agent.settings.InMemoryTokenStore
import net.jarvis.agent.sync.ApplyOutcome
import net.jarvis.agent.sync.InMemorySyncStateStore
import net.jarvis.agent.sync.PushAck
import net.jarvis.agent.sync.PushResult
import net.jarvis.agent.sync.PullResult
import net.jarvis.agent.sync.SyncConflict
import net.jarvis.agent.sync.SyncEngine
import net.jarvis.agent.sync.SyncEntityType
import net.jarvis.agent.sync.SyncLocalPort
import net.jarvis.agent.sync.SyncRecord
import net.jarvis.agent.sync.SyncRemotePort
import net.jarvis.agent.sync.SyncRemoteResult
import net.jarvis.agent.sync.SyncStatusInfo
import net.jarvis.agent.tools.home.HomeAssistantHub
import net.jarvis.agent.tools.system.CallHistoryReader
import net.jarvis.agent.tools.system.CallLookup
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Сквозная сборка инструментов этапа 5: умный дом, сводки, сигналы, трекер, синхронизация. */
class Stage5AppTest {

    private class EmptyLocalPort : SyncLocalPort {

        override suspend fun pending(limit: Int): List<SyncRecord> = emptyList()

        override suspend fun acknowledge(acks: List<PushAck>) = Unit

        override suspend fun apply(records: List<SyncRecord>): ApplyOutcome = ApplyOutcome()

        override suspend fun counts(): Map<SyncEntityType, Int> = emptyMap()
    }

    private class FailingRemotePort : SyncRemotePort {

        override suspend fun push(device: String, changes: List<SyncRecord>): SyncRemoteResult<PushResult> =
            SyncRemoteResult.Failed(ServerFailure.NotConfigured)

        override suspend fun pull(
            cursor: String?,
            limit: Int,
            types: Set<SyncEntityType>?,
        ): SyncRemoteResult<PullResult> = SyncRemoteResult.Failed(ServerFailure.NotConfigured)

        override suspend fun status(): SyncRemoteResult<SyncStatusInfo> =
            SyncRemoteResult.Failed(ServerFailure.NotConfigured)

        override suspend fun conflicts(limit: Int): SyncRemoteResult<List<SyncConflict>> =
            SyncRemoteResult.Failed(ServerFailure.NotConfigured)
    }

    private class NoCalls : CallHistoryReader {

        override suspend fun lastCallTo(nameKey: String): CallLookup = CallLookup.NoCalls
    }

    private class Rig {

        val transport = FakeServerTransport()
        val client = fakeServerClient(transport)
        private val settings = InMemorySettingsStore()
        private val tokens = InMemoryTokenStore()
        private val homeSettings = AppHomeSettings(settings, tokens)
        val hub = HomeAssistantHub(AppHomeTransport(homeSettings, 300L), homeSettings)
        val engine = SyncEngine(
            local = EmptyLocalPort(),
            remote = FailingRemotePort(),
            state = InMemorySyncStateStore(enabled = false),
            deviceId = "test-device",
            clock = FixedClock(1_700_000_000_000L),
        )
        val registry = ToolRegistry()

        init {
            registerStage5(
                registry,
                Stage5Ports(
                    client = client,
                    hub = hub,
                    engine = engine,
                    callHistory = NoCalls(),
                ),
            )
        }

        fun tool(id: String): Tool = registry.byId(id) ?: error("нет инструмента " + id)

        fun level(id: String): Int = tool(id).spec.level(
            Args.EMPTY,
            DeviceState(locked = false, offline = false, incomingCall = false),
        )

        fun run(id: String, args: Args = Args.EMPTY): net.jarvis.agent.core.ToolResult =
            runBlocking { tool(id).execute(args, "u-" + id) }
    }

    private val homeIds = listOf(
        "home.light",
        "home.climate",
        "home.cover",
        "home.lock",
        "home.garage",
        "home.scene",
        "home.alarm",
        "home.camera",
        "home.media",
        "home.kettle",
        "home.consumption",
    )

    @Test
    fun registersEveryStage5Tool() {
        val rig = Rig()
        val expected = homeIds + listOf(
            "digest.morning",
            "digest.evening",
            "digest.week",
            "anomalies.list",
            "proactive.report_task",
            "proactive.traffic_meeting",
            "proactive.telegram_autoreply",
            "proactive.call_reminder",
            "tracker.report",
            "sync.now",
        )

        for (id in expected) assertNotNull("нет инструмента " + id, rig.registry.byId(id))
        assertEquals(expected.size, rig.registry.size())
    }

    @Test
    fun homeLevelsFollowSpec() {
        val rig = Rig()

        assertEquals(1, rig.level("home.light"))
        assertEquals(1, rig.level("home.climate"))
        assertEquals(1, rig.level("home.cover"))
        assertEquals(1, rig.level("home.media"))
        assertEquals(1, rig.level("home.camera"))
        assertEquals(0, rig.level("home.consumption"))
        assertEquals(3, rig.level("home.lock"))
        assertEquals(3, rig.level("home.garage"))
        assertEquals(3, rig.level("home.alarm"))
        assertEquals(3, rig.level("home.kettle"))
    }

    @Test
    fun sceneWithUnknownCompositionNeedsConfirmation() {
        val rig = Rig()

        assertEquals(3, rig.level("home.scene"))
    }

    @Test
    fun homeWithoutSettingsRefusesHonestly() {
        val rig = Rig()
        var refused = 0

        for (id in homeIds) {
            val result = rig.run(id)
            if (result.message.contains("не настроен")) refused++
        }

        assertTrue("ожидался честный отказ «не настроен»", refused > 0)
    }

    @Test
    fun telegramAutoreplyRefusesHonestly() {
        val rig = Rig()

        val result = rig.run("proactive.telegram_autoreply")

        assertFalse(result.ok)
        assertTrue(result.message.contains("Telegram"))
        assertEquals("not_implemented", result.failure)
        assertTrue(rig.tool("proactive.telegram_autoreply").spec.offline)
        assertEquals(0, rig.level("proactive.telegram_autoreply"))
    }

    @Test
    fun trafficMeetingRefusesHonestly() {
        val rig = Rig()

        val result = rig.run("proactive.traffic_meeting")

        assertFalse(result.ok)
        assertTrue(result.message.contains("перенос"))
        assertEquals("not_implemented", result.failure)
    }

    @Test
    fun trackerWithoutWearableRefusesHonestly() {
        val rig = Rig()

        val result = rig.run("tracker.report")

        assertFalse(result.ok)
        assertEquals("not_connected", result.failure)
        assertTrue(result.message.contains("Носимое устройство"))
        assertFalse(rig.tool("tracker.report").spec.announced)
    }

    @Test
    fun syncNowReportsDisabledSetting() {
        val rig = Rig()

        val result = rig.run("sync.now")

        assertFalse(result.ok)
        assertEquals("disabled", result.failure)
        assertTrue(result.message.contains("выключена"))
    }

    @Test
    fun callReminderReadsJournal() {
        val rig = Rig()

        val result = rig.run(
            "proactive.call_reminder",
            Args.of("name" to ArgValue.Text("маме"), "nameKey" to ArgValue.Text("мама")),
        )

        assertTrue(result.ok)
        assertTrue(result.message.contains("нет исходящих звонков"))
        assertEquals(0, rig.level("proactive.call_reminder"))
    }

    @Test
    fun digestMorningReturnsServerText() {
        val rig = Rig()
        rig.transport.on(
            "/api/v1/digest/morning",
            """{"kind":"morning","date":"2026-01-05","generated_at":"2026-01-05T07:00:00","text":"Утро: задач 2, расходы 500 ₽."}""",
        )

        val result = rig.run("digest.morning", Args.of("date" to ArgValue.Text("2026-01-05")))

        assertTrue(result.ok)
        assertEquals("Утро: задач 2, расходы 500 ₽.", result.message)
        assertEquals("morning", result.data["kind"])
    }

    @Test
    fun emptyDigestSaysSoHonestly() {
        val rig = Rig()
        rig.transport.on(
            "/api/v1/digest/evening",
            """{"kind":"evening","date":"2026-01-05","generated_at":"2026-01-05T21:00:00","text":""}""",
        )

        val result = rig.run("digest.evening")

        assertTrue(result.ok)
        assertEquals("Сводка пока пустая.", result.message)
    }

    @Test
    fun anomaliesWithoutSignals() {
        val rig = Rig()
        rig.transport.on("/api/v1/anomalies", """{"generated_at":"2026-01-05T12:00:00","items":[]}""")

        val result = rig.run("anomalies.list")

        assertTrue(result.ok)
        assertEquals("Новых сигналов нет.", result.message)
        assertEquals("0", result.data["count"])
    }

    @Test
    fun anomaliesWithSignals() {
        val rig = Rig()
        rig.transport.on(
            "/api/v1/anomalies",
            """{"generated_at":"2026-01-05T12:00:00","items":[{"kind":"spending_above_usual","severity":"warn","title":"Расходы","detail":"выше медианы","data":{}},{"kind":"low_activity","severity":"info","title":"Шаги","detail":"мало","data":{}}]}""",
        )

        val result = rig.run("anomalies.list")

        assertTrue(result.ok)
        assertTrue(result.message.contains("расходы выше обычного"))
        assertTrue(result.message.contains("мало двигался"))
        assertEquals("2", result.data["count"])
    }

    @Test
    fun reportTaskCreatesWeeklyTask() {
        val rig = Rig()
        rig.transport.on("/api/v1/tasks", """{"id":7,"kind":"report","schedule":"cron 0 9 * * 1"}""")

        val result = rig.run("proactive.report_task")

        assertTrue(result.ok)
        assertEquals("POST", rig.transport.lastMethod())
        assertTrue(rig.transport.lastBody().orEmpty().contains("report"))
    }
}
