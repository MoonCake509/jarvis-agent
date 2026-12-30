package net.jarvis.agent.tools.system

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.FixedClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId

private fun argsOf(vararg pairs: Pair<String, ArgValue>): Args = Args.of(*pairs)
private fun flag(value: Boolean): ArgValue = ArgValue.Flag(value)
private fun text(value: String): ArgValue = ArgValue.Text(value)
private fun number(value: Long): ArgValue = ArgValue.Number(value)

private class FakeToggles(
    private val state: MutableMap<SystemToggle, Boolean> = mutableMapOf(),
    var result: SystemResult = SystemResult.Applied,
    var unknownState: Boolean = false,
) : SystemTogglePort {
    val calls = mutableListOf<Pair<SystemToggle, Boolean>>()

    override fun isEnabled(toggle: SystemToggle): Boolean? = if (unknownState) null else state[toggle]

    override fun setEnabled(toggle: SystemToggle, on: Boolean): SystemResult {
        calls += toggle to on
        if (result is SystemResult.Applied) state[toggle] = on
        return result
    }
}

private class FakeDnd(
    var enabled: Boolean? = false,
    var result: SystemResult = SystemResult.Applied,
) : DndController {
    var minutes = -1L

    override fun isEnabled(): Boolean? = enabled

    override fun setEnabled(on: Boolean, minutes: Long): SystemResult {
        this.minutes = minutes
        if (result is SystemResult.Applied) enabled = on
        return result
    }
}

private class FakeInfo(
    var memory: MemoryStatus? = MemoryStatus(
        freeRamBytes = 2_147_483_648L,
        totalRamBytes = 8_589_934_592L,
        freeStorageBytes = 16_106_127_360L,
        totalStorageBytes = 137_438_953_472L,
    ),
    var version: String = "15 (API 35)",
) : DeviceInfoReader {
    override fun memory(): MemoryStatus? = memory
    override fun androidVersion(): String = version
}

private class FakeSettings(var result: LaunchResult = LaunchResult.Opened) : SettingsLauncher {
    val opened = mutableListOf<String>()
    override fun open(screen: String): LaunchResult {
        opened += screen
        return result
    }
}

private class FakeApps(var result: LaunchResult = LaunchResult.Opened) : AppLauncher {
    val opened = mutableListOf<String>()
    override fun open(target: String): LaunchResult {
        opened += target
        return result
    }
}

private class FakeContactEditor(
    var addResult: ContactEditResult = ContactEditResult.Done("Елена"),
    var deleteResult: ContactEditResult = ContactEditResult.Done("Елена"),
) : ContactEditor {
    val added = mutableListOf<Pair<String, String>>()
    val deleted = mutableListOf<String>()

    override suspend fun add(name: String, number: String): ContactEditResult {
        added += name to number
        return addResult
    }

    override suspend fun delete(nameKey: String): ContactEditResult {
        deleted += nameKey
        return deleteResult
    }
}

private class FakeNotificationCenter(
    var isAvailable: Boolean = true,
    val items: MutableList<NotificationItem> = mutableListOf(),
) : NotificationCenter {
    override fun available(): Boolean = isAvailable

    override fun messages(limit: Int, sinceMillis: Long): List<NotificationItem> =
        items.filter { it.postedAtMillis >= sinceMillis }
            .sortedByDescending { it.postedAtMillis }
            .take(limit)
}

private class FakeMedia(
    var result: MediaResult = MediaResult.Applied,
    var track: String? = "Yesterday — The Beatles",
) : MediaController {
    val calls = mutableListOf<String>()

    override fun play(): MediaResult {
        calls += "play"
        return result
    }

    override fun pause(): MediaResult {
        calls += "pause"
        return result
    }

    override fun next(): MediaResult {
        calls += "next"
        return result
    }

    override fun previous(): MediaResult {
        calls += "previous"
        return result
    }

    override fun nowPlaying(): String? = track
}

private class FakeCamera(var result: CameraResult) : CameraPort {
    var selfie = false

    override suspend fun shoot(selfie: Boolean): CameraResult {
        this.selfie = selfie
        return result
    }
}

private class FakeGallery(
    var isAvailable: Boolean = true,
    private val photos: List<PhotoItem> = emptyList(),
) : PhotoGallery {
    override fun available(): Boolean = isAvailable
    override fun recent(limit: Int): List<PhotoItem> = photos.take(limit)
}

private class FakeLocation(var result: LocationResult) : LocationProvider {
    override suspend fun current(): LocationResult = result
}

private class FakeNavigator(var result: LaunchResult) : Navigator {
    override fun routeHome(): LaunchResult = result
}

private class FakeWeather(var result: WeatherResult) : WeatherService {
    var city: String? = null
    var dayOffset = -1

    override suspend fun forecast(city: String?, dayOffset: Int): WeatherResult {
        this.city = city
        this.dayOffset = dayOffset
        return result
    }
}

private class FakeWorldClock(var found: CityTime? = CityTime("Лондон", "Europe/London")) : WorldClock {
    override fun lookup(city: String): CityTime? = found
}

private class FakeCalendar : CalendarProvider {
    val events = mutableListOf<CalendarEvent>()
    var noPermission = false
    var failure: String? = null
    private var nextId = 1L

    override suspend fun events(fromMillis: Long, toMillis: Long): CalendarResult {
        if (noPermission) return CalendarResult.NoPermission
        failure?.let { return CalendarResult.Failed(it) }
        return CalendarResult.Events(events.filter { it.startMillis < toMillis && it.endMillis > fromMillis })
    }

    override suspend fun create(title: String, startMillis: Long, endMillis: Long): CalendarResult {
        if (noPermission) return CalendarResult.NoPermission
        failure?.let { return CalendarResult.Failed(it) }
        val event = CalendarEvent(nextId++, title, startMillis, endMillis)
        events += event
        return CalendarResult.Created(event)
    }

    override suspend fun move(selector: String, startMillis: Long, endMillis: Long): CalendarResult {
        if (noPermission) return CalendarResult.NoPermission
        val matches = events.filter { it.title.contains(selector, ignoreCase = true) }
        return when {
            matches.isEmpty() -> CalendarResult.NotFound
            matches.size > 1 -> CalendarResult.Ambiguous(matches.map { it.title })
            else -> {
                val updated = matches[0].copy(startMillis = startMillis, endMillis = endMillis)
                events[events.indexOf(matches[0])] = updated
                CalendarResult.Updated(updated)
            }
        }
    }

    override suspend fun cancel(selector: String): CalendarResult {
        if (noPermission) return CalendarResult.NoPermission
        val matches = events.filter { it.title.contains(selector, ignoreCase = true) }
        return when {
            matches.isEmpty() -> CalendarResult.NotFound
            matches.size > 1 -> CalendarResult.Ambiguous(matches.map { it.title })
            else -> {
                events.remove(matches[0])
                CalendarResult.Deleted(matches[0].title, matches[0].startMillis)
            }
        }
    }
}

private class FakePermissions(private val states: List<PermissionState>) : PermissionInspector {
    override fun runtime(): List<PermissionState> = states
}

private fun message(key: String, sender: String, body: String, at: Long): NotificationItem =
    NotificationItem(key, "com.whatsapp", sender, body, at)

/** Инструменты системы блока 2: переключатели, режимы, связь, медиа, навигация, информация, календарь. */
class Stage1bSystemToolsTest {

    private val now = LocalDateTime.of(2026, 12, 30, 9, 0)
    private val nowMillis = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val hour = 3_600_000L

    // --- переключатели ---

    @Test
    fun toggleTurnsOnAndVerifiesByState() {
        runBlocking {
            val port = FakeToggles()
            val tool = ToggleTool(port, SystemToggle.BLUETOOTH)
            val args = argsOf("on" to flag(true))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals("Bluetooth включён.", result.message)
            assertEquals(listOf(SystemToggle.BLUETOOTH to true), port.calls)
            assertTrue(tool.verify(args))
            assertEquals("bluetooth.set", result.inverse?.toolId)
            assertEquals(1, tool.spec.level(Args.EMPTY, DeviceState()))
        }
    }

    @Test
    fun toggleUsesFeminineWording() {
        runBlocking {
            val tool = ToggleTool(FakeToggles(), SystemToggle.LOCATION)

            val result = tool.execute(argsOf("on" to flag(true)), "u1")

            assertEquals("Геолокация включена.", result.message)
            assertEquals("выключить геолокацию", tool.describe(argsOf("on" to flag(false))))
        }
    }

    @Test
    fun toggleAlreadyInStateDoesNotCallSystem() {
        runBlocking {
            val port = FakeToggles(mutableMapOf(SystemToggle.NFC to true))
            val tool = ToggleTool(port, SystemToggle.NFC)

            val result = tool.execute(argsOf("on" to flag(true)), "u1")

            assertTrue(result.ok)
            assertEquals("NFC уже включён.", result.message)
            assertTrue(port.calls.isEmpty())
        }
    }

    @Test
    fun toggleWithoutShizukuOpensSettingsAndSaysSo() {
        runBlocking {
            val port = FakeToggles(result = SystemResult.Manual("Shizuku не выдал права"))
            val tool = ToggleTool(port, SystemToggle.AIRPLANE)

            val result = tool.execute(argsOf("on" to flag(true)), "u1")

            assertFalse(result.ok)
            assertEquals("manual", result.failure)
            assertTrue(result.message.contains("Shizuku не выдал права"))
            assertFalse(tool.verify(argsOf("on" to flag(true))))
        }
    }

    @Test
    fun toggleNeedsPermissionIsReported() {
        runBlocking {
            val port = FakeToggles(result = SystemResult.NeedsPermission("android.permission.BLUETOOTH_CONNECT"))
            val tool = ToggleTool(port, SystemToggle.BLUETOOTH)

            val result = tool.execute(argsOf("on" to flag(true)), "u1")

            assertFalse(result.ok)
            assertEquals("permission:android.permission.BLUETOOTH_CONNECT", result.failure)
        }
    }

    @Test
    fun toggleVerifyFailsWhenStateIsUnknown() {
        runBlocking {
            val port = FakeToggles(unknownState = true)
            val tool = ToggleTool(port, SystemToggle.DARK_THEME)

            val result = tool.execute(argsOf("on" to flag(true)), "u1")

            assertTrue(result.ok)
            assertFalse(tool.verify(argsOf("on" to flag(true))))
        }
    }

    @Test
    fun toggleWithoutFlagFails() {
        runBlocking {
            val result = ToggleTool(FakeToggles(), SystemToggle.BATTERY_SAVER).execute(Args.EMPTY, "u1")

            assertFalse(result.ok)
            assertEquals("no_flag", result.failure)
        }
    }

    @Test
    fun allSevenTogglesHaveOwnIds() {
        val ids = SystemToggle.values().map { it.id + ".set" }

        assertEquals(7, ids.size)
        listOf(
            "bluetooth.set", "airplane.set", "hotspot.set", "nfc.set",
            "location.set", "battery_saver.set", "dark_theme.set",
        ).forEach { assertTrue(it, ids.contains(it)) }
    }

    // --- режим «не беспокоить» ---

    @Test
    fun dndOnForAnHourSchedulesOff() {
        runBlocking {
            val controller = FakeDnd()
            val tool = DndTool(controller)
            val args = argsOf("on" to flag(true), "minutes" to number(60L))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals(60L, controller.minutes)
            assertTrue(result.message.contains("на 60 минут"))
            assertTrue(tool.verify(args))
            assertEquals("dnd.set", result.inverse?.toolId)
        }
    }

    @Test
    fun dndOffAndAlreadyOn() {
        runBlocking {
            val controller = FakeDnd(enabled = true)
            val tool = DndTool(controller)

            val already = tool.execute(argsOf("on" to flag(true)), "u1")
            assertTrue(already.message.contains("уже включён"))

            val off = tool.execute(argsOf("on" to flag(false)), "u1")
            assertTrue(off.ok)
            assertEquals("Режим «не беспокоить» выключен.", off.message)
            assertEquals(0L, controller.minutes)
            assertTrue(tool.verify(argsOf("on" to flag(false))))
        }
    }

    @Test
    fun dndWithoutAccessAsksForIt() {
        runBlocking {
            val controller = FakeDnd(result = SystemResult.NeedsPermission("android.permission.ACCESS_NOTIFICATION_POLICY"))
            val tool = DndTool(controller)

            val result = tool.execute(argsOf("on" to flag(true)), "u1")

            assertFalse(result.ok)
            assertEquals("permission:android.permission.ACCESS_NOTIFICATION_POLICY", result.failure)
            assertTrue(result.message.contains("не беспокоить"))
        }
    }

    @Test
    fun dndDescribeMentionsDuration() {
        val tool = DndTool(FakeDnd())

        assertEquals(
            "включить режим «не беспокоить» на 60 минут",
            tool.describe(argsOf("on" to flag(true), "minutes" to number(60L))),
        )
        assertEquals("выключить режим «не беспокоить»", tool.describe(argsOf("on" to flag(false))))
    }

    // --- память, версия, разрешения ---

    @Test
    fun memoryStatusReportsRamAndStorage() {
        runBlocking {
            val tool = MemoryStatusTool(FakeInfo())

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("Свободно памяти 2,0 ГБ из 8,0 ГБ"))
            assertTrue(result.message.contains("хранилища — 15,0 ГБ из 128,0 ГБ"))
            assertEquals(0, tool.spec.level(Args.EMPTY, DeviceState()))
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun memoryStatusUnavailableFails() {
        runBlocking {
            val tool = MemoryStatusTool(FakeInfo(memory = null))

            val result = tool.execute(Args.EMPTY, "u1")

            assertFalse(result.ok)
            assertEquals("unavailable", result.failure)
        }
    }

    @Test
    fun androidVersionIsReported() {
        runBlocking {
            val tool = AndroidVersionTool(FakeInfo())

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertEquals("Android 15 (API 35).", result.message)
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun androidVersionBlankFails() {
        runBlocking {
            val result = AndroidVersionTool(FakeInfo(version = "")).execute(Args.EMPTY, "u1")

            assertFalse(result.ok)
            assertEquals("unavailable", result.failure)
        }
    }

    @Test
    fun permissionsShowCountsGrantedAndMissing() {
        runBlocking {
            val tool = PermissionsTool(
                FakePermissions(
                    listOf(
                        PermissionState("микрофон", true),
                        PermissionState("контакты", false),
                    ),
                ),
            )

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("Выдано разрешений: 1 из 2"))
            assertTrue(result.message.contains("Есть: микрофон"))
            assertTrue(result.message.contains("Нет: контакты"))
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun permissionsShowUnavailableFails() {
        runBlocking {
            val result = PermissionsTool(FakePermissions(emptyList())).execute(Args.EMPTY, "u1")

            assertFalse(result.ok)
            assertEquals("unavailable", result.failure)
        }
    }

    // --- настройки и приложения ---

    @Test
    fun settingsOpensRequestedScreen() {
        runBlocking {
            val launcher = FakeSettings()
            val tool = SettingsOpenTool(launcher)
            val args = argsOf("screen" to text(SettingsScreens.DISPLAY))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals(listOf(SettingsScreens.DISPLAY), launcher.opened)
            assertTrue(result.message.contains("экран"))
            assertTrue(tool.verify(args))
            assertFalse(tool.verify(argsOf("screen" to text(SettingsScreens.WIFI))))
        }
    }

    @Test
    fun settingsDefaultsToMainAndNeedsOpenedScreenToVerify() {
        runBlocking {
            val tool = SettingsOpenTool(FakeSettings())

            assertFalse(tool.verify(Args.EMPTY))

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun settingsUnknownScreenClarifies() {
        runBlocking {
            val tool = SettingsOpenTool(FakeSettings())

            assertNotNull(tool.clarify(argsOf("screen" to text("космос"))))
            assertNull(tool.clarify(argsOf("screen" to text(SettingsScreens.SOUND))))
            assertNull(tool.clarify(Args.EMPTY))
        }
    }

    @Test
    fun settingsForHeadphonesExplainsWhatToDo() {
        runBlocking {
            val tool = SettingsOpenTool(FakeSettings())
            val args = argsOf("screen" to text(SettingsScreens.BLUETOOTH), "purpose" to text("headphones"))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("наушники"))
        }
    }

    @Test
    fun settingsManualAndFailedAreReported() {
        runBlocking {
            val manual = SettingsOpenTool(FakeSettings(LaunchResult.Manual("экрана нет"))).execute(Args.EMPTY, "u1")
            val failed = SettingsOpenTool(FakeSettings(LaunchResult.Failed("нет активности"))).execute(Args.EMPTY, "u1")

            assertFalse(manual.ok)
            assertEquals("manual", manual.failure)
            assertFalse(failed.ok)
            assertEquals("failed", failed.failure)
        }
    }

    @Test
    fun appOpensTargetAndVerifies() {
        runBlocking {
            val launcher = FakeApps()
            val tool = AppOpenTool(launcher)
            val args = argsOf("target" to text(AppTargets.CAMERA))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals(listOf(AppTargets.CAMERA), launcher.opened)
            assertEquals("Открыл: camera.", result.message)
            assertTrue(tool.verify(args))
        }
    }

    @Test
    fun appNotFoundIsReportedHonestly() {
        runBlocking {
            val tool = AppOpenTool(FakeApps(LaunchResult.Manual("приложение не найдено")))

            val result = tool.execute(argsOf("target" to text("СуперБанк")), "u1")

            assertFalse(result.ok)
            assertEquals("not_found", result.failure)
            assertTrue(result.message.contains("Не нашёл приложение"))
        }
    }

    @Test
    fun appWithoutTargetFails() {
        runBlocking {
            val result = AppOpenTool(FakeApps()).execute(argsOf("target" to text("  ")), "u1")

            assertFalse(result.ok)
            assertEquals("no_target", result.failure)
        }
    }

    // --- контакты ---

    @Test
    fun contactShowListsNumbers() {
        runBlocking {
            val contacts = FakeContacts(ContactLookup.Found(listOf(Contact("Елена", "+79990001122", "елен"))))
            val tool = ContactShowTool(contacts)

            val result = tool.execute(argsOf("name" to text("Елена"), "nameKey" to text("елен")), "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("Елена +79990001122"))
            assertEquals("1", result.data["count"])
        }
    }

    @Test
    fun contactShowEmptyAndNoPermission() {
        runBlocking {
            val empty = ContactShowTool(FakeContacts(ContactLookup.Found(emptyList())))
                .execute(argsOf("name" to text("Елена"), "nameKey" to text("елен")), "u1")
            val denied = ContactShowTool(FakeContacts(ContactLookup.NoPermission))
                .execute(argsOf("name" to text("Елена"), "nameKey" to text("елен")), "u1")

            assertTrue(empty.ok)
            assertTrue(empty.message.contains("не нашёл"))
            assertFalse(denied.ok)
            assertEquals("permission:contacts", denied.failure)
        }
    }

    @Test
    fun contactAddCreatesAndVerifiesByDirectory() {
        runBlocking {
            val editor = FakeContactEditor()
            val contacts = FakeContacts(ContactLookup.Found(listOf(Contact("Елена", "+79990001122", "елен"))))
            val tool = ContactAddTool(editor, contacts)
            val args = argsOf("name" to text("Елена"), "number" to text("+79990001122"), "nameKey" to text("елен"))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals(listOf("Елена" to "+79990001122"), editor.added)
            assertTrue(tool.verify(args))
            assertEquals("contact.delete", tool.spec.inverse)
        }
    }

    @Test
    fun contactAddWithoutPermissionFails() {
        runBlocking {
            val editor = FakeContactEditor(addResult = ContactEditResult.NoPermission)
            val tool = ContactAddTool(editor, FakeContacts())

            val result = tool.execute(argsOf("name" to text("Елена"), "number" to text("+79990001122")), "u1")

            assertFalse(result.ok)
            assertEquals("permission:contacts", result.failure)
        }
    }

    @Test
    fun contactAddWithoutArgumentsFails() {
        runBlocking {
            val result = ContactAddTool(FakeContactEditor(), FakeContacts()).execute(Args.EMPTY, "u1")

            assertFalse(result.ok)
            assertEquals("no_args", result.failure)
        }
    }

    @Test
    fun contactDeleteIsLevelThreeAndVerifiesGone() {
        runBlocking {
            val editor = FakeContactEditor()
            val contacts = FakeContacts(ContactLookup.Found(emptyList()))
            val tool = ContactDeleteTool(editor, contacts)
            val args = argsOf("name" to text("Елена"), "nameKey" to text("елен"))

            assertEquals(3, tool.spec.level(args, DeviceState()))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals(listOf("елен"), editor.deleted)
            assertTrue(tool.verify(args))
        }
    }

    @Test
    fun contactDeleteNotFoundAndAmbiguous() {
        runBlocking {
            val args = argsOf("name" to text("Елена"), "nameKey" to text("елен"))
            val missing = ContactDeleteTool(
                FakeContactEditor(deleteResult = ContactEditResult.NotFound("Елена")),
                FakeContacts(),
            ).execute(args, "u1")
            val ambiguous = ContactDeleteTool(
                FakeContactEditor(deleteResult = ContactEditResult.Ambiguous(listOf("Елена", "Елена П."))),
                FakeContacts(),
            ).execute(args, "u1")

            assertFalse(missing.ok)
            assertEquals("not_found", missing.failure)
            assertFalse(ambiguous.ok)
            assertEquals("ambiguous", ambiguous.failure)
        }
    }

    // --- уведомления ---

    @Test
    fun notificationReadNeedsListener() {
        runBlocking {
            val tool = NotificationReadTool(FakeNotificationCenter(isAvailable = false))

            val result = tool.execute(Args.EMPTY, "u1")

            assertFalse(result.ok)
            assertEquals("listener_unavailable", result.failure)
            assertFalse(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun notificationReadEmptySaysSo() {
        runBlocking {
            val tool = NotificationReadTool(FakeNotificationCenter())

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertEquals("Новых сообщений нет.", result.message)
        }
    }

    @Test
    fun notificationReadListsMessages() {
        runBlocking {
            val center = FakeNotificationCenter(
                items = mutableListOf(
                    message("k1", "Мама", "привет", nowMillis - 60_000L),
                    message("k2", "Олег", "ты где", nowMillis),
                ),
            )
            val tool = NotificationReadTool(center)

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("Сообщений 2"))
            assertTrue(result.message.contains("Олег: ты где"))
            assertTrue(result.message.contains("Мама: привет"))
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun notificationReadTodayFiltersOldMessages() {
        runBlocking {
            val center = FakeNotificationCenter(
                items = mutableListOf(
                    message("k1", "Мама", "вчерашнее", nowMillis - 48 * hour),
                    message("k2", "Олег", "сегодняшнее", nowMillis - hour),
                ),
            )
            val tool = NotificationReadTool(center, FixedClock(nowMillis))

            val result = tool.execute(argsOf("today" to flag(true)), "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("Сообщений 1"))
            assertTrue(result.message.contains("сегодняшнее"))
            assertFalse(result.message.contains("вчерашнее"))
        }
    }

    @Test
    fun notificationReadSendersListsDistinctWriters() {
        runBlocking {
            val center = FakeNotificationCenter(
                items = mutableListOf(
                    message("k1", "Мама", "привет", nowMillis - hour),
                    message("k2", "Мама", "ещё", nowMillis - hour / 2),
                    message("k3", "Олег", "ты где", nowMillis),
                ),
            )
            val tool = NotificationReadTool(center, FixedClock(nowMillis))

            val result = tool.execute(argsOf("senders" to flag(true)), "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("Сегодня писали: Олег, Мама."))
            assertEquals("2", result.data["count"])
        }
    }

    @Test
    fun notificationReadRespectsLimit() {
        runBlocking {
            val center = FakeNotificationCenter(
                items = mutableListOf(
                    message("k1", "А", "1", nowMillis),
                    message("k2", "Б", "2", nowMillis - 1_000L),
                    message("k3", "В", "3", nowMillis - 2_000L),
                ),
            )
            val tool = NotificationReadTool(center)

            val result = tool.execute(argsOf("limit" to number(1L)), "u1")

            assertTrue(result.message.contains("Сообщений 1"))
        }
    }

    // --- музыка ---

    @Test
    fun mediaTransportKeysAreApplied() {
        runBlocking {
            val media = FakeMedia()
            val actions = listOf(MediaAction.PLAY, MediaAction.PAUSE, MediaAction.NEXT, MediaAction.PREVIOUS)

            for (action in actions) {
                val tool = MediaTool(media, action)
                val result = tool.execute(Args.EMPTY, "u-" + action.id)

                assertTrue(result.ok)
                assertEquals(action.done, result.message)
                assertTrue(tool.verify(Args.EMPTY))
                assertEquals(1, tool.spec.level(Args.EMPTY, DeviceState()))
            }
            assertEquals(listOf("play", "pause", "next", "previous"), media.calls)
        }
    }

    @Test
    fun mediaNothingPlayingAndFailure() {
        runBlocking {
            val nothing = MediaTool(FakeMedia(result = MediaResult.NothingPlaying), MediaAction.PLAY)
                .execute(Args.EMPTY, "u1")
            val failed = MediaTool(FakeMedia(result = MediaResult.Failed("нет сеанса")), MediaAction.PLAY)
                .execute(Args.EMPTY, "u2")

            assertTrue(nothing.ok)
            assertEquals("Сейчас ничего не играет.", nothing.message)
            assertFalse(failed.ok)
            assertEquals("failed", failed.failure)
        }
    }

    @Test
    fun mediaNowPlayingIsReadOnly() {
        runBlocking {
            val playing = MediaTool(FakeMedia(), MediaAction.NOW_PLAYING).execute(Args.EMPTY, "u1")
            val silent = MediaTool(FakeMedia(track = null), MediaAction.NOW_PLAYING).execute(Args.EMPTY, "u2")

            assertTrue(playing.ok)
            assertTrue(playing.message.contains("Yesterday — The Beatles"))
            assertTrue(silent.ok)
            assertEquals("Сейчас ничего не играет.", silent.message)
            assertEquals(0, MediaTool(FakeMedia(), MediaAction.NOW_PLAYING).spec.level(Args.EMPTY, DeviceState()))
        }
    }

    @Test
    fun mediaVerifyNeedsAppliedKey() {
        runBlocking {
            val tool = MediaTool(FakeMedia(), MediaAction.NEXT)

            assertFalse(tool.verify(Args.EMPTY))
            tool.execute(Args.EMPTY, "u1")
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    // --- камера и фото ---

    @Test
    fun cameraShootsAndVerifiesByFile() {
        runBlocking {
            val file: File = Files.createTempFile("jarvis-photo", ".jpg").toFile()
            file.writeBytes(ByteArray(2048))
            try {
                val tool = CameraPhotoTool(FakeCamera(CameraResult.Shot(file.absolutePath, file.length())))

                val result = tool.execute(Args.EMPTY, "u1")

                assertTrue(result.ok)
                assertEquals("Фото сделано.", result.message)
                assertTrue(tool.verify(Args.EMPTY))

                file.delete()
                assertFalse(tool.verify(Args.EMPTY))
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun cameraSelfiePassesFlag() {
        runBlocking {
            val camera = FakeCamera(CameraResult.Failed("камера недоступна"))
            val tool = CameraPhotoTool(camera)

            val result = tool.execute(argsOf("selfie" to flag(true)), "u1")

            assertTrue(camera.selfie)
            assertEquals("сделать селфи", tool.describe(argsOf("selfie" to flag(true))))
            assertFalse(result.ok)
            assertEquals("failed", result.failure)
        }
    }

    @Test
    fun cameraNeedsPermission() {
        runBlocking {
            val tool = CameraPhotoTool(FakeCamera(CameraResult.NeedsPermission("android.permission.CAMERA")))

            val result = tool.execute(Args.EMPTY, "u1")

            assertFalse(result.ok)
            assertEquals("permission:android.permission.CAMERA", result.failure)
        }
    }

    @Test
    fun photosLastListsNames() {
        runBlocking {
            val gallery = FakeGallery(
                photos = listOf(
                    PhotoItem("IMG_1.jpg", nowMillis),
                    PhotoItem("IMG_2.jpg", nowMillis - hour),
                ),
            )
            val tool = PhotosLastTool(gallery)

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("IMG_1.jpg"))
            assertEquals("2", result.data["count"])
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun photosLastUnavailableAndEmpty() {
        runBlocking {
            val denied = PhotosLastTool(FakeGallery(isAvailable = false)).execute(Args.EMPTY, "u1")
            val empty = PhotosLastTool(FakeGallery()).execute(Args.EMPTY, "u2")

            assertFalse(denied.ok)
            assertEquals("permission:photos", denied.failure)
            assertTrue(empty.ok)
            assertEquals("Фотографий не нашёл.", empty.message)
        }
    }

    // --- навигация ---

    @Test
    fun locationReportsCoordinates() {
        runBlocking {
            val tool = LocationTool(FakeLocation(LocationResult.Fix(LocationFix(55.75579, 37.61763, 12.4f))))

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("широта"))
            assertTrue(result.message.contains("точность 12 метров"))
            assertEquals("55.75579", result.data["latitude"])
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun locationProblemsAreReported() {
        runBlocking {
            val denied = LocationTool(FakeLocation(LocationResult.NoPermission)).execute(Args.EMPTY, "u1")
            val unavailable = LocationTool(FakeLocation(LocationResult.Unavailable)).execute(Args.EMPTY, "u2")
            val failed = LocationTool(FakeLocation(LocationResult.Failed("нет провайдера"))).execute(Args.EMPTY, "u3")

            assertEquals("permission:location", denied.failure)
            assertEquals("unavailable", unavailable.failure)
            assertEquals("failed", failed.failure)
            assertFalse(LocationTool(FakeLocation(LocationResult.Unavailable)).verify(Args.EMPTY))
        }
    }

    @Test
    fun routeHomeOpensNavigator() {
        runBlocking {
            val tool = RouteHomeTool(FakeNavigator(LaunchResult.Opened))

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun routeHomeWithoutAddressSaysSoHonestly() {
        runBlocking {
            val tool = RouteHomeTool(FakeNavigator(LaunchResult.Manual("адрес дома не задан")))

            val result = tool.execute(Args.EMPTY, "u1")

            assertFalse(result.ok)
            assertEquals("manual", result.failure)
            assertTrue(result.message.contains("адрес дома"))
            assertFalse(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun routeHomeFailureIsReported() {
        runBlocking {
            val result = RouteHomeTool(FakeNavigator(LaunchResult.Failed("нет карт"))).execute(Args.EMPTY, "u1")

            assertFalse(result.ok)
            assertEquals("failed", result.failure)
        }
    }

    // --- погода и время ---

    private fun day(
        code: Int = 61,
        max: Double = 5.4,
        min: Double = -1.2,
        mm: Double = 3.2,
        wind: Double = 12.0,
    ): WeatherDay = WeatherDay(max, min, mm, wind, code)

    @Test
    fun weatherTodayDescribesForecast() {
        runBlocking {
            val service = FakeWeather(WeatherResult.Forecast("Москва", day(code = 0)))
            val tool = WeatherTool(service)

            val result = tool.execute(Args.EMPTY, "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("Погода в городе Москва сегодня: ясно"))
            assertTrue(result.message.contains("днём 5 градусов"))
            assertTrue(result.message.contains("ночью -1"))
            assertTrue(result.message.contains("ветер 12 км/ч"))
            assertTrue(tool.verify(Args.EMPTY))
        }
    }

    @Test
    fun weatherRainQuestionIsAnswered() {
        runBlocking {
            val rain = WeatherTool(FakeWeather(WeatherResult.Forecast("Москва", day())))
                .execute(argsOf("rain" to flag(true)), "u1")
            val dry = WeatherTool(FakeWeather(WeatherResult.Forecast("Москва", day(mm = 0.0))))
                .execute(argsOf("rain" to flag(true)), "u2")

            assertTrue(rain.message.contains("дождь будет"))
            assertTrue(dry.message.contains("дождя не будет"))
        }
    }

    @Test
    fun weatherPassesCityAndDayOffset() {
        runBlocking {
            val service = FakeWeather(WeatherResult.Forecast("Санкт-Петербург", day()))
            val tool = WeatherTool(service)
            val args = argsOf("city" to text("Санкт-Петербург"), "dayOffset" to number(1L))

            val result = tool.execute(args, "u1")

            assertEquals("Санкт-Петербург", service.city)
            assertEquals(1, service.dayOffset)
            assertTrue(result.message.contains("завтра"))
            assertTrue(tool.describe(args).contains("Санкт-Петербург"))
        }
    }

    @Test
    fun weatherProblemsAreReported() {
        runBlocking {
            val unknown = WeatherTool(FakeWeather(WeatherResult.UnknownCity("Нск"))).execute(Args.EMPTY, "u1")
            val noLocation = WeatherTool(FakeWeather(WeatherResult.NoLocation)).execute(Args.EMPTY, "u2")
            val offline = WeatherTool(FakeWeather(WeatherResult.Offline)).execute(Args.EMPTY, "u3")
            val failed = WeatherTool(FakeWeather(WeatherResult.Failed("сервис не ответил"))).execute(Args.EMPTY, "u4")

            assertEquals("unknown_city", unknown.failure)
            assertEquals("no_location", noLocation.failure)
            assertEquals("offline", offline.failure)
            assertEquals("failed", failed.failure)
            assertFalse(WeatherTool(FakeWeather(WeatherResult.Offline)).spec.offline)
        }
    }

    @Test
    fun weatherCodesAreTranslated() {
        assertEquals("ясно", WeatherCodes.title(0))
        assertEquals("пасмурно", WeatherCodes.title(3))
        assertEquals("дождь", WeatherCodes.title(61))
        assertEquals("снег", WeatherCodes.title(75))
        assertEquals("гроза", WeatherCodes.title(95))
        assertEquals("погода не описана", WeatherCodes.title(999))
    }

    @Test
    fun worldClockShowsCityTime() {
        runBlocking {
            val tool = WorldClockTool(FakeWorldClock())

            val result = tool.execute(argsOf("city" to text("Лондон")), "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("В городе Лондон сейчас"))
            assertEquals("Europe/London", result.data["zone"])
            assertTrue(Regex("\\d\\d:\\d\\d").containsMatchIn(result.data["time"] ?: ""))
            assertTrue(tool.verify(argsOf("city" to text("Лондон"))))
        }
    }

    @Test
    fun worldClockUnknownCityAndZone() {
        runBlocking {
            val unknown = WorldClockTool(FakeWorldClock(found = null)).execute(argsOf("city" to text("Нск")), "u1")
            val zone = WorldClockTool(FakeWorldClock(CityTime("Нигде", "Нет/Зоны")))
                .execute(argsOf("city" to text("Нигде")), "u2")
            val noCity = WorldClockTool(FakeWorldClock()).execute(Args.EMPTY, "u3")

            assertEquals("unknown_city", unknown.failure)
            assertEquals("unknown_zone", zone.failure)
            assertEquals("no_city", noCity.failure)
        }
    }

    // --- календарь ---

    @Test
    fun calendarQueryListsEvents() {
        runBlocking {
            val calendar = FakeCalendar()
            calendar.events += CalendarEvent(1L, "Созвон", nowMillis + hour, nowMillis + 2 * hour)
            val tool = CalendarQueryTool(calendar)

            val result = tool.execute(
                argsOf("fromMillis" to number(nowMillis), "toMillis" to number(nowMillis + 24 * hour)),
                "u1",
            )

            assertTrue(result.ok)
            assertTrue(result.message.contains("Встреч 1"))
            assertTrue(result.message.contains("Созвон"))
            assertEquals(0, tool.spec.level(Args.EMPTY, DeviceState()))
        }
    }

    @Test
    fun calendarQueryEmptyAndFree() {
        runBlocking {
            val tool = CalendarQueryTool(FakeCalendar())
            val range = argsOf("fromMillis" to number(nowMillis), "toMillis" to number(nowMillis + hour))

            val empty = tool.execute(range, "u1")
            val free = tool.execute(argsOf("fromMillis" to number(nowMillis), "toMillis" to number(nowMillis + hour), "free" to flag(true)), "u2")

            assertEquals("На это время встреч нет.", empty.message)
            assertTrue(free.message.contains("Свободен"))
        }
    }

    @Test
    fun calendarQueryBusyForFreeQuestion() {
        runBlocking {
            val calendar = FakeCalendar()
            calendar.events += CalendarEvent(1L, "Созвон", nowMillis + hour, nowMillis + 2 * hour)
            val tool = CalendarQueryTool(calendar)

            val result = tool.execute(
                argsOf(
                    "fromMillis" to number(nowMillis + hour),
                    "toMillis" to number(nowMillis + 2 * hour),
                    "free" to flag(true),
                ),
                "u1",
            )

            assertTrue(result.ok)
            assertTrue(result.message.contains("Нет, на это время встреч 1"))
        }
    }

    @Test
    fun calendarQueryWithoutPermissionFails() {
        runBlocking {
            val calendar = FakeCalendar()
            calendar.noPermission = true
            val tool = CalendarQueryTool(calendar)

            val result = tool.execute(argsOf("fromMillis" to number(nowMillis), "toMillis" to number(nowMillis + hour)), "u1")

            assertFalse(result.ok)
            assertEquals("permission:calendar", result.failure)
        }
    }

    @Test
    fun calendarAddCreatesAndVerifies() {
        runBlocking {
            val calendar = FakeCalendar()
            val tool = CalendarAddTool(calendar)
            val args = argsOf("title" to text("Встреча"), "startMillis" to number(nowMillis + hour))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("Встреча добавлена: Встреча"))
            assertEquals(1, calendar.events.size)
            assertTrue(tool.verify(args))
            assertEquals("calendar.cancel", result.inverse?.toolId)
        }
    }

    @Test
    fun calendarAddProblems() {
        runBlocking {
            val denied = FakeCalendar()
            denied.noPermission = true
            val noPermission = CalendarAddTool(denied)
                .execute(argsOf("title" to text("Встреча"), "startMillis" to number(nowMillis)), "u1")
            val noArgs = CalendarAddTool(FakeCalendar()).execute(Args.EMPTY, "u2")

            assertEquals("permission:calendar", noPermission.failure)
            assertEquals("no_args", noArgs.failure)
        }
    }

    @Test
    fun calendarMoveIsLevelThreeAndVerifies() {
        runBlocking {
            val calendar = FakeCalendar()
            calendar.events += CalendarEvent(1L, "Созвон с Гордоном", nowMillis + hour, nowMillis + 2 * hour)
            val tool = CalendarMoveTool(calendar)
            val args = argsOf("selector" to text("гордон"), "startMillis" to number(nowMillis + 5 * hour))

            assertEquals(3, tool.spec.level(args, DeviceState()))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("Созвон с Гордоном"))
            assertTrue(tool.verify(args))
        }
    }

    @Test
    fun calendarMoveNotFoundAndAmbiguous() {
        runBlocking {
            val calendar = FakeCalendar()
            calendar.events += CalendarEvent(1L, "Созвон", nowMillis + hour, nowMillis + 2 * hour)
            calendar.events += CalendarEvent(2L, "Созвон с командой", nowMillis + 3 * hour, nowMillis + 4 * hour)
            val tool = CalendarMoveTool(calendar)

            val ambiguous = tool.execute(argsOf("selector" to text("созвон"), "startMillis" to number(nowMillis + 5 * hour)), "u1")
            val missing = tool.execute(argsOf("selector" to text("отпуск"), "startMillis" to number(nowMillis + 5 * hour)), "u2")

            assertEquals("ambiguous", ambiguous.failure)
            assertEquals("not_found", missing.failure)
        }
    }

    @Test
    fun calendarCancelIsLevelThreeAndVerifies() {
        runBlocking {
            val calendar = FakeCalendar()
            calendar.events += CalendarEvent(1L, "Созвон", nowMillis + hour, nowMillis + 2 * hour)
            val tool = CalendarCancelTool(calendar)
            val args = argsOf("selector" to text("Созвон"))

            assertEquals(3, tool.spec.level(args, DeviceState()))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals("Встреча отменена: Созвон.", result.message)
            assertTrue(calendar.events.isEmpty())
            assertTrue(tool.verify(args))
        }
    }

    @Test
    fun calendarCancelProblems() {
        runBlocking {
            val missing = CalendarCancelTool(FakeCalendar()).execute(argsOf("selector" to text("Созвон")), "u1")
            val noSelector = CalendarCancelTool(FakeCalendar()).execute(Args.EMPTY, "u2")

            assertEquals("not_found", missing.failure)
            assertEquals("no_selector", noSelector.failure)
        }
    }

    // --- хранилище уведомлений ---

    @Test
    fun storeKeepsNewestAndDropsOldest() {
        val store = NotificationStore(capacity = 2)
        store.put(message("k1", "А", "1", 1L))
        store.put(message("k2", "Б", "2", 2L))
        store.put(message("k3", "В", "3", 3L))

        assertEquals(2, store.size())
        assertEquals(listOf("В", "Б"), store.messages(10, 0L).map { it.sender })
    }

    @Test
    fun storeFiltersByTimeAndCountsUnread() {
        val store = NotificationStore()
        store.put(message("k1", "Мама", "привет", 1_000L))
        store.put(message("k2", "Олег", "ты где", 5_000L))

        assertEquals(1, store.messages(10, 2_000L).size)
        assertEquals(2, store.unreadCount(null))
        assertEquals(1, store.unreadCount("мама"))
        assertEquals(0, store.unreadCount("иван"))
    }

    @Test
    fun storeRemovesDismissedAndKeepsNowPlaying() {
        val store = NotificationStore()
        store.put(message("k1", "Мама", "привет", 1L))
        store.setNowPlaying("Yesterday")

        store.remove("k1")

        assertEquals(0, store.size())
        assertEquals("Yesterday", store.nowPlaying)

        store.clear()
        assertNull(store.nowPlaying)
    }
}
