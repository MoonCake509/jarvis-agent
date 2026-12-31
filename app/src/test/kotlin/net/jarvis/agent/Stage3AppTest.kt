package net.jarvis.agent

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.AgentReply
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.ConfirmationAnswer
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.tools.AgentMemory
import net.jarvis.agent.core.tools.MemoryFact
import net.jarvis.agent.di.CancelHub
import net.jarvis.agent.di.Stage3Ports
import net.jarvis.agent.di.registerStage3
import net.jarvis.agent.telegram.NotConnectedTelegramClient
import net.jarvis.agent.tools.a11y.ActionResult
import net.jarvis.agent.tools.a11y.CaptureResult
import net.jarvis.agent.tools.a11y.DumpResult
import net.jarvis.agent.tools.a11y.ScreenDriver
import net.jarvis.agent.tools.a11y.ScreenTree
import net.jarvis.agent.tools.a11y.SkillControl
import net.jarvis.agent.tools.a11y.SkillSession
import net.jarvis.agent.tools.a11y.SkillRunner
import net.jarvis.agent.tools.a11y.Sleeper
import net.jarvis.agent.tools.a11y.SystemUpdateTool
import net.jarvis.agent.tools.a11y.TextTranslator
import net.jarvis.agent.tools.a11y.TranslateResult
import net.jarvis.agent.tools.a11y.UiNode
import net.jarvis.agent.tools.system.CallLogReader
import net.jarvis.agent.tools.system.CallLogResult
import net.jarvis.agent.tools.system.CompressedPhoto
import net.jarvis.agent.tools.system.FileEntry
import net.jarvis.agent.tools.system.FileStore
import net.jarvis.agent.tools.system.FilesResult
import net.jarvis.agent.tools.system.GeofenceRegistrar
import net.jarvis.agent.tools.system.GeofenceRegistration
import net.jarvis.agent.tools.system.GeofenceStore
import net.jarvis.agent.tools.system.GeofenceZone
import net.jarvis.agent.tools.system.ParkingMemory
import net.jarvis.agent.tools.system.ParkingResult
import net.jarvis.agent.tools.system.ParkingSpot
import net.jarvis.agent.tools.system.PhotosStats
import net.jarvis.agent.tools.system.SavedPlace
import net.jarvis.agent.tools.system.UnknownCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Экран WhatsApp: поиск, поле ввода и кнопка отправки. */
private fun whatsappTree(): ScreenTree = ScreenTree(
    packageName = "com.whatsapp",
    appLabel = "WhatsApp",
    nodes = listOf(
        UiNode(id = "com.whatsapp:id/search", text = "Поиск", clickable = true, editable = true),
        UiNode(id = "com.whatsapp:id/entry", text = "", editable = true),
        UiNode(id = "com.whatsapp:id/send", text = "Отправить", clickable = true),
        UiNode(text = "Елена", clickable = true),
    ),
)

/** Экран настроек: строка «Система и обновление». */
private fun settingsTree(): ScreenTree = ScreenTree(
    packageName = "com.android.settings",
    appLabel = "Настройки",
    nodes = listOf(UiNode(id = "android:id/title", text = "Система и обновление", clickable = true)),
)

/** Экран чужого приложения с одной строкой текста. */
private fun readerTree(): ScreenTree = ScreenTree(
    packageName = "com.example.reader",
    appLabel = "Читалка",
    nodes = listOf(UiNode(text = "Hello world")),
)

/** Часы, которые идут вперёд на каждом вызове: так ожидание в навыке заканчивается. */
private class TickingClock(private val stepMillis: Long = 2_000L) : Clock {

    private var current = 0L

    override fun nowMillis(): Long {
        val value = current
        current += stepMillis
        return value
    }
}

/** Сквозные сценарии этапа 3: навыки, геозоны, файлы, звонки, парковка, память о владельце. */
class Stage3AppTest {

    /** Экран, который меняется от вставки текста: так навык видит результат шага. */
    private class FakeDriver(var tree: ScreenTree) : ScreenDriver {

        val opened = mutableListOf<String>()
        val clicked = mutableListOf<String>()
        val typed = mutableListOf<Pair<String, String>>()
        var dumps = 0
        var openResult: ActionResult = ActionResult.Done
        var onClick: ((UiNode) -> ScreenTree?)? = null
        var afterSetText: ((UiNode, String) -> ScreenTree?)? = null

        override suspend fun dump(): DumpResult {
            dumps++
            return DumpResult.Tree(tree)
        }

        override suspend fun click(node: UiNode): ActionResult {
            clicked += node.label
            onClick?.invoke(node)?.let { tree = it }
            return ActionResult.Done
        }

        override suspend fun longClick(node: UiNode): ActionResult {
            clicked += node.label
            return ActionResult.Done
        }

        override suspend fun setText(node: UiNode, value: String): ActionResult {
            typed += node.id to value
            var done = false
            val updated = tree.nodes.map { current ->
                if (!done && (if (node.id.isNotEmpty()) current.id == node.id else current.editable)) {
                    done = true
                    current.copy(text = value)
                } else {
                    current
                }
            }
            tree = tree.copy(nodes = updated)
            afterSetText?.invoke(node, value)?.let { tree = it }
            return ActionResult.Done
        }

        override suspend fun scrollForward(node: UiNode?): ActionResult = ActionResult.Done

        override suspend fun back(): ActionResult = ActionResult.Done

        override suspend fun openApp(packageName: String): ActionResult {
            opened += packageName
            return openResult
        }
    }

    /** Драйвер, который держит навык на открытии приложения, пока не придёт отмена. */
    private class WaitingDriver(
        private val control: SkillControl,
        private val started: CountDownLatch,
        private val tree: ScreenTree,
    ) : ScreenDriver {

        override suspend fun dump(): DumpResult = DumpResult.Tree(tree)

        override suspend fun click(node: UiNode): ActionResult = ActionResult.Done

        override suspend fun longClick(node: UiNode): ActionResult = ActionResult.Done

        override suspend fun setText(node: UiNode, value: String): ActionResult = ActionResult.Done

        override suspend fun scrollForward(node: UiNode?): ActionResult = ActionResult.Done

        override suspend fun back(): ActionResult = ActionResult.Done

        override suspend fun openApp(packageName: String): ActionResult {
            started.countDown()
            while (!control.isCancelled()) {
                delay(5L)
            }
            return ActionResult.Done
        }
    }

    private object NoSleeper : Sleeper {
        override suspend fun sleep(millis: Long) = Unit
    }

    private class FakeTranslator(
        var result: TranslateResult = TranslateResult.Translated("Привет, мир"),
    ) : TextTranslator {

        val requests = mutableListOf<Pair<String, String>>()

        override suspend fun translate(text: String, targetLanguage: String): TranslateResult {
            requests += text to targetLanguage
            return result
        }
    }

    private class FakeGeofenceStore : GeofenceStore {

        val zonesList = mutableListOf<GeofenceZone>()
        val places = mutableMapOf<String, SavedPlace>()
        private var nextId = 1L

        override suspend fun zones(): List<GeofenceZone> = zonesList.toList()

        override suspend fun add(zone: GeofenceZone): GeofenceZone {
            val saved = zone.copy(id = nextId++)
            zonesList += saved
            return saved
        }

        override suspend fun remove(id: Long): Boolean {
            val before = zonesList.size
            zonesList.removeAll { it.id == id }
            return zonesList.size != before
        }

        override suspend fun place(key: String): SavedPlace? = places[key]

        override suspend fun savePlace(place: SavedPlace): SavedPlace {
            places[place.key] = place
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

    private class FakeFileStore : FileStore {

        var recentResult: FilesResult<List<FileEntry>> = FilesResult.Ok(
            listOf(FileEntry("отчёт.pdf", "/storage/Download/отчёт.pdf", 1_024L, 1_000L, "application/pdf")),
        )
        var findResult: FilesResult<List<FileEntry>> = FilesResult.Ok(emptyList())
        var photosResult: FilesResult<PhotosStats> = FilesResult.Ok(PhotosStats(120, 1_073_741_824L))
        var clearResult: FilesResult<Int> = FilesResult.Ok(3)
        var compressResult: FilesResult<CompressedPhoto> =
            FilesResult.Ok(CompressedPhoto("/storage/Download/сжатое.jpg", 2_000_000L, 500_000L))
        var clearCalls = 0

        override suspend fun recent(limit: Int): FilesResult<List<FileEntry>> = recentResult

        override suspend fun find(name: String): FilesResult<List<FileEntry>> = findResult

        override suspend fun photosStats(): FilesResult<PhotosStats> = photosResult

        override suspend fun clearDownloads(): FilesResult<Int> {
            clearCalls++
            val result = clearResult
            if (result is FilesResult.Ok) recentResult = FilesResult.Ok(emptyList())
            return result
        }

        override suspend fun compressPhoto(name: String?): FilesResult<CompressedPhoto> = compressResult
    }

    private class FakeCallLogReader(
        var result: CallLogResult = CallLogResult.Entries(listOf(UnknownCall("+79990001122", 1_000L, 2))),
    ) : CallLogReader {

        override suspend fun unknownCallers(limit: Int): CallLogResult = result
    }

    private class FakeParkingMemory(
        var result: ParkingResult = ParkingResult.Spot(ParkingSpot(55.75, 37.61, 1_000L, 10f)),
    ) : ParkingMemory {

        override suspend fun last(): ParkingResult = result
    }

    private class FakeMemory(private val facts: List<MemoryFact>) : AgentMemory {

        override suspend fun facts(): List<MemoryFact> = facts
    }

    private class Rig(
        val harness: Harness = Harness(),
        val driver: FakeDriver = FakeDriver(whatsappTree()),
        val translator: FakeTranslator = FakeTranslator(),
        val skillControl: SkillControl = SkillControl(),
        val geofences: FakeGeofenceStore = FakeGeofenceStore(),
        val registrar: FakeGeofenceRegistrar = FakeGeofenceRegistrar(),
        val files: FakeFileStore = FakeFileStore(),
        val callLog: FakeCallLogReader = FakeCallLogReader(),
        val parking: FakeParkingMemory = FakeParkingMemory(),
        val memory: AgentMemory = FakeMemory(listOf(MemoryFact("Журнал", "в журнале записей: 3"))),
        val clock: Clock = harness.clock,
    ) {

        init {
            registerStage3(
                registry = harness.registry,
                capture = harness.capture,
                stage3 = Stage3Ports(
                    driver = driver,
                    translator = translator,
                    skillControl = skillControl,
                    geofences = geofences,
                    geofenceRegistrar = registrar,
                    files = files,
                    callLog = callLog,
                    parking = parking,
                    location = harness.location,
                    telegram = NotConnectedTelegramClient(),
                    memory = memory,
                ),
                clock = clock,
            )
        }

        fun say(phrase: String, device: DeviceState = DeviceState()): AgentReply =
            harness.say(phrase, device)
    }

    // --- Реестр ---

    @Test
    fun stage3ToolsAreRegistered() {
        val rig = Rig()

        val ids = rig.harness.registry.ids()

        val expected = listOf(
            "skill.whatsapp_send", "skill.whatsapp_reply", "skill.voice_message", "skill.video_call",
            "skill.settings_mode", "skill.store", "skill.order", "skill.system_update", "skill.battery_usage",
            "screen.find", "screen.translate", "order.status", "screen.send_screenshot",
            "geofence.remember_place", "geofence.create", "geofence.list", "geofence.delete",
            "files.recent", "files.find", "files.photos_size", "files.clear_downloads", "files.compress_photo",
            "call.unknown_callers", "parking.where", "telegram.send_file", "telegram.send_channel",
            "agent.memory",
        )
        for (id in expected) assertTrue("нет инструмента " + id, ids.contains(id))
    }

    @Test
    fun stage3ToolsAreRefusedWhenLocked() {
        val rig = Rig()

        val reply = rig.say("Покажи последние файлы", DeviceState(locked = true))

        assertTrue(reply is AgentReply.Refused)
    }

    // --- Навыки: WhatsApp ---

    @Test
    fun whatsappSendAsksConfirmationAndSends() {
        val rig = Rig()

        val asked = rig.say("Отправь сообщение в WhatsApp Елене: буду в 8")
        val confirmation = asked as AgentReply.AskConfirmation
        assertEquals(3, confirmation.level)
        assertTrue(rig.driver.typed.isEmpty())

        val done = rig.harness.answer(ConfirmationAnswer.YES)

        assertTrue(done is AgentReply.Done)
        assertTrue((done as AgentReply.Done).message.lowercase().contains("елене"))
        assertEquals(listOf("com.whatsapp"), rig.driver.opened)
        assertTrue(rig.driver.typed.contains("com.whatsapp:id/search" to "елен"))
        assertTrue(rig.driver.typed.contains("com.whatsapp:id/entry" to "буду в 8"))
    }

    private fun whatsappSearchResults(query: String, vararg rows: String): ScreenTree = ScreenTree(
        "com.whatsapp",
        "WhatsApp",
        listOf(UiNode(id = "com.whatsapp:id/search", text = query, clickable = false, editable = true)) +
            rows.map { UiNode(text = it, clickable = true) },
    )

    private fun whatsappChat(header: String): ScreenTree = ScreenTree(
        "com.whatsapp",
        "WhatsApp",
        listOf(
            UiNode(text = header),
            UiNode(id = "com.whatsapp:id/entry", text = "", editable = true),
            UiNode(id = "com.whatsapp:id/send", text = "Отправить", clickable = true),
        ),
    )

    @Test
    fun whatsappExactChatWinsWhenGroupIsAbove() {
        val rig = Rig()
        rig.driver.afterSetText = { node, value ->
            if (node.id == "com.whatsapp:id/search" && value == "елен") {
                whatsappSearchResults(value, "Подарок для Елены", "Елена")
            } else {
                null
            }
        }
        rig.driver.onClick = { node ->
            if (node.text == "Подарок для Елены" || node.text == "Елена") whatsappChat(node.text) else null
        }

        val asked = rig.say("Отправь сообщение в WhatsApp Елене: буду в 8")
        assertTrue(asked is AgentReply.AskConfirmation)
        val done = rig.harness.answer(ConfirmationAnswer.YES)

        assertTrue("ожидалось выполнение, получено: " + done, done is AgentReply.Done)
        assertTrue((done as AgentReply.Done).message.lowercase().contains("елене"))
        assertTrue(rig.driver.clicked.contains("Елена"))
        assertFalse(rig.driver.clicked.contains("Подарок для Елены"))
        assertTrue(rig.driver.typed.contains("com.whatsapp:id/entry" to "буду в 8"))
    }

    @Test
    fun whatsappPartialMatchAsksChoiceAndSendsToChosenChat() {
        val rig = Rig(clock = TickingClock())
        rig.driver.afterSetText = { node, value ->
            if (node.id == "com.whatsapp:id/search" && value == "елен") {
                whatsappSearchResults(value, "Подарок для Елены", "Елена Петровна")
            } else {
                null
            }
        }
        rig.driver.onClick = { node ->
            if (node.text == "Подарок для Елены" || node.text == "Елена Петровна") whatsappChat(node.text) else null
        }

        val asked = rig.say("Отправь сообщение в WhatsApp Елене: буду в 8")
        assertTrue(asked is AgentReply.AskConfirmation)
        val clarify = rig.harness.answer(ConfirmationAnswer.YES)

        assertTrue("ожидался вопрос-выбор, получено: " + clarify, clarify is AgentReply.AskAgain)
        val question = (clarify as AgentReply.AskAgain).message
        assertTrue(question.contains("Подарок для Елены"))
        assertTrue(question.contains("Елена Петровна"))
        val pending = rig.harness.agent.pendingClarification()
        assertNotNull(pending)
        assertEquals(listOf("Подарок для Елены", "Елена Петровна"), pending!!.options)
        assertTrue(rig.driver.typed.none { it.first == "com.whatsapp:id/entry" })

        val confirm = rig.harness.say("Елена Петровна")
        assertTrue("ожидалось подтверждение уровня 3, получено: " + confirm, confirm is AgentReply.AskConfirmation)
        assertEquals(3, (confirm as AgentReply.AskConfirmation).level)
        val done = rig.harness.answer(ConfirmationAnswer.YES)

        assertTrue("ожидалось выполнение, получено: " + done, done is AgentReply.Done)
        assertTrue(rig.driver.clicked.contains("Елена Петровна"))
        assertFalse(rig.driver.clicked.contains("Подарок для Елены"))
        assertTrue(rig.driver.typed.contains("com.whatsapp:id/entry" to "буду в 8"))
    }

    @Test
    fun whatsappSendFailsHonestlyWhenAppIsMissing() {
        val rig = Rig()
        rig.driver.openResult = ActionResult.NotFound

        rig.say("Отправь сообщение в WhatsApp Елене: буду в 8")
        val reply = rig.harness.answer(ConfirmationAnswer.YES)

        assertTrue(reply is AgentReply.Failed)
        val message = (reply as AgentReply.Failed).message
        assertTrue(message.contains("Не удалось"))
        assertTrue(message.contains("com.whatsapp"))
        assertTrue(message.lowercase().contains("открой чат с елене"))
    }

    @Test
    fun skillRefusesForeignPackage() {
        val rig = Rig()
        rig.driver.tree = ScreenTree("com.example.other", "Чужое", listOf(UiNode(text = "Оплатить")))

        rig.say("Отправь сообщение в WhatsApp Елене: буду в 8")
        val reply = rig.harness.answer(ConfirmationAnswer.YES)

        assertTrue(reply is AgentReply.Failed)
        assertTrue((reply as AgentReply.Failed).message.contains("com.example.other"))
    }

    @Test
    fun whatsappReplyWithoutContactUsesOpenChat() {
        val rig = Rig()

        val asked = rig.say("Ответь на последнее сообщение в WhatsApp: да")
        assertEquals(3, (asked as AgentReply.AskConfirmation).level)

        val done = rig.harness.answer(ConfirmationAnswer.YES)

        assertTrue(done is AgentReply.Done)
        assertTrue(rig.driver.opened.isEmpty())
        assertTrue(rig.driver.typed.contains("com.whatsapp:id/entry" to "да"))
    }

    @Test
    fun videoCallAsksConfirmation() {
        val rig = Rig()

        val asked = rig.say("Позвони Елене по видеосвязи")

        assertEquals(3, (asked as AgentReply.AskConfirmation).level)
    }

    // --- Навыки: магазин, настройки, заказы ---

    @Test
    fun storeInstallAsksConfirmation() {
        val rig = Rig()

        val asked = rig.say("Установи приложение Телеграм")

        assertEquals(3, (asked as AgentReply.AskConfirmation).level)
    }

    @Test
    fun storeSearchActsAtLevelOneAndInstallAtLevelThree() {
        val rig = Rig()
        val tool = rig.harness.registry.byId("skill.store")

        assertNotNull(tool)
        val search = Args.of("action" to ArgValue.Text("search"), "app" to ArgValue.Text("Телеграм"))
        val install = Args.of("action" to ArgValue.Text("install"), "app" to ArgValue.Text("Телеграм"))

        assertEquals(1, tool!!.spec.level(search, DeviceState()))
        assertEquals(3, tool.spec.level(install, DeviceState()))
    }

    @Test
    fun settingsModeActsAtLevelOne() {
        val rig = Rig()
        val tool = rig.harness.registry.byId("skill.settings_mode")

        assertNotNull(tool)
        val args = Args.of("mode" to ArgValue.Text("sleep"), "on" to ArgValue.Flag(true))

        assertEquals(1, tool!!.spec.level(args, DeviceState()))
    }

    @Test
    fun settingsModeFailsHonestlyWhenPathIsMissing() {
        val rig = Rig(driver = FakeDriver(settingsTree()), clock = TickingClock())

        val reply = rig.say("Включи режим сна")

        assertTrue(reply is AgentReply.Failed)
        val message = (reply as AgentReply.Failed).message
        assertTrue(message.contains("Не удалось"))
        assertTrue(message.contains("Цифровой баланс"))
        assertTrue(message.contains("открой настройки"))
    }

    @Test
    fun orderTaxiAsksConfirmation() {
        val rig = Rig()

        val asked = rig.say("Закажи такси до дома")

        assertEquals(3, (asked as AgentReply.AskConfirmation).level)
        assertTrue(rig.driver.opened.isEmpty())
    }

    @Test
    fun orderPizzaIsHonestRefusal() {
        val rig = Rig()

        val reply = rig.say("Закажи пиццу")

        assertTrue(reply is AgentReply.Failed)
        assertTrue((reply as AgentReply.Failed).message.contains("не настроен"))
    }

    // --- Экран вне навыка ---

    @Test
    fun screenFindActsAtLevelZero() {
        val rig = Rig()
        rig.driver.tree = ScreenTree(
            "com.example.shop",
            "Магазин",
            listOf(UiNode(text = "Оплатить", clickable = true, left = 10, top = 20, right = 110, bottom = 60)),
        )

        val reply = rig.say("Найди на экране кнопку Оплатить")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("Оплатить"))
    }

    @Test
    fun screenTranslateUsesTranslator() {
        val rig = Rig()
        rig.driver.tree = readerTree()

        val reply = rig.say("Переведи текст с экрана")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("Привет, мир"))
        assertEquals(1, rig.translator.requests.size)
    }

    @Test
    fun screenTranslateRefusesTelegram() {
        val rig = Rig()
        rig.driver.tree = ScreenTree("org.telegram.messenger", "Telegram", listOf(UiNode(text = "Привет")))

        val reply = rig.say("Переведи текст с экрана")

        assertTrue(reply is AgentReply.Failed)
        assertTrue((reply as AgentReply.Failed).message.contains("Telegram"))
        assertTrue(rig.translator.requests.isEmpty())
    }

    @Test
    fun orderStatusReadsScreen() {
        val rig = Rig()
        rig.driver.tree = ScreenTree("com.example.shop", "Магазин", listOf(UiNode(text = "Заказ принят")))

        val reply = rig.say("Покажи статус заказа")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("Заказ принят"))
    }

    @Test
    fun screenShareSaysItCannotSend() {
        val rig = Rig()
        rig.harness.capture.result = CaptureResult.Frame("/tmp/shot.png", 1080, 2400, 2_048L)

        val reply = rig.say("Сделай фото экрана и отправь маме")

        assertTrue(reply is AgentReply.Failed)
        assertTrue((reply as AgentReply.Failed).message.contains("отправить"))
    }

    // --- Геозоны ---

    @Test
    fun geofenceRemembersPlaceAndCreatesZone() {
        val rig = Rig()

        val remembered = rig.say("Запомни, что это мой дом")
        assertTrue(remembered is AgentReply.Done)
        assertNotNull(rig.geofences.places["home"])

        val created = rig.say("Напомни поливать цветы, когда я прихожу домой")

        assertTrue(created is AgentReply.Done)
        assertEquals(1, rig.geofences.zonesList.size)
        assertEquals(1, rig.registrar.registered.size)
        assertEquals("поливать цветы", rig.geofences.zonesList[0].text)
    }

    @Test
    fun geofenceWithoutPlaceIsHonest() {
        val rig = Rig()

        val reply = rig.say("Напомни поливать цветы, когда я прихожу домой")

        assertTrue(reply is AgentReply.Failed)
        assertTrue((reply as AgentReply.Failed).message.contains("Не знаю, где твой дом"))
        assertTrue(rig.geofences.zonesList.isEmpty())
    }

    @Test
    fun geofenceWithoutBackgroundPermissionRollsBack() {
        val rig = Rig()
        rig.say("Запомни, что это мой дом")
        rig.registrar.registration = GeofenceRegistration.NoBackgroundLocation

        val reply = rig.say("Напомни поливать цветы, когда я прихожу домой")

        assertTrue(reply is AgentReply.Failed)
        assertTrue((reply as AgentReply.Failed).message.contains("Разрешить всегда"))
        assertTrue(rig.geofences.zonesList.isEmpty())
    }

    @Test
    fun geofenceDeleteAsksConfirmation() {
        val rig = Rig()
        rig.say("Запомни, что это мой дом")
        rig.say("Напомни поливать цветы, когда я прихожу домой")

        val asked = rig.say("Удали напоминание по геозоне дом")
        assertEquals(3, (asked as AgentReply.AskConfirmation).level)
        assertEquals(1, rig.geofences.zonesList.size)

        val done = rig.harness.answer(ConfirmationAnswer.YES)

        assertTrue(done is AgentReply.Done)
        assertTrue(rig.geofences.zonesList.isEmpty())
        assertEquals(1, rig.registrar.unregistered.size)
    }

    @Test
    fun geofenceListActsAtLevelZero() {
        val rig = Rig()

        val reply = rig.say("Покажи геозоны")

        assertTrue(reply is AgentReply.Done)
    }

    // --- Файлы, звонки, парковка ---

    @Test
    fun filesRecentActsAtLevelZero() {
        val rig = Rig()

        val reply = rig.say("Покажи последние файлы")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("отчёт.pdf"))
    }

    @Test
    fun filesClearDownloadsAsksConfirmation() {
        val rig = Rig()

        val asked = rig.say("Очисти загрузки")
        assertEquals(3, (asked as AgentReply.AskConfirmation).level)
        assertEquals(0, rig.files.clearCalls)

        val done = rig.harness.answer(ConfirmationAnswer.YES)

        assertTrue(done is AgentReply.Done)
        assertEquals(1, rig.files.clearCalls)
    }

    @Test
    fun photosSizeActs() {
        val rig = Rig()

        val reply = rig.say("Сколько места занимают фото")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("120"))
    }

    @Test
    fun unknownCallersActs() {
        val rig = Rig()

        val reply = rig.say("Кто звонил с неизвестного номера")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("+79990001122"))
    }

    @Test
    fun parkingActs() {
        val rig = Rig()

        val reply = rig.say("Где я припарковался")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("55"))
    }

    // --- Telegram этапа 3 и память о владельце ---

    @Test
    fun telegramSendFileSaysNotConnected() {
        val rig = Rig()

        val asked = rig.say("Отправь файл")
        assertEquals(3, (asked as AgentReply.AskConfirmation).level)

        val reply = rig.harness.answer(ConfirmationAnswer.YES)

        assertTrue(reply is AgentReply.Failed)
        assertTrue((reply as AgentReply.Failed).message.contains("не подключён"))
    }

    @Test
    fun telegramSendChannelSaysNotConnected() {
        val rig = Rig()

        val asked = rig.say("Отправь сообщение в канал: привет")
        assertEquals(3, (asked as AgentReply.AskConfirmation).level)

        val reply = rig.harness.answer(ConfirmationAnswer.YES)

        assertTrue(reply is AgentReply.Failed)
        assertTrue((reply as AgentReply.Failed).message.contains("не подключён"))
    }

    @Test
    fun memoryShowsWhatAgentStores() {
        val rig = Rig()

        val reply = rig.say("Покажи, что ты обо мне знаешь")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("Журнал: в журнале записей: 3"))
        assertTrue(reply.message.contains("Профиль не веду"))
    }

    @Test
    fun memorySaysWhenNothingStored() {
        val rig = Rig(memory = FakeMemory(emptyList()))

        val reply = rig.say("Покажи, что ты обо мне знаешь")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("ничего не храню"))
    }

    // --- Отмена навыка ---

    @Test
    fun cancelStopsRunningSkill() {
        val control = SkillControl()
        val hub = CancelHub()
        val harness = Harness(cancelHandler = hub)
        hub.bind(stopVoice = {}, idle = { true })
        hub.bindSkill { control.cancel() }

        val started = CountDownLatch(1)
        val runner = SkillRunner(
            WaitingDriver(control, started, settingsTree()),
            harness.clock,
            NoSleeper,
            control,
            SkillSession(),
        )
        val tool = SystemUpdateTool(runner)
        val result = AtomicReference<ToolResult>()
        val thread = Thread {
            result.set(runBlocking { tool.execute(Args.EMPTY, "u-skill") })
        }
        thread.start()
        assertTrue("навык не начался", started.await(10, TimeUnit.SECONDS))

        val reply = harness.say("Отмена")

        thread.join(10_000L)
        assertFalse("навык не остановился", thread.isAlive)
        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("Остановил навык"))
        assertEquals("cancelled", result.get().failure)
    }

    @Test
    fun cancelWithoutSkillKeepsOldAnswer() {
        val hub = CancelHub()
        hub.bind(stopVoice = {}, idle = { true })
        hub.bindSkill { SkillControl().cancel() }

        assertEquals("Отменил. Ничего не делаю.", hub.cancel())
    }
}
