package net.jarvis.agent.tools.system

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.AskReason
import net.jarvis.agent.core.ConfirmMode
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.Gate
import net.jarvis.agent.core.GateDecision
import net.jarvis.agent.core.Intent
import net.jarvis.agent.core.RefuseReason
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Геозоны этапа 3: запоминание места, создание, список и удаление напоминаний. */
class Stage3GeofenceToolsTest {

    private class FakeLocationProvider(var result: LocationResult) : LocationProvider {
        var asked = 0

        override suspend fun current(): LocationResult {
            asked++
            return result
        }
    }

    private class FakeGeofenceStore : GeofenceStore {
        val storedZones = mutableListOf<GeofenceZone>()
        val storedPlaces = mutableMapOf<String, SavedPlace>()
        var keepZones = true
        var keepPlaces = true
        var failZones = false
        var failRemove = false
        private var nextId = 1L

        override suspend fun zones(): List<GeofenceZone> {
            if (failZones) throw IllegalStateException("хранилище недоступно")
            return storedZones.toList()
        }

        override suspend fun add(zone: GeofenceZone): GeofenceZone {
            val saved = zone.copy(id = nextId++)
            if (keepZones) storedZones += saved
            return saved
        }

        override suspend fun remove(id: Long): Boolean {
            if (failRemove) return false
            return storedZones.removeAll { it.id == id }
        }

        override suspend fun place(key: String): SavedPlace? = storedPlaces[key]

        override suspend fun savePlace(place: SavedPlace): SavedPlace {
            if (keepPlaces) storedPlaces[place.key] = place
            return place
        }
    }

    private class FakeGeofenceRegistrar(
        var registration: GeofenceRegistration = GeofenceRegistration.Registered,
    ) : GeofenceRegistrar {
        val registered = mutableListOf<GeofenceZone>()
        val unregistered = mutableListOf<Long>()

        override fun register(zone: GeofenceZone): GeofenceRegistration {
            if (registration is GeofenceRegistration.Registered) registered += zone
            return registration
        }

        override fun unregister(zoneId: Long): GeofenceRegistration {
            if (registration is GeofenceRegistration.Registered) unregistered += zoneId
            return registration
        }
    }

    private fun fix(lat: Double = 55.7558, lng: Double = 37.6173): LocationResult =
        LocationResult.Fix(LocationFix(lat, lng, 12f))

    private fun homePlace(): SavedPlace = SavedPlace("home", 55.7558, 37.6173, 1_700_000_000_000L)

    private fun workPlace(): SavedPlace = SavedPlace("work", 55.7000, 37.5000, 1_700_000_000_000L)

    private fun zone(
        id: Long,
        placeKey: String = "home",
        text: String = "поливать цветы",
        transition: GeofenceTransition = GeofenceTransition.ENTER,
    ): GeofenceZone = GeofenceZone(
        id = id,
        placeKey = placeKey,
        title = if (placeKey == "work") "работа" else "дом",
        latitude = 55.7558,
        longitude = 37.6173,
        radiusMeters = 150f,
        text = text,
        transition = transition,
        createdAtMillis = 1_700_000_000_000L,
    )

    private fun seeded(store: FakeGeofenceStore): FakeGeofenceStore {
        store.storedPlaces["home"] = homePlace()
        store.storedPlaces["work"] = workPlace()
        return store
    }

    private fun placeArgs(place: String): Args = Args.of("place" to ArgValue.Text(place))

    private fun createArgs(
        place: String = "home",
        text: String = "поливать цветы",
        on: Boolean = true,
    ): Args = Args.of(
        "place" to ArgValue.Text(place),
        "text" to ArgValue.Text(text),
        "on" to ArgValue.Flag(on),
    )

    private fun intent(toolId: String, args: Args = Args.EMPTY): Intent = Intent(
        toolId = toolId,
        args = args,
        confidence = 1.0,
        utteranceId = "u1",
        phrase = toolId,
    )

    private fun registryOf(vararg tools: Tool): ToolRegistry {
        val registry = ToolRegistry()
        tools.forEach { registry.register(it) }
        return registry
    }

    // --- Запоминание места ---

    @Test
    fun rememberHomeSavesCoordinates() = runBlocking {
        val location = FakeLocationProvider(fix())
        val store = FakeGeofenceStore()
        val tool = RememberPlaceTool(location, store)

        val result = tool.execute(placeArgs("home"), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("твой дом"))
        assertTrue(result.message.contains("55,75580"))
        assertEquals("home", result.data["place"])
        assertEquals(1, location.asked)
        val saved = store.storedPlaces["home"]
        assertTrue(saved != null)
        assertEquals(55.7558, saved!!.latitude, 0.00001)
        assertEquals(37.6173, saved.longitude, 0.00001)
        assertTrue(tool.verify(placeArgs("home")))
    }

    @Test
    fun rememberWorkSavesCoordinates() = runBlocking {
        val store = FakeGeofenceStore()
        val tool = RememberPlaceTool(FakeLocationProvider(fix(55.7, 37.5)), store)

        val result = tool.execute(placeArgs("work"), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("твоя работа"))
        assertEquals("work", result.data["place"])
        assertTrue(store.storedPlaces.containsKey("work"))
        assertFalse(store.storedPlaces.containsKey("home"))
        assertTrue(tool.verify(placeArgs("work")))
    }

    @Test
    fun rememberPlaceDescribeNamesPlace() {
        val tool = RememberPlaceTool(FakeLocationProvider(fix()), FakeGeofenceStore())

        assertEquals("запомнить, где твой дом", tool.describe(placeArgs("home")))
        assertEquals("запомнить, где твоя работа", tool.describe(placeArgs("work")))
        assertEquals("запомнить место", tool.describe(placeArgs("дача")))
    }

    @Test
    fun rememberPlaceWithoutLocationPermissionIsHonest() = runBlocking {
        val store = FakeGeofenceStore()
        val tool = RememberPlaceTool(FakeLocationProvider(LocationResult.NoPermission), store)

        val result = tool.execute(placeArgs("home"), "u1")

        assertFalse(result.ok)
        assertEquals("permission:location", result.failure)
        assertTrue(result.message.contains("Нет разрешения на геолокацию"))
        assertTrue(store.storedPlaces.isEmpty())
        assertFalse(tool.verify(placeArgs("home")))
    }

    @Test
    fun rememberPlaceWhenLocationUnavailableIsHonest() = runBlocking {
        val store = FakeGeofenceStore()
        val tool = RememberPlaceTool(FakeLocationProvider(LocationResult.Unavailable), store)

        val result = tool.execute(placeArgs("home"), "u1")

        assertFalse(result.ok)
        assertEquals("unavailable", result.failure)
        assertTrue(result.message.contains("не дал координат"))
        assertTrue(store.storedPlaces.isEmpty())
        assertFalse(tool.verify(placeArgs("home")))
    }

    @Test
    fun rememberPlaceWhenLocationFailsIsHonest() = runBlocking {
        val tool = RememberPlaceTool(FakeLocationProvider(LocationResult.Failed("таймаут")), FakeGeofenceStore())

        val result = tool.execute(placeArgs("home"), "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("таймаут"))
        assertFalse(tool.verify(placeArgs("home")))
    }

    @Test
    fun rememberPlaceWithUnknownPlaceIsRefused() = runBlocking {
        val location = FakeLocationProvider(fix())
        val tool = RememberPlaceTool(location, FakeGeofenceStore())

        val result = tool.execute(placeArgs("garage"), "u1")

        assertFalse(result.ok)
        assertEquals("unknown_place", result.failure)
        assertEquals(0, location.asked)
        assertFalse(tool.verify(placeArgs("garage")))
    }

    @Test
    fun rememberPlaceVerifyFailsBeforeExecution() = runBlocking {
        val tool = RememberPlaceTool(FakeLocationProvider(fix()), FakeGeofenceStore())

        assertFalse(tool.verify(placeArgs("home")))
    }

    @Test
    fun rememberPlaceVerifyFailsWhenStoreLosesPlace() = runBlocking {
        val store = FakeGeofenceStore()
        store.keepPlaces = false
        val tool = RememberPlaceTool(FakeLocationProvider(fix()), store)

        val result = tool.execute(placeArgs("home"), "u1")

        assertTrue(result.ok)
        assertFalse(tool.verify(placeArgs("home")))
    }

    @Test
    fun rememberPlaceGateActsAtLevelOne() = runBlocking {
        val tool = RememberPlaceTool(FakeLocationProvider(fix()), FakeGeofenceStore())
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(intent("geofence.remember_place", placeArgs("home")), DeviceState())

        assertEquals(1, (decision as GateDecision.Act).level)
        assertEquals(1, tool.spec.level(placeArgs("home"), DeviceState()))
        assertTrue(tool.spec.offline)
    }

    @Test
    fun rememberPlaceIsNotAllowedWhenLocked() = runBlocking {
        val tool = RememberPlaceTool(FakeLocationProvider(fix()), FakeGeofenceStore())
        val gate = Gate(registryOf(tool))

        assertFalse(tool.spec.allowedWhenLocked)
        val decision = gate.decide(intent("geofence.remember_place", placeArgs("home")), DeviceState(locked = true))
        assertEquals(RefuseReason.LOCKED_SCREEN, (decision as GateDecision.Refuse).reason)
    }

    // --- Создание напоминания ---

    @Test
    fun createGeofenceRegistersZoneForHome() = runBlocking {
        val store = seeded(FakeGeofenceStore())
        val registrar = FakeGeofenceRegistrar()
        val tool = CreateGeofenceTool(store, registrar)

        val result = tool.execute(createArgs(), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("поливать цветы"))
        assertTrue(result.message.contains("прихожу домой"))
        assertEquals(1, store.storedZones.size)
        val stored = store.storedZones[0]
        assertEquals("home", stored.placeKey)
        assertEquals("дом", stored.title)
        assertEquals(GeofenceTransition.ENTER, stored.transition)
        assertEquals(55.7558, stored.latitude, 0.00001)
        assertEquals(37.6173, stored.longitude, 0.00001)
        assertEquals(1, registrar.registered.size)
        assertEquals(stored.id, registrar.registered[0].id)
        assertEquals("home", result.data["place"])
        assertTrue(tool.verify(createArgs()))
    }

    @Test
    fun createGeofenceForWorkExit() = runBlocking {
        val store = seeded(FakeGeofenceStore())
        val registrar = FakeGeofenceRegistrar()
        val tool = CreateGeofenceTool(store, registrar)
        val args = createArgs(place = "work", text = "купить хлеб", on = false)

        val result = tool.execute(args, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("купить хлеб"))
        assertTrue(result.message.contains("ухожу с работы"))
        val stored = store.storedZones.single()
        assertEquals("work", stored.placeKey)
        assertEquals("работа", stored.title)
        assertEquals(GeofenceTransition.EXIT, stored.transition)
        assertEquals(55.7, stored.latitude, 0.00001)
        assertTrue(tool.verify(args))
    }

    @Test
    fun createGeofenceUsesDefaultRadius() = runBlocking {
        val store = seeded(FakeGeofenceStore())
        val tool = CreateGeofenceTool(store, FakeGeofenceRegistrar())

        val result = tool.execute(createArgs(), "u1")

        assertTrue(result.ok)
        assertEquals(150f, store.storedZones.single().radiusMeters, 0.01f)
        assertEquals("150", result.data["radius"])
    }

    @Test
    fun createGeofenceWithoutSavedHomeRefuses() = runBlocking {
        val store = FakeGeofenceStore()
        val registrar = FakeGeofenceRegistrar()
        val tool = CreateGeofenceTool(store, registrar)

        val result = tool.execute(createArgs(), "u1")

        assertFalse(result.ok)
        assertEquals("no_place", result.failure)
        assertTrue(result.message.contains("Не знаю, где твой дом"))
        assertTrue(result.message.contains("запомни, что это мой дом"))
        assertTrue(store.storedZones.isEmpty())
        assertTrue(registrar.registered.isEmpty())
        assertFalse(tool.verify(createArgs()))
    }

    @Test
    fun createGeofenceWithoutSavedWorkRefuses() = runBlocking {
        val store = FakeGeofenceStore()
        val tool = CreateGeofenceTool(store, FakeGeofenceRegistrar())
        val args = createArgs(place = "work")

        val result = tool.execute(args, "u1")

        assertFalse(result.ok)
        assertEquals("no_place", result.failure)
        assertTrue(result.message.contains("Не знаю, где твоя работа"))
        assertTrue(result.message.contains("запомни, что это моя работа"))
        assertTrue(store.storedZones.isEmpty())
        assertFalse(tool.verify(args))
    }

    @Test
    fun createGeofenceWithoutFineLocationRefusesAndRollsBack() = runBlocking {
        val store = seeded(FakeGeofenceStore())
        val registrar = FakeGeofenceRegistrar(GeofenceRegistration.NoFineLocation)
        val tool = CreateGeofenceTool(store, registrar)

        val result = tool.execute(createArgs(), "u1")

        assertFalse(result.ok)
        assertEquals("permission:fine_location", result.failure)
        assertTrue(result.message.contains("точную геолокацию"))
        assertTrue(store.storedZones.isEmpty())
        assertFalse(tool.verify(createArgs()))
    }

    @Test
    fun createGeofenceWithoutBackgroundLocationRefusesAndRollsBack() = runBlocking {
        val store = seeded(FakeGeofenceStore())
        val registrar = FakeGeofenceRegistrar(GeofenceRegistration.NoBackgroundLocation)
        val tool = CreateGeofenceTool(store, registrar)

        val result = tool.execute(createArgs(), "u1")

        assertFalse(result.ok)
        assertEquals("permission:background_location", result.failure)
        assertTrue(result.message.contains("в фоне"))
        assertTrue(store.storedZones.isEmpty())
        assertFalse(tool.verify(createArgs()))
    }

    @Test
    fun createGeofenceWhenRegistrarUnavailableRefusesAndRollsBack() = runBlocking {
        val store = seeded(FakeGeofenceStore())
        val registrar = FakeGeofenceRegistrar(GeofenceRegistration.Unavailable("нет службы геозон"))
        val tool = CreateGeofenceTool(store, registrar)

        val result = tool.execute(createArgs(), "u1")

        assertFalse(result.ok)
        assertEquals("unavailable", result.failure)
        assertTrue(result.message.contains("нет службы геозон"))
        assertTrue(store.storedZones.isEmpty())
        assertFalse(tool.verify(createArgs()))
    }

    @Test
    fun createGeofenceWhenRegistrarFailsRefusesAndRollsBack() = runBlocking {
        val store = seeded(FakeGeofenceStore())
        val registrar = FakeGeofenceRegistrar(GeofenceRegistration.Failed("сбой регистрации"))
        val tool = CreateGeofenceTool(store, registrar)

        val result = tool.execute(createArgs(), "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("сбой регистрации"))
        assertTrue(store.storedZones.isEmpty())
        assertTrue(registrar.registered.isEmpty())
        assertFalse(tool.verify(createArgs()))
    }

    @Test
    fun createGeofenceWithEmptyTextIsRefused() = runBlocking {
        val store = seeded(FakeGeofenceStore())
        val registrar = FakeGeofenceRegistrar()
        val tool = CreateGeofenceTool(store, registrar)

        val result = tool.execute(createArgs(text = "   "), "u1")

        assertFalse(result.ok)
        assertEquals("no_text", result.failure)
        assertTrue(store.storedZones.isEmpty())
        assertTrue(registrar.registered.isEmpty())
        assertFalse(tool.verify(createArgs(text = "   ")))
    }

    @Test
    fun createGeofenceWithoutDirectionIsRefused() = runBlocking {
        val store = seeded(FakeGeofenceStore())
        val registrar = FakeGeofenceRegistrar()
        val tool = CreateGeofenceTool(store, registrar)
        val args = Args.of(
            "place" to ArgValue.Text("home"),
            "text" to ArgValue.Text("поливать цветы"),
        )

        val result = tool.execute(args, "u1")

        assertFalse(result.ok)
        assertEquals("no_direction", result.failure)
        assertTrue(store.storedZones.isEmpty())
        assertTrue(registrar.registered.isEmpty())
        assertFalse(tool.verify(args))
    }

    @Test
    fun createGeofenceWithUnknownPlaceIsRefused() = runBlocking {
        val store = seeded(FakeGeofenceStore())
        val registrar = FakeGeofenceRegistrar()
        val tool = CreateGeofenceTool(store, registrar)

        val result = tool.execute(createArgs(place = "dacha"), "u1")

        assertFalse(result.ok)
        assertEquals("unknown_place", result.failure)
        assertTrue(store.storedZones.isEmpty())
        assertTrue(registrar.registered.isEmpty())
    }

    @Test
    fun createGeofenceDescribeNamesTextAndPlace() {
        val tool = CreateGeofenceTool(seeded(FakeGeofenceStore()), FakeGeofenceRegistrar())

        assertEquals("напоминать «поливать цветы», когда прихожу домой", tool.describe(createArgs()))
        assertEquals(
            "напоминать «купить хлеб», когда ухожу с работы",
            tool.describe(createArgs(place = "work", text = "купить хлеб", on = false)),
        )
        assertEquals(
            "напоминание по геозоне: «поливать цветы»",
            tool.describe(Args.of("place" to ArgValue.Text("home"), "text" to ArgValue.Text("поливать цветы"))),
        )
        assertEquals("напоминание по геозоне", tool.describe(Args.EMPTY))
    }

    @Test
    fun createGeofenceVerifyFailsBeforeExecution() = runBlocking {
        val tool = CreateGeofenceTool(seeded(FakeGeofenceStore()), FakeGeofenceRegistrar())

        assertFalse(tool.verify(createArgs()))
    }

    @Test
    fun createGeofenceVerifyFailsWhenStoreDidNotSave() = runBlocking {
        val store = seeded(FakeGeofenceStore())
        store.keepZones = false
        val registrar = FakeGeofenceRegistrar()
        val tool = CreateGeofenceTool(store, registrar)

        val result = tool.execute(createArgs(), "u1")

        assertTrue(result.ok)
        assertEquals(1, registrar.registered.size)
        assertTrue(store.storedZones.isEmpty())
        assertFalse(tool.verify(createArgs()))
    }

    @Test
    fun createGeofenceVerifyFailsAfterRegistrarRefusal() = runBlocking {
        val store = seeded(FakeGeofenceStore())
        val tool = CreateGeofenceTool(store, FakeGeofenceRegistrar(GeofenceRegistration.NoFineLocation))

        val result = tool.execute(createArgs(), "u1")

        assertFalse(result.ok)
        assertFalse(tool.verify(createArgs()))
    }

    @Test
    fun createGeofenceGateActsAtLevelOne() = runBlocking {
        val tool = CreateGeofenceTool(seeded(FakeGeofenceStore()), FakeGeofenceRegistrar())
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(intent("geofence.create", createArgs()), DeviceState())

        assertEquals(1, (decision as GateDecision.Act).level)
        assertEquals(1, tool.spec.level(createArgs(), DeviceState()))
        assertTrue(tool.spec.offline)
    }

    // --- Список напоминаний ---

    @Test
    fun listGeofencesWhenEmptyIsHonest() = runBlocking {
        val tool = ListGeofencesTool(FakeGeofenceStore())

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals("Активных напоминаний по геозонам нет.", result.message)
        assertEquals("0", result.data["count"])
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun listGeofencesNamesTextAndPlace() = runBlocking {
        val store = FakeGeofenceStore()
        store.storedZones += zone(1, "home", "поливать цветы", GeofenceTransition.ENTER)
        store.storedZones += zone(2, "work", "купить хлеб", GeofenceTransition.EXIT)
        val tool = ListGeofencesTool(store)

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("поливать цветы"))
        assertTrue(result.message.contains("прихожу домой"))
        assertTrue(result.message.contains("купить хлеб"))
        assertTrue(result.message.contains("ухожу с работы"))
        assertEquals("2", result.data["count"])
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun listGeofencesWhenStoreFailsIsHonest() = runBlocking {
        val store = FakeGeofenceStore()
        store.failZones = true
        val tool = ListGeofencesTool(store)

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("хранилище недоступно"))
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun listGeofencesVerifyFailsBeforeExecution() = runBlocking {
        val tool = ListGeofencesTool(FakeGeofenceStore())

        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun listGeofencesVerifyFailsWhenStoreChanged() = runBlocking {
        val store = FakeGeofenceStore()
        store.storedZones += zone(1)
        val tool = ListGeofencesTool(store)

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(tool.verify(Args.EMPTY))
        store.storedZones.clear()
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun listGeofencesGateActsAtLevelZero() = runBlocking {
        val tool = ListGeofencesTool(FakeGeofenceStore())
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(intent("geofence.list"), DeviceState())

        assertEquals(0, (decision as GateDecision.Act).level)
        assertEquals(0, tool.spec.level(Args.EMPTY, DeviceState()))
        assertTrue(tool.spec.offline)
    }

    // --- Удаление напоминаний ---

    @Test
    fun deleteGeofencesByPlaceRemovesOnlyThatPlace() = runBlocking {
        val store = FakeGeofenceStore()
        store.storedZones += zone(1, "home", "поливать цветы")
        store.storedZones += zone(2, "work", "купить хлеб")
        val registrar = FakeGeofenceRegistrar()
        val tool = DeleteGeofenceTool(store, registrar)

        val result = tool.execute(placeArgs("home"), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Напоминания по геозоне «дом» удалены: 1."))
        assertEquals(listOf(2L), store.storedZones.map { it.id })
        assertEquals(listOf(1L), registrar.unregistered)
        assertTrue(tool.verify(placeArgs("home")))
    }

    @Test
    fun deleteGeofencesAllRemovesEverything() = runBlocking {
        val store = FakeGeofenceStore()
        store.storedZones += zone(1, "home", "поливать цветы")
        store.storedZones += zone(2, "work", "купить хлеб")
        val registrar = FakeGeofenceRegistrar()
        val tool = DeleteGeofenceTool(store, registrar)

        val result = tool.execute(placeArgs("all"), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Все напоминания по геозонам удалены: 2."))
        assertTrue(store.storedZones.isEmpty())
        assertEquals(listOf(1L, 2L), registrar.unregistered)
        assertTrue(tool.verify(placeArgs("all")))
    }

    @Test
    fun deleteGeofencesWhenNothingToDeleteIsHonest() = runBlocking {
        val tool = DeleteGeofenceTool(FakeGeofenceStore(), FakeGeofenceRegistrar())

        val result = tool.execute(placeArgs("all"), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("удалять нечего"))
        assertEquals("0", result.data["removed"])
        assertTrue(tool.verify(placeArgs("all")))
    }

    @Test
    fun deleteGeofencesForEmptyPlaceIsHonest() = runBlocking {
        val store = FakeGeofenceStore()
        store.storedZones += zone(1, "home", "поливать цветы")
        val tool = DeleteGeofenceTool(store, FakeGeofenceRegistrar())

        val result = tool.execute(placeArgs("work"), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Напоминаний по геозоне «работа» нет"))
        assertEquals(1, store.storedZones.size)
        assertTrue(tool.verify(placeArgs("work")))
    }

    @Test
    fun deleteGeofencesWithUnknownPlaceIsRefused() = runBlocking {
        val store = FakeGeofenceStore()
        store.storedZones += zone(1, "home", "поливать цветы")
        val registrar = FakeGeofenceRegistrar()
        val tool = DeleteGeofenceTool(store, registrar)

        val result = tool.execute(placeArgs("dacha"), "u1")

        assertFalse(result.ok)
        assertEquals("unknown_place", result.failure)
        assertEquals(1, store.storedZones.size)
        assertTrue(registrar.unregistered.isEmpty())
        assertFalse(tool.verify(placeArgs("dacha")))
    }

    @Test
    fun deleteGeofencesWhenRegistrarFailsKeepsZone() = runBlocking {
        val store = FakeGeofenceStore()
        store.storedZones += zone(1, "home", "поливать цветы")
        val registrar = FakeGeofenceRegistrar(GeofenceRegistration.Failed("сбой снятия"))
        val tool = DeleteGeofenceTool(store, registrar)

        val result = tool.execute(placeArgs("home"), "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("не получилось снять зону: сбой снятия"))
        assertEquals(1, store.storedZones.size)
        assertFalse(tool.verify(placeArgs("home")))
    }

    @Test
    fun deleteGeofencesWhenRegistrarUnavailableKeepsZone() = runBlocking {
        val store = FakeGeofenceStore()
        store.storedZones += zone(1, "home", "поливать цветы")
        val registrar = FakeGeofenceRegistrar(GeofenceRegistration.Unavailable("нет службы"))
        val tool = DeleteGeofenceTool(store, registrar)

        val result = tool.execute(placeArgs("home"), "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("служба геозон недоступна: нет службы"))
        assertEquals(1, store.storedZones.size)
        assertFalse(tool.verify(placeArgs("home")))
    }

    @Test
    fun deleteGeofencesWhenStoreRemoveFailsIsHonest() = runBlocking {
        val store = FakeGeofenceStore()
        store.storedZones += zone(1, "home", "поливать цветы")
        store.failRemove = true
        val tool = DeleteGeofenceTool(store, FakeGeofenceRegistrar())

        val result = tool.execute(placeArgs("home"), "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("не получилось убрать запись «поливать цветы»"))
        assertEquals(1, store.storedZones.size)
        assertFalse(tool.verify(placeArgs("home")))
    }

    @Test
    fun deleteGeofencesPartiallyReportsHonestly() = runBlocking {
        val store = FakeGeofenceStore()
        store.storedZones += zone(1, "home", "поливать цветы")
        store.storedZones += zone(2, "work", "купить хлеб")
        val registrar = object : GeofenceRegistrar {
            override fun register(zone: GeofenceZone): GeofenceRegistration = GeofenceRegistration.Registered
            override fun unregister(zoneId: Long): GeofenceRegistration =
                if (zoneId == 2L) GeofenceRegistration.Failed("сбой") else GeofenceRegistration.Registered
        }
        val tool = DeleteGeofenceTool(store, registrar)

        val result = tool.execute(placeArgs("all"), "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("Удалил напоминаний: 1, но 1 снять не удалось"))
        assertEquals(listOf(2L), store.storedZones.map { it.id })
        assertEquals("1", result.data["removed"])
        assertFalse(tool.verify(placeArgs("all")))
    }

    @Test
    fun deleteGeofencesDescribeMentionsPlaceAndAll() {
        val tool = DeleteGeofenceTool(FakeGeofenceStore(), FakeGeofenceRegistrar())

        assertEquals("удалить все напоминания по геозонам", tool.describe(placeArgs("all")))
        assertEquals("удалить напоминания по геозоне: дом", tool.describe(placeArgs("home")))
        assertEquals("удалить напоминания по геозоне: работа", tool.describe(placeArgs("work")))
        assertEquals("удалить напоминания по геозонам", tool.describe(placeArgs("dacha")))
    }

    @Test
    fun deleteGeofencesVerifyFailsBeforeExecution() = runBlocking {
        val store = FakeGeofenceStore()
        store.storedZones += zone(1, "home", "поливать цветы")
        val tool = DeleteGeofenceTool(store, FakeGeofenceRegistrar())

        assertFalse(tool.verify(placeArgs("home")))
    }

    @Test
    fun deleteGeofencesGateConfirmsAtLevelThree() = runBlocking {
        val tool = DeleteGeofenceTool(FakeGeofenceStore(), FakeGeofenceRegistrar())
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(intent("geofence.delete", placeArgs("home")), DeviceState())

        val confirm = decision as GateDecision.Confirm
        assertEquals(3, confirm.request.level)
        assertEquals(ConfirmMode.YES, confirm.request.mode)
        assertEquals(3, tool.spec.level(placeArgs("home"), DeviceState()))
    }

    @Test
    fun deleteGeofencesGateRefusesWhenLocked() = runBlocking {
        val tool = DeleteGeofenceTool(FakeGeofenceStore(), FakeGeofenceRegistrar())
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(intent("geofence.delete", placeArgs("all")), DeviceState(locked = true))

        assertEquals(RefuseReason.LOCKED_SCREEN, (decision as GateDecision.Refuse).reason)
        assertFalse(tool.spec.allowedWhenLocked)
    }

    // --- Общее ---

    @Test
    fun geofenceCreateGateAsksWhenArgumentsAreMissing() = runBlocking {
        val tool = CreateGeofenceTool(seeded(FakeGeofenceStore()), FakeGeofenceRegistrar())
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(intent("geofence.create", placeArgs("home")), DeviceState())

        assertEquals(AskReason.MISSING_ARGUMENT, (decision as GateDecision.AskAgain).reason)
    }

    @Test
    fun geofenceToolsAreOfflineAndNotAllowedWhenLocked() {
        val tools = registryOf(
            RememberPlaceTool(FakeLocationProvider(fix()), FakeGeofenceStore()),
            CreateGeofenceTool(seeded(FakeGeofenceStore()), FakeGeofenceRegistrar()),
            ListGeofencesTool(FakeGeofenceStore()),
            DeleteGeofenceTool(FakeGeofenceStore(), FakeGeofenceRegistrar()),
        ).all()

        assertEquals(4, tools.size)
        assertTrue(tools.all { it.spec.offline })
        assertTrue(tools.all { !it.spec.allowedWhenLocked })
        assertEquals(setOf("geofence.remember_place", "geofence.create", "geofence.list", "geofence.delete"), tools.map { it.spec.id }.toSet())
    }
}
