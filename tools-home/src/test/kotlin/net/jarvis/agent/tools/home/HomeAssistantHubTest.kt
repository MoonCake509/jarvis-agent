package net.jarvis.agent.tools.home

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAssistantHubTest {

    // --- свет ---

    @Test
    fun lightOnInRoomSucceedsAndVerifies() = runBlocking {
        val transport = FakeHomeTransport().add("light.living", "off", friendlyName = "Свет в гостиной")
        val outcome = configuredHub(transport).perform(HomeAction.Light("гостиной", all = false, on = true))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Свет в гостиной включён.", done.message)
        assertEquals("light.living", done.entityId)
        assertEquals("on", transport.stateOf("light.living"))
        assertEquals("/api/services/light/turn_on", transport.lastPostPath())
        assertEquals("{\"entity_id\":\"light.living\"}", transport.lastPostBody())
    }

    @Test
    fun lightOffInRoomSucceeds() = runBlocking {
        val transport = FakeHomeTransport().add("light.living", "on", friendlyName = "Свет в гостиной")
        val outcome = configuredHub(transport).perform(HomeAction.Light("гостиной", all = false, on = false))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Свет в гостиной выключен.", done.message)
        assertEquals("off", transport.stateOf("light.living"))
        assertEquals("/api/services/light/turn_off", transport.lastPostPath())
    }

    @Test
    fun lightAllTurnsOnEveryLight() = runBlocking {
        val transport = FakeHomeTransport()
            .add("light.kitchen", "off", friendlyName = "Свет на кухне")
            .add("light.hall", "off", friendlyName = "Свет в прихожей")
        val outcome = configuredHub(transport).perform(HomeAction.Light(null, all = true, on = true))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Свет везде включён.", done.message)
        assertEquals(2, transport.posted.size)
        assertEquals("on", transport.stateOf("light.kitchen"))
        assertEquals("on", transport.stateOf("light.hall"))
    }

    @Test
    fun lightWithoutRoomPicksSingleLight() = runBlocking {
        val transport = FakeHomeTransport().add("light.living", "off", friendlyName = "Свет в гостиной")
        val outcome = configuredHub(transport).perform(HomeAction.Light(null, all = false, on = true))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Свет включён.", done.message)
    }

    @Test
    fun lightWithoutRoomWithSeveralLightsIsAmbiguous() = runBlocking {
        val transport = FakeHomeTransport()
            .add("light.kitchen", "off", friendlyName = "Свет на кухне")
            .add("light.living", "off", friendlyName = "Свет в гостиной")
        val outcome = configuredHub(transport).perform(HomeAction.Light(null, all = false, on = true))
        val notFound = outcome as HomeOutcome.NotFound
        assertEquals("Не понял, где именно: укажи комнату.", notFound.message)
        assertTrue(transport.posted.isEmpty())
    }

    @Test
    fun lightNotFoundIsHonest() = runBlocking {
        val transport = FakeHomeTransport().add("switch.kettle", "off", friendlyName = "Чайник")
        val outcome = configuredHub(transport).perform(HomeAction.Light("гостиной", all = false, on = true))
        val notFound = outcome as HomeOutcome.NotFound
        assertEquals("Не нашёл свет в умном доме.", notFound.message)
        assertTrue(transport.posted.isEmpty())
    }

    @Test
    fun lightMatchesEnglishEntityId() = runBlocking {
        val transport = FakeHomeTransport().add("light.kitchen_ceiling", "off")
        val outcome = configuredHub(transport).perform(HomeAction.Light("кухне", all = false, on = true))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("light.kitchen_ceiling", done.entityId)
    }

    @Test
    fun lightUnchangedStateIsNotVerified() = runBlocking {
        val transport = FakeHomeTransport().add("light.living", "off", friendlyName = "Свет в гостиной")
        transport.applyServices = false
        val outcome = configuredHub(transport).perform(HomeAction.Light("гостиной", all = false, on = true))
        val done = outcome as HomeOutcome.Done
        assertFalse(done.verified)
        assertEquals("Отправил команду, но состояние не изменилось.", done.message)
        assertEquals("off", transport.stateOf("light.living"))
    }

    // --- климат ---

    @Test
    fun climateSetsTemperatureAndVerifies() = runBlocking {
        val transport = FakeHomeTransport().add(
            "climate.living",
            "heat",
            friendlyName = "Термостат в гостиной",
            attributes = mapOf("temperature" to 20),
        )
        val outcome = configuredHub(transport).perform(HomeAction.Climate("гостиной", 22))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Температура в гостиной установлена на 22°.", done.message)
        assertEquals("/api/services/climate/set_temperature", transport.lastPostPath())
        assertTrue(transport.lastPostBody().contains("\"temperature\":22"))
        assertEquals(22.0, transport.entities["climate.living"]?.attributes?.get("temperature")?.asNum() ?: 0.0, 0.001)
    }

    @Test
    fun climateUnchangedIsNotVerified() = runBlocking {
        val transport = FakeHomeTransport().add(
            "climate.living",
            "heat",
            friendlyName = "Термостат в гостиной",
            attributes = mapOf("temperature" to 20),
        )
        transport.applyServices = false
        val outcome = configuredHub(transport).perform(HomeAction.Climate("гостиной", 22))
        val done = outcome as HomeOutcome.Done
        assertFalse(done.verified)
        assertEquals("Отправил команду, но состояние не изменилось.", done.message)
    }

    @Test
    fun climateNotFound() = runBlocking {
        val outcome = configuredHub(FakeHomeTransport()).perform(HomeAction.Climate(null, 22))
        assertEquals("Не нашёл термостат в умном доме.", (outcome as HomeOutcome.NotFound).message)
    }

    // --- шторы и гараж ---

    @Test
    fun coverCloseSucceeds() = runBlocking {
        val transport = FakeHomeTransport().add("cover.living", "open", friendlyName = "Шторы в гостиной")
        val outcome = configuredHub(transport).perform(HomeAction.Cover("гостиной", open = false))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Шторы в гостиной закрыты.", done.message)
        assertEquals("closed", transport.stateOf("cover.living"))
        assertEquals("/api/services/cover/close_cover", transport.lastPostPath())
    }

    @Test
    fun coverOpenSucceeds() = runBlocking {
        val transport = FakeHomeTransport().add("cover.living", "closed", friendlyName = "Шторы в гостиной")
        val outcome = configuredHub(transport).perform(HomeAction.Cover("гостиной", open = true))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Шторы в гостиной открыты.", done.message)
        assertEquals("open", transport.stateOf("cover.living"))
        assertEquals("/api/services/cover/open_cover", transport.lastPostPath())
    }

    @Test
    fun coverIgnoresGarageWhenRoomNotGiven() = runBlocking {
        val transport = FakeHomeTransport().add("cover.garage", "open", friendlyName = "Гараж")
        val outcome = configuredHub(transport).perform(HomeAction.Cover(null, open = true))
        assertEquals("Не нашёл шторы в умном доме.", (outcome as HomeOutcome.NotFound).message)
        assertTrue(transport.posted.isEmpty())
    }

    @Test
    fun garageCloseSucceeds() = runBlocking {
        val transport = FakeHomeTransport()
            .add("cover.living", "open", friendlyName = "Шторы в гостиной")
            .add("cover.garage", "open", friendlyName = "Гараж")
        val outcome = configuredHub(transport).perform(HomeAction.Garage(open = false))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Гараж закрыт.", done.message)
        assertEquals("cover.garage", done.entityId)
        assertEquals("closed", transport.stateOf("cover.garage"))
        assertEquals("open", transport.stateOf("cover.living"))
        assertEquals(1, transport.posted.size)
    }

    @Test
    fun garageOpenByEnglishNameSucceeds() = runBlocking {
        val transport = FakeHomeTransport().add("cover.garage_door", "closed")
        val outcome = configuredHub(transport).perform(HomeAction.Garage(open = true))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Гараж открыт.", done.message)
        assertEquals("open", transport.stateOf("cover.garage_door"))
    }

    @Test
    fun garageNotFound() = runBlocking {
        val transport = FakeHomeTransport().add("cover.living", "open", friendlyName = "Шторы в гостиной")
        val outcome = configuredHub(transport).perform(HomeAction.Garage(open = false))
        assertEquals("Не нашёл гараж в умном доме.", (outcome as HomeOutcome.NotFound).message)
    }

    // --- замок ---

    @Test
    fun lockLockSucceeds() = runBlocking {
        val transport = FakeHomeTransport().add("lock.front", "unlocked", friendlyName = "Входная дверь")
        val outcome = configuredHub(transport).perform(HomeAction.Lock(null, lock = true))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Дверь заперта.", done.message)
        assertEquals("locked", transport.stateOf("lock.front"))
        assertEquals("/api/services/lock/lock", transport.lastPostPath())
    }

    @Test
    fun lockUnlockSucceeds() = runBlocking {
        val transport = FakeHomeTransport().add("lock.front", "locked", friendlyName = "Входная дверь")
        val outcome = configuredHub(transport).perform(HomeAction.Lock(null, lock = false))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Дверь открыта.", done.message)
        assertEquals("unlocked", transport.stateOf("lock.front"))
        assertEquals("/api/services/lock/unlock", transport.lastPostPath())
    }

    @Test
    fun lockNotFound() = runBlocking {
        val outcome = configuredHub(FakeHomeTransport()).perform(HomeAction.Lock(null, lock = true))
        assertEquals("Не нашёл замок в умном доме.", (outcome as HomeOutcome.NotFound).message)
    }

    // --- сценарии ---

    @Test
    fun sceneRunsAndVerifiesExistence() = runBlocking {
        val transport = FakeHomeTransport().add(
            "scene.evening",
            "scening",
            friendlyName = "Вечер",
            attributes = mapOf("entity_id" to listOf("light.living")),
        )
        val hub = configuredHub(transport)
        val outcome = hub.perform(HomeAction.Scene("Вечер"))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Сценарий «Вечер» запущен.", done.message)
        assertEquals("scene.evening", done.entityId)
        assertEquals("/api/services/scene/turn_on", transport.lastPostPath())
        assertEquals(SceneSafety.SAFE, hub.sceneSafety("Вечер"))
    }

    @Test
    fun sceneSafetyReportsLocksOrAlarm() = runBlocking {
        val transport = FakeHomeTransport().add(
            "scene.night",
            "scening",
            friendlyName = "Ночь",
            attributes = mapOf("entity_id" to listOf("light.living", "lock.front")),
        )
        val hub = configuredHub(transport)
        hub.perform(HomeAction.Scene("Ночь"))
        assertEquals(SceneSafety.HAS_LOCKS_OR_ALARM, hub.sceneSafety("Ночь"))
    }

    @Test
    fun sceneSafetyReadsEntitiesAsObjects() = runBlocking {
        val transport = FakeHomeTransport().add(
            "scene.guard",
            "scening",
            friendlyName = "Охрана",
            attributes = mapOf("entities" to listOf(mapOf("entity_id" to "alarm_control_panel.home"))),
        )
        val hub = configuredHub(transport)
        hub.perform(HomeAction.Scene("Охрана"))
        assertEquals(SceneSafety.HAS_LOCKS_OR_ALARM, hub.sceneSafety("Охрана"))
    }

    @Test
    fun sceneSafetyUnknownWithoutComposition() = runBlocking {
        val transport = FakeHomeTransport().add("scene.evening", "scening", friendlyName = "Вечер")
        val hub = configuredHub(transport)
        hub.perform(HomeAction.Scene("Вечер"))
        assertEquals(SceneSafety.UNKNOWN, hub.sceneSafety("Вечер"))
    }

    @Test
    fun sceneSafetyUnknownBeforeAnyFetch() {
        val hub = configuredHub(FakeHomeTransport())
        assertEquals(SceneSafety.UNKNOWN, hub.sceneSafety("Вечер"))
    }

    @Test
    fun sceneNotFound() = runBlocking {
        val outcome = configuredHub(FakeHomeTransport()).perform(HomeAction.Scene("Вечер"))
        assertEquals("Не нашёл сценарий в умном доме.", (outcome as HomeOutcome.NotFound).message)
    }

    // --- сигнализация ---

    @Test
    fun alarmOnArmsAway() = runBlocking {
        val transport = FakeHomeTransport().add("alarm_control_panel.home", "disarmed", friendlyName = "Сигнализация")
        val outcome = configuredHub(transport).perform(HomeAction.Alarm(on = true))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Сигнализация поставлена на охрану.", done.message)
        assertEquals("armed_away", transport.stateOf("alarm_control_panel.home"))
        assertEquals("/api/services/alarm_control_panel/alarm_arm_away", transport.lastPostPath())
    }

    @Test
    fun alarmOffDisarms() = runBlocking {
        val transport = FakeHomeTransport().add("alarm_control_panel.home", "armed_away", friendlyName = "Сигнализация")
        val outcome = configuredHub(transport).perform(HomeAction.Alarm(on = false))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Сигнализация снята с охраны.", done.message)
        assertEquals("disarmed", transport.stateOf("alarm_control_panel.home"))
        assertEquals("/api/services/alarm_control_panel/alarm_disarm", transport.lastPostPath())
    }

    @Test
    fun alarmNotFound() = runBlocking {
        val outcome = configuredHub(FakeHomeTransport()).perform(HomeAction.Alarm(on = true))
        assertEquals("Не нашёл сигнализацию в умном доме.", (outcome as HomeOutcome.NotFound).message)
    }

    // --- камера ---

    @Test
    fun cameraReadsStateWithoutCommands() = runBlocking {
        val transport = FakeHomeTransport().add("camera.front_door", "idle", friendlyName = "Камера у двери")
        val outcome = configuredHub(transport).perform(HomeAction.Camera("у двери"))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Камера у двери: состояние idle.", done.message)
        assertTrue(transport.posted.isEmpty())
    }

    @Test
    fun cameraUnavailableIsNotVerified() = runBlocking {
        val transport = FakeHomeTransport().add("camera.front_door", "unavailable", friendlyName = "Камера у двери")
        val outcome = configuredHub(transport).perform(HomeAction.Camera("у двери"))
        val done = outcome as HomeOutcome.Done
        assertFalse(done.verified)
        assertTrue(done.message.contains("недоступна"))
        assertTrue(transport.posted.isEmpty())
    }

    @Test
    fun cameraNotFound() = runBlocking {
        val outcome = configuredHub(FakeHomeTransport()).perform(HomeAction.Camera("у двери"))
        assertEquals("Не нашёл камеру в умном доме.", (outcome as HomeOutcome.NotFound).message)
    }

    // --- музыка ---

    @Test
    fun mediaOnTurnsOnPlayer() = runBlocking {
        val transport = FakeHomeTransport().add("media_player.speaker", "off", friendlyName = "Колонка")
        val outcome = configuredHub(transport).perform(HomeAction.Media(all = false, on = true))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Музыка включена.", done.message)
        assertEquals("playing", transport.stateOf("media_player.speaker"))
        assertEquals("/api/services/media_player/turn_on", transport.lastPostPath())
    }

    @Test
    fun mediaOffTurnsOffPlayer() = runBlocking {
        val transport = FakeHomeTransport().add("media_player.speaker", "playing", friendlyName = "Колонка")
        val outcome = configuredHub(transport).perform(HomeAction.Media(all = false, on = false))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Музыка выключена.", done.message)
        assertEquals("off", transport.stateOf("media_player.speaker"))
        assertEquals("/api/services/media_player/turn_off", transport.lastPostPath())
    }

    @Test
    fun mediaAllTurnsOffEveryRoom() = runBlocking {
        val transport = FakeHomeTransport()
            .add("media_player.living", "playing", friendlyName = "Колонка в гостиной")
            .add("media_player.kitchen", "playing", friendlyName = "Колонка на кухне")
        val outcome = configuredHub(transport).perform(HomeAction.Media(all = true, on = false))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Музыка выключена во всех комнатах.", done.message)
        assertEquals("off", transport.stateOf("media_player.living"))
        assertEquals("off", transport.stateOf("media_player.kitchen"))
        assertEquals(2, transport.posted.size)
    }

    @Test
    fun mediaWithoutTurnOnFallsBackToPlay() = runBlocking {
        val transport = FakeHomeTransport().add(
            "media_player.speaker",
            "off",
            friendlyName = "Колонка",
            attributes = mapOf("supported_features" to 0),
        )
        val outcome = configuredHub(transport).perform(HomeAction.Media(all = false, on = true))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("/api/services/media_player/media_play", transport.lastPostPath())
    }

    @Test
    fun mediaWithoutTurnOffFallsBackToPause() = runBlocking {
        val transport = FakeHomeTransport().add(
            "media_player.speaker",
            "playing",
            friendlyName = "Колонка",
            attributes = mapOf("supported_features" to 0),
        )
        val outcome = configuredHub(transport).perform(HomeAction.Media(all = false, on = false))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("/api/services/media_player/media_pause", transport.lastPostPath())
    }

    @Test
    fun mediaNotFound() = runBlocking {
        val outcome = configuredHub(FakeHomeTransport()).perform(HomeAction.Media(all = false, on = true))
        assertEquals("Не нашёл колонку в умном доме.", (outcome as HomeOutcome.NotFound).message)
    }

    // --- чайник ---

    @Test
    fun kettleOnSucceeds() = runBlocking {
        val transport = FakeHomeTransport().add("switch.kettle", "off", friendlyName = "Чайник на кухне")
        val outcome = configuredHub(transport).perform(HomeAction.Kettle(on = true))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Чайник включён.", done.message)
        assertEquals("on", transport.stateOf("switch.kettle"))
        assertEquals("/api/services/switch/turn_on", transport.lastPostPath())
    }

    @Test
    fun kettleOffSucceeds() = runBlocking {
        val transport = FakeHomeTransport().add("switch.kettle", "on", friendlyName = "Чайник на кухне")
        val outcome = configuredHub(transport).perform(HomeAction.Kettle(on = false))
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Чайник выключен.", done.message)
        assertEquals("off", transport.stateOf("switch.kettle"))
        assertEquals("/api/services/switch/turn_off", transport.lastPostPath())
    }

    @Test
    fun kettleNotFound() = runBlocking {
        val outcome = configuredHub(FakeHomeTransport()).perform(HomeAction.Kettle(on = true))
        assertEquals("Не нашёл чайник в умном доме.", (outcome as HomeOutcome.NotFound).message)
    }

    // --- потребление ---

    @Test
    fun consumptionShowsPowerSensorWithUnit() = runBlocking {
        val transport = FakeHomeTransport().add(
            "sensor.home_power",
            "120",
            friendlyName = "Мощность дома",
            attributes = mapOf("device_class" to "power", "unit_of_measurement" to "W"),
        )
        val outcome = configuredHub(transport).perform(HomeAction.Consumption)
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Потребление: 120 W.", done.message)
        assertEquals("sensor.home_power", done.entityId)
        assertTrue(transport.posted.isEmpty())
    }

    @Test
    fun consumptionShowsEnergySensorWithUnit() = runBlocking {
        val transport = FakeHomeTransport().add(
            "sensor.energy",
            "5.5",
            attributes = mapOf("device_class" to "energy", "unit_of_measurement" to "kWh"),
        )
        val outcome = configuredHub(transport).perform(HomeAction.Consumption)
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertEquals("Потребление: 5.5 kWh.", done.message)
    }

    @Test
    fun consumptionListsMultipleSensors() = runBlocking {
        val transport = FakeHomeTransport()
            .add("sensor.power", "120", friendlyName = "Мощность", attributes = mapOf("device_class" to "power", "unit_of_measurement" to "W"))
            .add("sensor.energy", "5", friendlyName = "Счётчик", attributes = mapOf("device_class" to "energy", "unit_of_measurement" to "kWh"))
        val outcome = configuredHub(transport).perform(HomeAction.Consumption)
        val done = outcome as HomeOutcome.Done
        assertTrue(done.verified)
        assertTrue(done.message.contains("Мощность: 120 W"))
        assertTrue(done.message.contains("Счётчик: 5 kWh"))
    }

    @Test
    fun consumptionNotFound() = runBlocking {
        val transport = FakeHomeTransport().add(
            "sensor.temperature",
            "22",
            attributes = mapOf("device_class" to "temperature", "unit_of_measurement" to "°C"),
        )
        val outcome = configuredHub(transport).perform(HomeAction.Consumption)
        assertEquals("Не нашёл датчик потребления в умном доме.", (outcome as HomeOutcome.NotFound).message)
    }

    // --- отказы ---

    @Test
    fun unauthorizedOnGetIsHonestFailure() = runBlocking {
        val transport = FakeHomeTransport().add("light.living", "off", friendlyName = "Свет в гостиной")
        transport.getOverride = HomeTransportResult.Reply(401, "{\"message\":\"unauthorized\"}")
        val outcome = configuredHub(transport).perform(HomeAction.Light("гостиной", false, true))
        val failed = outcome as HomeOutcome.Failed
        assertEquals("Home Assistant не принял токен. Проверь токен в настройках.", failed.message)
        assertEquals("unauthorized", failed.code)
    }

    @Test
    fun forbiddenOnGetIsUnauthorized() = runBlocking {
        val transport = FakeHomeTransport()
        transport.getOverride = HomeTransportResult.Reply(403, "")
        val outcome = configuredHub(transport).perform(HomeAction.Consumption)
        assertEquals("unauthorized", (outcome as HomeOutcome.Failed).code)
    }

    @Test
    fun unauthorizedOnPostIsHonestFailure() = runBlocking {
        val transport = FakeHomeTransport().add("light.living", "off", friendlyName = "Свет в гостиной")
        transport.postOverride = HomeTransportResult.Reply(401, "")
        val outcome = configuredHub(transport).perform(HomeAction.Light("гостиной", false, true))
        val failed = outcome as HomeOutcome.Failed
        assertEquals("Home Assistant не принял токен. Проверь токен в настройках.", failed.message)
        assertEquals("unauthorized", failed.code)
    }

    @Test
    fun timeoutOnGetIsHonestFailure() = runBlocking {
        val transport = FakeHomeTransport()
        transport.getOverride = HomeTransportResult.Timeout
        val outcome = configuredHub(transport).perform(HomeAction.Light("гостиной", false, true))
        val failed = outcome as HomeOutcome.Failed
        assertEquals("Home Assistant не ответил вовремя.", failed.message)
        assertEquals("timeout", failed.code)
    }

    @Test
    fun timeoutOnPostIsHonestFailure() = runBlocking {
        val transport = FakeHomeTransport().add("light.living", "off", friendlyName = "Свет в гостиной")
        transport.postOverride = HomeTransportResult.Timeout
        val outcome = configuredHub(transport).perform(HomeAction.Light("гостиной", false, true))
        assertEquals("timeout", (outcome as HomeOutcome.Failed).code)
    }

    @Test
    fun networkFailureIsHonest() = runBlocking {
        val transport = FakeHomeTransport()
        transport.getOverride = HomeTransportResult.Network("ConnectException")
        val outcome = configuredHub(transport).perform(HomeAction.Light("гостиной", false, true))
        val failed = outcome as HomeOutcome.Failed
        assertEquals("Home Assistant недоступен: нет связи.", failed.message)
        assertEquals("network", failed.code)
    }

    @Test
    fun otherHttpCodeIsReportedWithCode() = runBlocking {
        val transport = FakeHomeTransport()
        transport.getOverride = HomeTransportResult.Reply(500, "boom")
        val outcome = configuredHub(transport).perform(HomeAction.Consumption)
        val failed = outcome as HomeOutcome.Failed
        assertEquals("http_500", failed.code)
        assertTrue(failed.message.contains("500"))
    }

    @Test
    fun badResponseIsHonestFailure() = runBlocking {
        val transport = FakeHomeTransport()
        transport.getOverride = HomeTransportResult.Reply(200, "не json")
        val outcome = configuredHub(transport).perform(HomeAction.Consumption)
        val failed = outcome as HomeOutcome.Failed
        assertEquals("bad_response", failed.code)
    }

    @Test
    fun notConfiguredWithoutBaseUrl() = runBlocking {
        val transport = FakeHomeTransport().add("light.living", "off", friendlyName = "Свет в гостиной")
        val hub = HomeAssistantHub(transport, InMemoryHomeSettings(null, "token"))
        val outcome = hub.perform(HomeAction.Light("гостиной", false, true))
        val notConfigured = outcome as HomeOutcome.NotConfigured
        assertTrue(notConfigured.message.contains("Умный дом не настроен"))
        assertEquals(0, transport.getCalls)
        assertTrue(transport.posted.isEmpty())
    }

    @Test
    fun notConfiguredWithoutToken() = runBlocking {
        val transport = FakeHomeTransport()
        val hub = HomeAssistantHub(transport, InMemoryHomeSettings("http://home.local:8123", "   "))
        val outcome = hub.perform(HomeAction.Consumption)
        assertTrue((outcome as HomeOutcome.NotConfigured).message.contains("Умный дом не настроен"))
        assertEquals(0, transport.getCalls)
    }
}
