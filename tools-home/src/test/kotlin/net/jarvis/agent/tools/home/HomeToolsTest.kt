package net.jarvis.agent.tools.home

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.Tool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeToolsTest {

    private fun args(vararg pairs: Pair<String, ArgValue>): Args = Args.of(*pairs)

    private fun toolOf(hub: SmartHomeHub, id: String): Tool = homeTools(hub).first { it.spec.id == id }

    private fun lightOn(room: String? = "гостиной", all: Boolean = false) = args(
        "on" to ArgValue.Flag(true),
        "room" to ArgValue.Text(room ?: ""),
        "all" to ArgValue.Flag(all),
    )

    @Test
    fun factoryCreatesElevenToolsWithExpectedIds() {
        val ids = homeTools(StubHomeHub()).map { it.spec.id }
        assertEquals(
            listOf(
                "home.light", "home.climate", "home.cover", "home.lock", "home.garage",
                "home.scene", "home.alarm", "home.camera", "home.media", "home.kettle",
                "home.consumption",
            ),
            ids,
        )
    }

    @Test
    fun allToolsRequireNetworkAndForbidLockedScreen() {
        for (tool in homeTools(StubHomeHub())) {
            assertFalse(tool.spec.id + " должен требовать сеть", tool.spec.offline)
            assertFalse(tool.spec.id + " не должен работать на заблокированном экране", tool.spec.allowedWhenLocked)
        }
    }

    @Test
    fun levelsAreCorrectForAllElevenTools() {
        val hub = StubHomeHub(safety = SceneSafety.SAFE)
        val tools = homeTools(hub).associateBy { it.spec.id }
        val cases: Map<String, Pair<Args, Int>> = mapOf(
            "home.light" to (lightOn() to 1),
            "home.climate" to (args("temperature" to ArgValue.Number(22)) to 1),
            "home.cover" to (args("action" to ArgValue.Text("close")) to 1),
            "home.lock" to (args("action" to ArgValue.Text("lock")) to 3),
            "home.garage" to (args("action" to ArgValue.Text("close")) to 3),
            "home.scene" to (args("name" to ArgValue.Text("Вечер")) to 1),
            "home.alarm" to (args("on" to ArgValue.Flag(true)) to 3),
            "home.camera" to (args("name" to ArgValue.Text("у двери")) to 1),
            "home.media" to (args("on" to ArgValue.Flag(true), "all" to ArgValue.Flag(true)) to 1),
            "home.kettle" to (args("on" to ArgValue.Flag(true)) to 3),
            "home.consumption" to (Args.EMPTY to 0),
        )
        for ((id, pair) in cases) {
            val tool = tools.getValue(id)
            assertEquals(id, pair.second, tool.spec.level(pair.first, DeviceState()))
        }
    }

    @Test
    fun sceneLevelIsOneWhenSafe() {
        val tool = toolOf(StubHomeHub(safety = SceneSafety.SAFE), "home.scene")
        val query = args("name" to ArgValue.Text("Вечер"))
        assertEquals(1, tool.spec.level(query, DeviceState()))
    }

    @Test
    fun sceneLevelIsThreeWhenLocksOrAlarm() {
        val tool = toolOf(StubHomeHub(safety = SceneSafety.HAS_LOCKS_OR_ALARM), "home.scene")
        val query = args("name" to ArgValue.Text("Вечер"))
        assertEquals(3, tool.spec.level(query, DeviceState()))
    }

    @Test
    fun sceneLevelIsThreeWhenUnknown() {
        val tool = toolOf(StubHomeHub(safety = SceneSafety.UNKNOWN), "home.scene")
        val query = args("name" to ArgValue.Text("Вечер"))
        assertEquals(3, tool.spec.level(query, DeviceState()))
    }

    @Test
    fun sceneLevelAsksHubBySceneName() {
        val hub = StubHomeHub(safety = SceneSafety.SAFE)
        val tool = toolOf(hub, "home.scene")
        val query = args("name" to ArgValue.Text("Утро"))
        tool.spec.level(query, DeviceState())
        assertTrue(hub.safetyQueries.contains("Утро"))
    }

    @Test
    fun sceneToolLevelBecomesOneAfterHubLearnsSafeComposition() = runBlocking {
        val transport = FakeHomeTransport().add(
            "scene.evening",
            "scening",
            friendlyName = "Вечер",
            attributes = mapOf("entity_id" to listOf("light.living")),
        )
        val hub = configuredHub(transport)
        val tool = toolOf(hub, "home.scene")
        val query = args("name" to ArgValue.Text("Вечер"))
        assertEquals(3, tool.spec.level(query, DeviceState()))
        hub.perform(HomeAction.Scene("Вечер"))
        assertEquals(1, tool.spec.level(query, DeviceState()))
    }

    @Test
    fun describesAllToolsClearlyInRussian() {
        val hub = StubHomeHub()
        val cases: Map<String, Pair<Args, String>> = mapOf(
            "home.light" to (lightOn() to "включить свет в гостиной"),
            "home.climate" to (
                args("temperature" to ArgValue.Number(22), "room" to ArgValue.Text("гостиной"))
                    to "установить температуру 22 градуса в гостиной"
                ),
            "home.cover" to (
                args("action" to ArgValue.Text("close"), "room" to ArgValue.Text("гостиной"))
                    to "закрыть шторы в гостиной"
                ),
            "home.lock" to (args("action" to ArgValue.Text("lock")) to "запереть входную дверь"),
            "home.garage" to (args("action" to ArgValue.Text("close")) to "закрыть гараж"),
            "home.scene" to (args("name" to ArgValue.Text("Вечер")) to "запустить сценарий «Вечер»"),
            "home.alarm" to (args("on" to ArgValue.Flag(true)) to "поставить сигнализацию на охрану"),
            "home.camera" to (args("name" to ArgValue.Text("у двери")) to "показать камеру у двери"),
            "home.media" to (
                args("on" to ArgValue.Flag(false), "all" to ArgValue.Flag(true))
                    to "выключить музыку во всех комнатах"
                ),
            "home.kettle" to (args("on" to ArgValue.Flag(true)) to "включить чайник"),
            "home.consumption" to (Args.EMPTY to "сколько потребляет дом"),
        )
        for ((id, pair) in cases) {
            assertEquals(id, pair.second, toolOf(hub, id).describe(pair.first))
        }
    }

    @Test
    fun lightAllDescribesEverywhere() {
        val tool = toolOf(StubHomeHub(), "home.light")
        assertEquals(
            "выключить свет везде",
            tool.describe(args("on" to ArgValue.Flag(false), "all" to ArgValue.Flag(true))),
        )
    }

    @Test
    fun executeMapsDoneToOkAndRemembersVerification() = runBlocking {
        val hub = StubHomeHub(HomeOutcome.Done("Свет включён.", "light.one", verified = true))
        val tool = toolOf(hub, "home.light")
        val query = args("on" to ArgValue.Flag(true), "room" to ArgValue.Text("гостиной"))
        val result = tool.execute(query, "u-1")
        assertTrue(result.ok)
        assertEquals("Свет включён.", result.message)
        assertEquals("light.one", result.data["entity_id"])
        assertEquals("true", result.data["verified"])
        assertNull(result.failure)
        assertTrue(tool.verify(query))
    }

    @Test
    fun executeDoneUnverifiedIsNotVerifiedAndHasNoInverse() = runBlocking {
        val hub = StubHomeHub(HomeOutcome.Done("Отправил команду, но состояние не изменилось.", "light.one", verified = false))
        val tool = toolOf(hub, "home.light")
        val query = args("on" to ArgValue.Flag(true), "room" to ArgValue.Text("гостиной"))
        val result = tool.execute(query, "u-2")
        assertTrue(result.ok)
        assertEquals("false", result.data["verified"])
        assertNull(result.inverse)
        assertFalse(tool.verify(query))
    }

    @Test
    fun executeMapsNotConfigured() = runBlocking {
        val hub = StubHomeHub(HomeOutcome.NotConfigured("Умный дом не настроен."))
        val tool = toolOf(hub, "home.light")
        val query = args("on" to ArgValue.Flag(true), "room" to ArgValue.Text("гостиной"))
        val result = tool.execute(query, "u-3")
        assertFalse(result.ok)
        assertEquals("not_configured", result.failure)
        assertEquals("Умный дом не настроен.", result.message)
        assertFalse(tool.verify(query))
    }

    @Test
    fun executeMapsNotFound() = runBlocking {
        val hub = StubHomeHub(HomeOutcome.NotFound("Не нашёл свет в умном доме."))
        val tool = toolOf(hub, "home.light")
        val query = args("on" to ArgValue.Flag(true), "room" to ArgValue.Text("гостиной"))
        val result = tool.execute(query, "u-4")
        assertFalse(result.ok)
        assertEquals("not_found", result.failure)
    }

    @Test
    fun executeMapsFailedWithCode() = runBlocking {
        val hub = StubHomeHub(HomeOutcome.Failed("Home Assistant не принял токен.", "unauthorized"))
        val tool = toolOf(hub, "home.light")
        val query = args("on" to ArgValue.Flag(true), "room" to ArgValue.Text("гостиной"))
        val result = tool.execute(query, "u-5")
        assertFalse(result.ok)
        assertEquals("unauthorized", result.failure)
        assertEquals("Home Assistant не принял токен.", result.message)
    }

    @Test
    fun inverseForLightFlipsOnAndKeepsRoom() = runBlocking {
        val tool = toolOf(StubHomeHub(), "home.light")
        val query = args("on" to ArgValue.Flag(true), "room" to ArgValue.Text("гостиной"))
        val inverse = tool.execute(query, "u-6").inverse
        assertNotNull(inverse)
        assertEquals("home.light", inverse?.toolId)
        assertEquals(ArgValue.Flag(false), inverse?.args?.values?.get("on"))
        assertEquals(ArgValue.Text("гостиной"), inverse?.args?.values?.get("room"))
    }

    @Test
    fun inverseForCoverFlipsAction() = runBlocking {
        val tool = toolOf(StubHomeHub(), "home.cover")
        val query = args("action" to ArgValue.Text("close"), "room" to ArgValue.Text("гостиной"))
        val inverse = tool.execute(query, "u-7").inverse
        assertEquals("home.cover", inverse?.toolId)
        assertEquals(ArgValue.Text("open"), inverse?.args?.values?.get("action"))
        assertEquals(ArgValue.Text("гостиной"), inverse?.args?.values?.get("room"))
    }

    @Test
    fun inverseForLockFlipsAction() = runBlocking {
        val tool = toolOf(StubHomeHub(), "home.lock")
        val query = args("action" to ArgValue.Text("lock"))
        val inverse = tool.execute(query, "u-8").inverse
        assertEquals("home.lock", inverse?.toolId)
        assertEquals(ArgValue.Text("unlock"), inverse?.args?.values?.get("action"))
    }

    @Test
    fun inverseForGarageFlipsAction() = runBlocking {
        val tool = toolOf(StubHomeHub(), "home.garage")
        val query = args("action" to ArgValue.Text("open"))
        val inverse = tool.execute(query, "u-9").inverse
        assertEquals("home.garage", inverse?.toolId)
        assertEquals(ArgValue.Text("close"), inverse?.args?.values?.get("action"))
    }

    @Test
    fun inverseForAlarmFlipsOn() = runBlocking {
        val tool = toolOf(StubHomeHub(), "home.alarm")
        val query = args("on" to ArgValue.Flag(true))
        val inverse = tool.execute(query, "u-10").inverse
        assertEquals("home.alarm", inverse?.toolId)
        assertEquals(ArgValue.Flag(false), inverse?.args?.values?.get("on"))
    }

    @Test
    fun inverseForMediaFlipsOnAndKeepsAll() = runBlocking {
        val tool = toolOf(StubHomeHub(), "home.media")
        val query = args("on" to ArgValue.Flag(false), "all" to ArgValue.Flag(true))
        val inverse = tool.execute(query, "u-11").inverse
        assertEquals("home.media", inverse?.toolId)
        assertEquals(ArgValue.Flag(true), inverse?.args?.values?.get("on"))
        assertEquals(ArgValue.Flag(true), inverse?.args?.values?.get("all"))
    }

    @Test
    fun inverseForKettleFlipsOn() = runBlocking {
        val tool = toolOf(StubHomeHub(), "home.kettle")
        val query = args("on" to ArgValue.Flag(true))
        val inverse = tool.execute(query, "u-12").inverse
        assertEquals("home.kettle", inverse?.toolId)
        assertEquals(ArgValue.Flag(false), inverse?.args?.values?.get("on"))
    }

    @Test
    fun nonReversibleToolsHaveNoInverse() = runBlocking {
        val hub = StubHomeHub()
        val cases: Map<String, Args> = mapOf(
            "home.climate" to args("temperature" to ArgValue.Number(22)),
            "home.scene" to args("name" to ArgValue.Text("Вечер")),
            "home.camera" to args("name" to ArgValue.Text("у двери")),
            "home.consumption" to Args.EMPTY,
        )
        for ((id, query) in cases) {
            val tool = toolOf(hub, id)
            val result = tool.execute(query, "u-" + id)
            assertTrue(id, result.ok)
            assertNull(id, result.inverse)
            assertNull(id, tool.spec.inverse)
        }
    }

    @Test
    fun invalidCoverActionIsRejectedBeforeHub() = runBlocking {
        val hub = StubHomeHub()
        val tool = toolOf(hub, "home.cover")
        val result = tool.execute(args("action" to ArgValue.Text("fly")), "u-13")
        assertFalse(result.ok)
        assertEquals("bad_action", result.failure)
        assertTrue(hub.actions.isEmpty())
    }

    @Test
    fun invalidLockActionIsRejectedBeforeHub() = runBlocking {
        val hub = StubHomeHub()
        val tool = toolOf(hub, "home.lock")
        val result = tool.execute(args("action" to ArgValue.Text("open")), "u-14")
        assertFalse(result.ok)
        assertEquals("bad_action", result.failure)
        assertTrue(hub.actions.isEmpty())
    }

    @Test
    fun invalidGarageActionIsRejectedBeforeHub() = runBlocking {
        val hub = StubHomeHub()
        val tool = toolOf(hub, "home.garage")
        val result = tool.execute(args("action" to ArgValue.Text("toggle")), "u-15")
        assertFalse(result.ok)
        assertEquals("bad_action", result.failure)
        assertTrue(hub.actions.isEmpty())
    }

    @Test
    fun missingArgumentsAreRejectedBeforeHub() = runBlocking {
        val hub = StubHomeHub()
        val cases: List<Pair<String, Args>> = listOf(
            "home.climate" to Args.EMPTY,
            "home.scene" to args("name" to ArgValue.Text("  ")),
            "home.camera" to args("name" to ArgValue.Text("")),
        )
        for ((id, query) in cases) {
            val result = toolOf(hub, id).execute(query, "u-" + id)
            assertFalse(id, result.ok)
            assertEquals(id, "missing_argument", result.failure)
        }
        assertTrue(hub.actions.isEmpty())
    }

    @Test
    fun lightToolWorksThroughRealHubAndVerifies() = runBlocking {
        val transport = FakeHomeTransport().add("light.living", "off", friendlyName = "Свет в гостиной")
        val tool = toolOf(configuredHub(transport), "home.light")
        val query = args("on" to ArgValue.Flag(true), "room" to ArgValue.Text("гостиной"))
        val result = tool.execute(query, "u-16")
        assertTrue(result.ok)
        assertEquals("Свет в гостиной включён.", result.message)
        assertEquals("on", transport.stateOf("light.living"))
        assertTrue(tool.verify(query))
        assertEquals("home.light", result.inverse?.toolId)
    }

    @Test
    fun lightToolUnchangedResultFailsVerify() = runBlocking {
        val transport = FakeHomeTransport().add("light.living", "off", friendlyName = "Свет в гостиной")
        transport.applyServices = false
        val tool = toolOf(configuredHub(transport), "home.light")
        val query = args("on" to ArgValue.Flag(true), "room" to ArgValue.Text("гостиной"))
        val result = tool.execute(query, "u-17")
        assertTrue(result.ok)
        assertEquals("Отправил команду, но состояние не изменилось.", result.message)
        assertFalse(tool.verify(query))
    }

    @Test
    fun lightToolNotFoundReturnsNotOk() = runBlocking {
        val tool = toolOf(configuredHub(FakeHomeTransport()), "home.light")
        val query = args("on" to ArgValue.Flag(true), "room" to ArgValue.Text("гостиной"))
        val result = tool.execute(query, "u-18")
        assertFalse(result.ok)
        assertEquals("not_found", result.failure)
        assertEquals("Не нашёл свет в умном доме.", result.message)
    }

    @Test
    fun lightToolWithoutSettingsReturnsNotConfigured() = runBlocking {
        val hub = HomeAssistantHub(FakeHomeTransport(), InMemoryHomeSettings(null, null))
        val tool = toolOf(hub, "home.light")
        val query = args("on" to ArgValue.Flag(true), "room" to ArgValue.Text("гостиной"))
        val result = tool.execute(query, "u-19")
        assertFalse(result.ok)
        assertEquals("not_configured", result.failure)
        assertTrue(result.message.contains("Умный дом не настроен"))
    }

    @Test
    fun cameraToolExecutesReadOnlyThroughRealHub() = runBlocking {
        val transport = FakeHomeTransport().add("camera.front", "idle", friendlyName = "Камера у двери")
        val tool = toolOf(configuredHub(transport), "home.camera")
        val query = args("name" to ArgValue.Text("у двери"))
        val result = tool.execute(query, "u-20")
        assertTrue(result.ok)
        assertTrue(result.message.contains("idle"))
        assertTrue(transport.posted.isEmpty())
        assertTrue(tool.verify(query))
    }

    @Test
    fun consumptionToolReturnsSensorData() = runBlocking {
        val transport = FakeHomeTransport().add(
            "sensor.power",
            "120",
            attributes = mapOf("device_class" to "power", "unit_of_measurement" to "W"),
        )
        val tool = toolOf(configuredHub(transport), "home.consumption")
        val result = tool.execute(Args.EMPTY, "u-21")
        assertTrue(result.ok)
        assertEquals("sensor.power", result.data["entity_id"])
        assertEquals("Потребление: 120 W.", result.message)
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun inverseActionCanBeExecutedToRestoreLight() = runBlocking {
        val transport = FakeHomeTransport().add("light.living", "off", friendlyName = "Свет в гостиной")
        val tool = toolOf(configuredHub(transport), "home.light")
        val query = args("on" to ArgValue.Flag(true), "room" to ArgValue.Text("гостиной"))
        val first = tool.execute(query, "u-22")
        assertTrue(first.ok)
        assertEquals("on", transport.stateOf("light.living"))
        val inverse = first.inverse
        assertNotNull(inverse)
        val second = tool.execute(inverse!!.args, "u-22")
        assertTrue(second.ok)
        assertEquals("off", transport.stateOf("light.living"))
    }

    @Test
    fun sceneToolPassesNameToHub() = runBlocking {
        val transport = FakeHomeTransport().add(
            "scene.evening",
            "scening",
            friendlyName = "Вечер",
            attributes = mapOf("entity_id" to listOf("light.living")),
        )
        val hub = configuredHub(transport)
        val tool = toolOf(hub, "home.scene")
        val query = args("name" to ArgValue.Text("Вечер"))
        val result = tool.execute(query, "u-23")
        assertTrue(result.ok)
        assertEquals("Сценарий «Вечер» запущен.", result.message)
        assertEquals("/api/services/scene/turn_on", transport.lastPostPath())
        assertTrue(tool.verify(query))
        assertEquals(SceneSafety.SAFE, hub.sceneSafety("Вечер"))
    }
}
