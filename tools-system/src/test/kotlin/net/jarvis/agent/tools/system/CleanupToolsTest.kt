package net.jarvis.agent.tools.system

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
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
import java.io.File

private class FakeCleanupPower(var result: SystemPowerResult = SystemPowerResult.Done) : SystemPowerPort {
    var reboots = 0
    var kills = 0

    override fun reboot(): SystemPowerResult {
        reboots++
        return result
    }

    override fun killBackground(): SystemPowerResult {
        kills++
        return result
    }
}

private class FakeCleanupUsage(var result: AppUsageResult) : AppUsageReader {
    override suspend fun lastWeek(): AppUsageResult = result
}

private class FakeCleanupMusic(var result: MusicSearchResult) : MusicLibrary {
    var query: String? = null

    override suspend fun search(query: String): MusicSearchResult {
        this.query = query
        return result
    }
}

private class FakeCleanupMedia(var result: MediaResult = MediaResult.Applied) : MediaController {
    var track: String? = null

    override fun play(): MediaResult = MediaResult.Applied
    override fun pause(): MediaResult = MediaResult.Applied
    override fun next(): MediaResult = MediaResult.Applied
    override fun previous(): MediaResult = MediaResult.Applied
    override fun nowPlaying(): String? = null

    override fun playTrack(uri: String): MediaResult {
        track = uri
        return result
    }
}

private class FakeCleanupCamera(var recordResult: VideoResult = VideoResult.Failed("нет")) : CameraPort {
    var seconds: Int? = null

    override suspend fun shoot(selfie: Boolean): CameraResult = CameraResult.Failed("не используется")

    override suspend fun record(seconds: Int): VideoResult {
        this.seconds = seconds
        return recordResult
    }
}

private class FakeCleanupStore : GeofenceStore {
    val places = mutableMapOf<String, SavedPlace>()
    var failPlace = false

    override suspend fun zones(): List<GeofenceZone> = emptyList()
    override suspend fun add(zone: GeofenceZone): GeofenceZone = zone
    override suspend fun remove(id: Long): Boolean = false

    override suspend fun place(key: String): SavedPlace? {
        if (failPlace) throw IllegalStateException("хранилище недоступно")
        return places[key]
    }

    override suspend fun savePlace(place: SavedPlace): SavedPlace {
        places[place.key] = place
        return place
    }
}

private class FakeCleanupNavigator(var routeResult: LaunchResult = LaunchResult.Opened) : Navigator {
    var last: Triple<Double, Double, String>? = null

    override fun routeHome(): LaunchResult = LaunchResult.Opened

    override fun route(latitude: Double, longitude: Double, mode: String): LaunchResult {
        last = Triple(latitude, longitude, mode)
        return routeResult
    }
}

private class FakeCleanupPlaces(var result: PlacesResult) : PlacesService {
    var lastKind: String? = null
    var lastLimit: Int? = null

    override suspend fun nearestAtms(limit: Int): PlacesResult = result

    override suspend fun nearest(kind: String, limit: Int): PlacesResult {
        lastKind = kind
        lastLimit = limit
        return result
    }
}

/** Инструменты блока 6: зачистка каталога (13 команд) и честные отказы. */
class CleanupToolsTest {

    private fun text(value: String) = ArgValue.Text(value)
    private fun number(value: Long) = ArgValue.Number(value)

    private fun args(vararg pairs: Pair<String, ArgValue>) = Args.of(*pairs)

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

    private fun homeStore(): FakeCleanupStore = FakeCleanupStore().apply {
        places["home"] = SavedPlace("home", 55.75, 37.61, 1_000L)
        places["work"] = SavedPlace("work", 55.80, 37.70, 2_000L)
    }

    private fun videoFile(): File {
        val file = File.createTempFile("jarvis-video-", ".mp4")
        file.writeBytes(byteArrayOf(1, 2, 3, 4))
        return file
    }

    // --- system.reboot ---

    @Test
    fun rebootSuccess() = runBlocking {
        val power = FakeCleanupPower(SystemPowerResult.Done)
        val tool = RebootTool(power)

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals(1, power.reboots)
        assertTrue(result.message.contains("Перезагружаю"))
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun rebootWithoutShizukuIsHonest() = runBlocking {
        val tool = RebootTool(FakeCleanupPower(SystemPowerResult.NoShizuku))

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("no_shizuku", result.failure)
        assertTrue(result.message.contains("Shizuku"))
        assertTrue(result.message.contains("разрешение"))
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun rebootFailureIsHonest() = runBlocking {
        val tool = RebootTool(FakeCleanupPower(SystemPowerResult.Failed("команда не сработала")))

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("команда не сработала"))
        assertFalse(tool.verify(Args.EMPTY))
    }

    // --- system.kill_background ---

    @Test
    fun killBackgroundSuccess() = runBlocking {
        val power = FakeCleanupPower(SystemPowerResult.Done)
        val tool = KillBackgroundTool(power)

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals(1, power.kills)
        assertTrue(result.message.contains("Закрыл фоновые приложения"))
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun killBackgroundWithoutShizukuIsHonest() = runBlocking {
        val tool = KillBackgroundTool(FakeCleanupPower(SystemPowerResult.NoShizuku))

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("no_shizuku", result.failure)
        assertTrue(result.message.contains("Shizuku"))
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun killBackgroundFailureIsHonest() = runBlocking {
        val tool = KillBackgroundTool(FakeCleanupPower(SystemPowerResult.Failed("код 1")))

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("код 1"))
    }

    @Test
    fun powerToolsRequireConfirmationAndRefuseWhenLocked() = runBlocking {
        val gate = Gate(
            registryOf(
                RebootTool(FakeCleanupPower()),
                KillBackgroundTool(FakeCleanupPower()),
            ),
        )

        val reboot = gate.decide(intent("system.reboot"), DeviceState())
        val kill = gate.decide(intent("system.kill_background"), DeviceState())
        val locked = gate.decide(intent("system.reboot"), DeviceState(locked = true))

        assertEquals(3, (reboot as GateDecision.Confirm).request.level)
        assertEquals(ConfirmMode.YES, reboot.request.mode)
        assertEquals(3, (kill as GateDecision.Confirm).request.level)
        assertEquals(RefuseReason.LOCKED_SCREEN, (locked as GateDecision.Refuse).reason)
    }

    // --- usage.app_time ---

    @Test
    fun appTimeReportsLastWeek() = runBlocking {
        val usage = FakeCleanupUsage(
            AppUsageResult.Apps(
                listOf(
                    AppUsage("org.telegram.messenger", "Телеграм", (2 * 60 + 15) * 60_000L),
                    AppUsage("com.google.android.youtube", "YouTube", 30 * 60_000L),
                ),
            ),
        )
        val tool = AppTimeTool(usage)

        val result = tool.execute(args("app" to text("телеграм")), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Телеграм"))
        assertTrue(result.message.contains("2 ч 15 мин"))
        assertTrue(result.message.contains("7 дней"))
        assertEquals("org.telegram.messenger", result.data["package"])
        assertTrue(tool.verify(args("app" to text("телеграм"))))
    }

    @Test
    fun appTimeMatchesCaseInsensitiveAndMinutesOnly() = runBlocking {
        val usage = FakeCleanupUsage(
            AppUsageResult.Apps(listOf(AppUsage("com.youtube", "Ютуб", 45 * 60_000L))),
        )
        val tool = AppTimeTool(usage)

        val result = tool.execute(args("app" to text("ЮТУБ")), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("45 мин"))
    }

    @Test
    fun appTimeLessThanMinuteIsHonest() = runBlocking {
        val usage = FakeCleanupUsage(
            AppUsageResult.Apps(listOf(AppUsage("com.app", "Приложение", 20_000L))),
        )
        val tool = AppTimeTool(usage)

        val result = tool.execute(args("app" to text("приложение")), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("меньше минуты"))
    }

    @Test
    fun appTimeWithoutPermissionNamesWhereToGrant() = runBlocking {
        val tool = AppTimeTool(FakeCleanupUsage(AppUsageResult.NoPermission))

        val result = tool.execute(args("app" to text("телеграм")), "u1")

        assertFalse(result.ok)
        assertEquals("permission:usage_stats", result.failure)
        assertTrue(result.message.contains("Специальный доступ"))
        assertTrue(result.message.contains("Доступ к данным об использовании"))
        assertFalse(tool.verify(args("app" to text("телеграм"))))
    }

    @Test
    fun appTimeUnknownAppIsHonest() = runBlocking {
        val tool = AppTimeTool(FakeCleanupUsage(AppUsageResult.Apps(emptyList())))

        val result = tool.execute(args("app" to text("телеграм")), "u1")

        assertFalse(result.ok)
        assertEquals("app_not_found", result.failure)
        assertTrue(result.message.contains("Не нашёл приложение"))
        assertTrue(result.message.contains("телеграм"))
    }

    @Test
    fun appTimeFailureIsHonest() = runBlocking {
        val tool = AppTimeTool(FakeCleanupUsage(AppUsageResult.Failed("сбой")))

        val result = tool.execute(args("app" to text("телеграм")), "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("сбой"))
    }

    @Test
    fun appTimeEmptyArgumentIsHonest() = runBlocking {
        val tool = AppTimeTool(FakeCleanupUsage(AppUsageResult.Apps(emptyList())))

        val result = tool.execute(args("app" to text("   ")), "u1")

        assertFalse(result.ok)
        assertEquals("no_app", result.failure)
    }

    @Test
    fun appTimeGateActsAtLevelZero() = runBlocking {
        val gate = Gate(registryOf(AppTimeTool(FakeCleanupUsage(AppUsageResult.Apps(emptyList())))))

        val decision = gate.decide(intent("usage.app_time", args("app" to text("телеграм"))), DeviceState())

        assertEquals(0, (decision as GateDecision.Act).level)
    }

    // --- media.play_search ---

    @Test
    fun playSearchPlaysFirstTrack() = runBlocking {
        val music = FakeCleanupMusic(
            MusicSearchResult.Found(
                listOf(MusicTrack("Песня", "Исполнитель", "Альбом", "content://media/audio/1")),
            ),
        )
        val media = FakeCleanupMedia(MediaResult.Applied)
        val tool = MediaPlaySearchTool(music, media)

        val result = tool.execute(args("query" to text("песня")), "u1")

        assertTrue(result.ok)
        assertEquals("песня", music.query)
        assertEquals("content://media/audio/1", media.track)
        assertTrue(result.message.contains("Песня — Исполнитель"))
        assertEquals("content://media/audio/1", result.data["uri"])
        assertTrue(tool.verify(args("query" to text("песня"))))
    }

    @Test
    fun playSearchNotFoundUsesContractPhrase() = runBlocking {
        val tool = MediaPlaySearchTool(FakeCleanupMusic(MusicSearchResult.Found(emptyList())), FakeCleanupMedia())

        val result = tool.execute(args("query" to text("80-х")), "u1")

        assertFalse(result.ok)
        assertEquals("not_found", result.failure)
        assertEquals("Не нашёл в медиатеке: 80-х.", result.message)
        assertFalse(tool.verify(args("query" to text("80-х"))))
    }

    @Test
    fun playSearchPermissionIsHonest() = runBlocking {
        val tool = MediaPlaySearchTool(
            FakeCleanupMusic(MusicSearchResult.NeedsPermission("READ_MEDIA_AUDIO")),
            FakeCleanupMedia(),
        )

        val result = tool.execute(args("query" to text("песня")), "u1")

        assertFalse(result.ok)
        assertEquals("permission:READ_MEDIA_AUDIO", result.failure)
        assertTrue(result.message.contains("Нет доступа к музыке"))
    }

    @Test
    fun playSearchLibraryFailureIsHonest() = runBlocking {
        val tool = MediaPlaySearchTool(FakeCleanupMusic(MusicSearchResult.Failed("диск")), FakeCleanupMedia())

        val result = tool.execute(args("query" to text("песня")), "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("диск"))
    }

    @Test
    fun playSearchMediaFailureIsHonest() = runBlocking {
        val tool = MediaPlaySearchTool(
            FakeCleanupMusic(
                MusicSearchResult.Found(
                    listOf(MusicTrack("Песня", "Исполнитель", "Альбом", "content://media/audio/1")),
                ),
            ),
            FakeCleanupMedia(MediaResult.Failed("декодер")),
        )

        val result = tool.execute(args("query" to text("песня")), "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("декодер"))
        assertFalse(tool.verify(args("query" to text("песня"))))
    }

    @Test
    fun playSearchEmptyQueryIsHonest() = runBlocking {
        val tool = MediaPlaySearchTool(FakeCleanupMusic(MusicSearchResult.Found(emptyList())), FakeCleanupMedia())

        val result = tool.execute(args("query" to text(" ")), "u1")

        assertFalse(result.ok)
        assertEquals("no_query", result.failure)
    }

    @Test
    fun playSearchGateActsAtLevelOne() = runBlocking {
        val tool = MediaPlaySearchTool(FakeCleanupMusic(MusicSearchResult.Found(emptyList())), FakeCleanupMedia())
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(intent("media.play_search", args("query" to text("песня"))), DeviceState())

        assertEquals(1, (decision as GateDecision.Act).level)
    }

    // --- camera.record ---

    @Test
    fun cameraRecordSuccessAndVerifyByFile() = runBlocking {
        val file = videoFile()
        try {
            val camera = FakeCleanupCamera(VideoResult.Recorded(file.absolutePath, file.length()))
            val tool = CameraRecordTool(camera)

            val result = tool.execute(args("seconds" to number(10L)), "u1")

            assertTrue(result.ok)
            assertEquals(10, camera.seconds)
            assertTrue(result.message.contains("10 сек"))
            assertEquals(file.absolutePath, result.data["path"])
            assertTrue(tool.verify(args("seconds" to number(10L))))
        } finally {
            file.delete()
        }
    }

    @Test
    fun cameraRecordBoundariesOneAndSixtyAreAllowed() = runBlocking {
        val file = videoFile()
        try {
            val camera = FakeCleanupCamera(VideoResult.Recorded(file.absolutePath, file.length()))
            val tool = CameraRecordTool(camera)

            val one = tool.execute(args("seconds" to number(1L)), "u1")
            val sixty = tool.execute(args("seconds" to number(60L)), "u2")

            assertTrue(one.ok)
            assertTrue(sixty.ok)
            assertEquals(60, camera.seconds)
        } finally {
            file.delete()
        }
    }

    @Test
    fun cameraRecordRejectsOutOfRangeSeconds() = runBlocking {
        val camera = FakeCleanupCamera()
        val tool = CameraRecordTool(camera)

        val zero = tool.execute(args("seconds" to number(0L)), "u1")
        val sixtyOne = tool.execute(args("seconds" to number(61L)), "u2")
        val negative = tool.execute(args("seconds" to number(-5L)), "u3")

        assertFalse(zero.ok)
        assertFalse(sixtyOne.ok)
        assertFalse(negative.ok)
        assertEquals("bad_seconds", zero.failure)
        assertEquals("bad_seconds", sixtyOne.failure)
        assertEquals("bad_seconds", negative.failure)
        assertEquals(null, camera.seconds)
        assertTrue(zero.message.contains("от 1 до 60"))
    }

    @Test
    fun cameraRecordWithoutSecondsIsHonest() = runBlocking {
        val tool = CameraRecordTool(FakeCleanupCamera())

        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("no_seconds", result.failure)
    }

    @Test
    fun cameraRecordPermissionIsHonest() = runBlocking {
        val tool = CameraRecordTool(FakeCleanupCamera(VideoResult.NeedsPermission("android.permission.CAMERA")))

        val result = tool.execute(args("seconds" to number(5L)), "u1")

        assertFalse(result.ok)
        assertEquals("permission:android.permission.CAMERA", result.failure)
        assertTrue(result.message.contains("Нет разрешения на камеру"))
        assertFalse(tool.verify(args("seconds" to number(5L))))
    }

    @Test
    fun cameraRecordBusyIsHonest() = runBlocking {
        val tool = CameraRecordTool(FakeCleanupCamera(VideoResult.CameraBusy))

        val result = tool.execute(args("seconds" to number(5L)), "u1")

        assertFalse(result.ok)
        assertEquals("busy", result.failure)
        assertTrue(result.message.contains("занята"))
    }

    @Test
    fun cameraRecordNoCameraIsHonest() = runBlocking {
        val tool = CameraRecordTool(FakeCleanupCamera(VideoResult.NoCamera))

        val result = tool.execute(args("seconds" to number(5L)), "u1")

        assertFalse(result.ok)
        assertEquals("no_camera", result.failure)
        assertTrue(result.message.contains("не найдена"))
    }

    @Test
    fun cameraRecordFailureIsHonest() = runBlocking {
        val tool = CameraRecordTool(FakeCleanupCamera(VideoResult.Failed("не открылась")))

        val result = tool.execute(args("seconds" to number(5L)), "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("не открылась"))
    }

    @Test
    fun cameraRecordGateActsAtLevelOne() = runBlocking {
        val tool = CameraRecordTool(FakeCleanupCamera())
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(intent("camera.record", args("seconds" to number(10L))), DeviceState())

        assertEquals(1, (decision as GateDecision.Act).level)
    }

    // --- route.place ---

    @Test
    fun routePlaceHomeUsesSavedCoordinates() = runBlocking {
        val store = homeStore()
        val navigator = FakeCleanupNavigator(LaunchResult.Opened)
        val tool = RoutePlaceTool(store, navigator)

        val result = tool.execute(
            args("place" to text("дома"), "placeKey" to text("дом"), "mode" to text("car")),
            "u1",
        )

        assertTrue(result.ok)
        assertEquals(Triple(55.75, 37.61, "car"), navigator.last)
        assertTrue(result.message.contains("дом"))
        assertEquals("55.75", result.data["latitude"])
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun routePlaceWorkTransit() = runBlocking {
        val store = homeStore()
        val navigator = FakeCleanupNavigator(LaunchResult.Opened)
        val tool = RoutePlaceTool(store, navigator)

        val result = tool.execute(
            args("place" to text("работы"), "placeKey" to text("работа"), "mode" to text("transit")),
            "u1",
        )

        assertTrue(result.ok)
        assertEquals(Triple(55.80, 37.70, "transit"), navigator.last)
        assertTrue(result.message.contains("общественном транспорте"))
    }

    @Test
    fun routePlaceUnknownModeIsHonest() = runBlocking {
        val navigator = FakeCleanupNavigator(LaunchResult.Opened)
        val tool = RoutePlaceTool(homeStore(), navigator)

        val result = tool.execute(
            args("place" to text("дома"), "placeKey" to text("дом"), "mode" to text("walk")),
            "u1",
        )

        assertFalse(result.ok)
        assertEquals("unknown_mode", result.failure)
        assertEquals(null, navigator.last)
    }

    @Test
    fun routePlaceUnknownPlaceHintIsHonest() = runBlocking {
        val navigator = FakeCleanupNavigator(LaunchResult.Opened)
        val tool = RoutePlaceTool(homeStore(), navigator)

        val result = tool.execute(
            args("place" to text("кафе"), "placeKey" to text("кафе"), "mode" to text("car")),
            "u1",
        )

        assertFalse(result.ok)
        assertEquals("no_place", result.failure)
        assertTrue(result.message.contains("Запомнить можно дом или работу"))
        assertTrue(result.message.contains("запомни"))
        assertEquals(null, navigator.last)
    }

    @Test
    fun routePlaceHomeNotSavedTeachesHowToRemember() = runBlocking {
        val store = FakeCleanupStore()
        val navigator = FakeCleanupNavigator(LaunchResult.Opened)
        val tool = RoutePlaceTool(store, navigator)

        val result = tool.execute(
            args("place" to text("дома"), "placeKey" to text("дом"), "mode" to text("car")),
            "u1",
        )

        assertFalse(result.ok)
        assertEquals("no_place", result.failure)
        assertEquals(GeofencePlace.HOME.unknownMessage, result.message)
        assertTrue(result.message.contains("запомни"))
        assertEquals(null, navigator.last)
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun routePlaceWorkNotSavedTeachesHowToRemember() = runBlocking {
        val tool = RoutePlaceTool(FakeCleanupStore(), FakeCleanupNavigator())

        val result = tool.execute(
            args("place" to text("работы"), "placeKey" to text("работа"), "mode" to text("car")),
            "u1",
        )

        assertFalse(result.ok)
        assertEquals(GeofencePlace.WORK.unknownMessage, result.message)
    }

    @Test
    fun routePlaceStoreFailureIsHonest() = runBlocking {
        val store = homeStore().apply { failPlace = true }
        val tool = RoutePlaceTool(store, FakeCleanupNavigator())

        val result = tool.execute(
            args("place" to text("дома"), "placeKey" to text("дом"), "mode" to text("car")),
            "u1",
        )

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("хранилище недоступно"))
    }

    @Test
    fun routePlaceNavigatorManualIsHonest() = runBlocking {
        val tool = RoutePlaceTool(homeStore(), FakeCleanupNavigator(LaunchResult.Manual("нет приложения")))

        val result = tool.execute(
            args("place" to text("дома"), "placeKey" to text("дом"), "mode" to text("car")),
            "u1",
        )

        assertFalse(result.ok)
        assertEquals("manual", result.failure)
        assertTrue(result.message.contains("нет приложения"))
        assertTrue(result.message.contains("Открыл карты"))
        assertFalse(tool.verify(Args.EMPTY))
    }

    @Test
    fun routePlaceNavigatorFailureIsHonest() = runBlocking {
        val tool = RoutePlaceTool(homeStore(), FakeCleanupNavigator(LaunchResult.Failed("нет навигатора")))

        val result = tool.execute(
            args("place" to text("дома"), "placeKey" to text("дом"), "mode" to text("car")),
            "u1",
        )

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("нет навигатора"))
    }

    @Test
    fun routePlaceGateActsAtLevelOne() = runBlocking {
        val tool = RoutePlaceTool(homeStore(), FakeCleanupNavigator())
        val gate = Gate(registryOf(tool))

        val decision = gate.decide(
            intent(
                "route.place",
                args("place" to text("дома"), "placeKey" to text("дом"), "mode" to text("car")),
            ),
            DeviceState(),
        )

        assertEquals(1, (decision as GateDecision.Act).level)
    }

    // --- places.nearby ---

    @Test
    fun nearbyCafeReportsNameAndDistance() = runBlocking {
        val places = FakeCleanupPlaces(
            PlacesResult.Found(listOf(PlaceItem("Кофейня у дома", 320, 55.75, 37.61))),
        )
        val tool = NearbyPlacesTool(places)

        val result = tool.execute(args("kind" to text("cafe")), "u1")

        assertTrue(result.ok)
        assertEquals("cafe", places.lastKind)
        assertEquals(1, places.lastLimit)
        assertTrue(result.message.contains("Кофейня у дома"))
        assertTrue(result.message.contains("320 м"))
        assertEquals("320", result.data["distance"])
        assertTrue(tool.verify(args("kind" to text("cafe"))))
    }

    @Test
    fun nearbyFuelShowsKilometers() = runBlocking {
        val places = FakeCleanupPlaces(PlacesResult.Found(listOf(PlaceItem("АЗС", 1_250, 55.8, 37.7))))
        val tool = NearbyPlacesTool(places)

        val result = tool.execute(args("kind" to text("fuel")), "u1")

        assertTrue(result.ok)
        assertEquals("fuel", places.lastKind)
        assertTrue(result.message.contains("Ближайшая заправка"))
        assertTrue(result.message.contains("1,3 км"))
    }

    @Test
    fun nearbyChargingMapsKind() = runBlocking {
        val places = FakeCleanupPlaces(
            PlacesResult.Found(listOf(PlaceItem("Зарядка", 150, 55.7, 37.6))),
        )
        val tool = NearbyPlacesTool(places)

        val result = tool.execute(args("kind" to text("charging")), "u1")

        assertTrue(result.ok)
        assertEquals("charging", places.lastKind)
        assertTrue(result.message.contains("Ближайшая зарядная станция"))
    }

    @Test
    fun nearbyNothingFoundIsHonest() = runBlocking {
        val tool = NearbyPlacesTool(FakeCleanupPlaces(PlacesResult.NothingFound))

        val result = tool.execute(args("kind" to text("cafe")), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("не нашёл"))
        assertTrue(tool.verify(args("kind" to text("cafe"))))
    }

    @Test
    fun nearbyEmptyListIsHonest() = runBlocking {
        val tool = NearbyPlacesTool(FakeCleanupPlaces(PlacesResult.Found(emptyList())))

        val result = tool.execute(args("kind" to text("fuel")), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("заправок не нашёл"))
    }

    @Test
    fun nearbyNoLocationIsHonest() = runBlocking {
        val tool = NearbyPlacesTool(FakeCleanupPlaces(PlacesResult.NoLocation))

        val result = tool.execute(args("kind" to text("cafe")), "u1")

        assertFalse(result.ok)
        assertEquals("no_location", result.failure)
        assertFalse(tool.verify(args("kind" to text("cafe"))))
    }

    @Test
    fun nearbyNoPermissionIsHonest() = runBlocking {
        val tool = NearbyPlacesTool(FakeCleanupPlaces(PlacesResult.NoPermission))

        val result = tool.execute(args("kind" to text("cafe")), "u1")

        assertFalse(result.ok)
        assertEquals("permission:location", result.failure)
        assertTrue(result.message.contains("Нет разрешения на геолокацию"))
    }

    @Test
    fun nearbyOfflineIsHonest() = runBlocking {
        val tool = NearbyPlacesTool(FakeCleanupPlaces(PlacesResult.Offline))

        val result = tool.execute(args("kind" to text("cafe")), "u1")

        assertFalse(result.ok)
        assertEquals("offline", result.failure)
        assertTrue(result.message.contains("Без сети"))
    }

    @Test
    fun nearbyServiceFailureIsHonest() = runBlocking {
        val tool = NearbyPlacesTool(FakeCleanupPlaces(PlacesResult.Failed("код 500")))

        val result = tool.execute(args("kind" to text("cafe")), "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("код 500"))
    }

    @Test
    fun nearbyUnknownKindIsHonest() = runBlocking {
        val places = FakeCleanupPlaces(PlacesResult.NothingFound)
        val tool = NearbyPlacesTool(places)

        val result = tool.execute(args("kind" to text("bank")), "u1")

        assertFalse(result.ok)
        assertEquals("unknown_kind", result.failure)
        assertEquals(null, places.lastKind)
        assertTrue(result.message.contains("кафе"))
    }

    @Test
    fun nearbyGateActsAtLevelZeroAndRefusesOffline() = runBlocking {
        val tool = NearbyPlacesTool(FakeCleanupPlaces(PlacesResult.NothingFound))
        val gate = Gate(registryOf(tool))

        val online = gate.decide(intent("places.nearby", args("kind" to text("cafe"))), DeviceState())
        val offline = gate.decide(
            intent("places.nearby", args("kind" to text("cafe"))),
            DeviceState(offline = true),
        )

        assertEquals(0, (online as GateDecision.Act).level)
        assertEquals(RefuseReason.NEEDS_NETWORK, (offline as GateDecision.Refuse).reason)
    }

    // --- честные отказы ---

    private fun refusalTools(): List<Pair<Tool, Args>> = listOf(
        MediaIdentifyTool() to Args.EMPTY,
        MediaPlaylistAddTool() to Args.EMPTY,
        TrafficShowTool() to Args.EMPTY,
        PhotosSearchContentTool() to args("query" to text("моря")),
        LearningTrainTool() to args("minutes" to number(10L)),
        LearningDictionaryTool() to Args.EMPTY,
    )

    @Test
    fun honestRefusalsAreHonestEverywhere() = runBlocking {
        for ((tool, toolArgs) in refusalTools()) {
            val result = tool.execute(toolArgs, "u1")
            assertFalse(tool.spec.id + ": отказ должен быть ok=false", result.ok)
            assertEquals(tool.spec.id + ": код отказа", "not_connected", result.failure)
            assertTrue(tool.spec.id + ": текст отказа", result.message.isNotBlank())
            assertFalse(tool.spec.id + ": не должен говорить «не понял»", result.message.contains("не понял", ignoreCase = true))
            assertFalse(tool.spec.id + ": проверка результата", tool.verify(toolArgs))
            assertTrue(tool.spec.id + ": описание", tool.describe(toolArgs).isNotBlank())
            assertEquals(tool.spec.id + ": уровень 0", 0, tool.spec.level(toolArgs, DeviceState()))
            assertTrue(tool.spec.id + ": offline", tool.spec.offline)
            assertFalse(tool.spec.id + ": allowedWhenLocked", tool.spec.allowedWhenLocked)
        }
    }

    @Test
    fun photoSearchRefusalNamesQuery() = runBlocking {
        val tool = PhotosSearchContentTool()

        val result = tool.execute(args("query" to text("моря")), "u1")

        assertTrue(result.message.contains("Поиск по содержимому фото не подключён"))
        assertTrue(result.message.contains("моря"))
    }

    @Test
    fun learningTrainRefusalNamesMinutes() = runBlocking {
        val tool = LearningTrainTool()

        val result = tool.execute(args("minutes" to number(10L)), "u1")

        assertTrue(result.message.contains("Тренировка языка не подключена"))
        assertTrue(result.message.contains("10 минут"))
        assertTrue(tool.describe(args("minutes" to number(10L))).contains("10 минут"))
    }

    @Test
    fun honestRefusalsActAtLevelZeroEvenOffline() = runBlocking {
        val pairs = refusalTools()
        val registry = ToolRegistry()
        pairs.forEach { registry.register(it.first) }
        val gate = Gate(registry)

        for ((tool, toolArgs) in pairs) {
            val decision = gate.decide(intent(tool.spec.id, toolArgs), DeviceState(offline = true))
            assertEquals(tool.spec.id + ": уровень 0 в гейте", 0, (decision as GateDecision.Act).level)
        }
    }

    // --- общая таблица контракта ---

    @Test
    fun allThirteenToolsMatchContractSpecs() {
        val places = FakeCleanupPlaces(PlacesResult.NothingFound)
        val store = homeStore()
        val rows: List<Triple<Tool, List<String>, Triple<Int, Boolean, Boolean>>> = listOf(
            Triple(RebootTool(FakeCleanupPower()), emptyList(), Triple(3, true, false)),
            Triple(KillBackgroundTool(FakeCleanupPower()), emptyList(), Triple(3, true, false)),
            Triple(AppTimeTool(FakeCleanupUsage(AppUsageResult.Apps(emptyList()))), listOf("app"), Triple(0, true, false)),
            Triple(MediaPlaySearchTool(FakeCleanupMusic(MusicSearchResult.Found(emptyList())), FakeCleanupMedia()), listOf("query"), Triple(1, true, false)),
            Triple(MediaIdentifyTool(), emptyList(), Triple(0, true, false)),
            Triple(MediaPlaylistAddTool(), emptyList(), Triple(0, true, false)),
            Triple(CameraRecordTool(FakeCleanupCamera()), listOf("seconds"), Triple(1, true, false)),
            Triple(RoutePlaceTool(store, FakeCleanupNavigator()), listOf("place", "placeKey", "mode"), Triple(1, true, false)),
            Triple(TrafficShowTool(), emptyList(), Triple(0, true, false)),
            Triple(NearbyPlacesTool(places), listOf("kind"), Triple(0, false, false)),
            Triple(PhotosSearchContentTool(), listOf("query"), Triple(0, true, false)),
            Triple(LearningTrainTool(), listOf("minutes"), Triple(0, true, false)),
            Triple(LearningDictionaryTool(), emptyList(), Triple(0, true, false)),
        )

        assertEquals(13, rows.size)
        assertEquals(13, rows.map { it.first.spec.id }.toSet().size)
        for ((tool, slots, expected) in rows) {
            val spec = tool.spec
            assertEquals(spec.id + ": слоты", slots, spec.args.fields.map { it.name })
            assertEquals(spec.id + ": уровень", expected.first, spec.level(Args.EMPTY, DeviceState()))
            assertEquals(spec.id + ": offline", expected.second, spec.offline)
            assertEquals(spec.id + ": allowedWhenLocked", expected.third, spec.allowedWhenLocked)
            assertTrue(spec.id + ": описание", tool.describe(Args.EMPTY).isNotBlank())
        }
        assertEquals(
            setOf(
                "system.reboot",
                "system.kill_background",
                "usage.app_time",
                "media.play_search",
                "media.identify",
                "media.playlist_add",
                "camera.record",
                "route.place",
                "traffic.show",
                "places.nearby",
                "photos.search_content",
                "learning.train",
                "learning.dictionary",
            ),
            rows.map { it.first.spec.id }.toSet(),
        )
    }
}
