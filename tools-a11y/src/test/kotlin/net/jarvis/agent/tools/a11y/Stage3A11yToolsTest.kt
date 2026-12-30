package net.jarvis.agent.tools.a11y

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.FixedClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private val STATE = DeviceState()
private val EMPTY: Args = Args.EMPTY

private fun runnerFor(driver: ScreenDriver): SkillRunner {
    val clock = FixedClock()
    return SkillRunner(driver, clock, FakeSleeper(clock))
}

private fun args(vararg pairs: Pair<String, ArgValue>): Args = Args.of(*pairs)

private fun text(value: String): ArgValue = ArgValue.Text(value)

private fun flag(value: Boolean): ArgValue = ArgValue.Flag(value)

private const val WA = SkillPackages.WHATSAPP
private const val WA_ENTRY = "com.whatsapp:id/entry"
private const val WA_SEND = "com.whatsapp:id/send"
private const val WA_SEARCH = "com.whatsapp:id/search"

private fun openChatDriver(contact: String, message: String): ScriptedDriver {
    val chat = screenTree(
        WA,
        "WhatsApp",
        uiNode(text = contact),
        uiNode(id = WA_ENTRY, text = "", clickable = false, editable = true),
        uiNode(id = WA_SEND, text = "Отправить"),
    )
    val after = screenTree(
        WA,
        "WhatsApp",
        uiNode(text = contact),
        uiNode(text = message),
        uiNode(id = WA_ENTRY, text = "", clickable = false, editable = true),
        uiNode(id = WA_SEND, text = "Отправить"),
    )
    return ScriptedDriver(
        start = screenTree(WA, "WhatsApp", uiNode(id = WA_SEARCH, text = "Поиск")),
        onOpenApp = mapOf(WA to screenTree(WA, "WhatsApp", uiNode(id = WA_SEARCH, text = "Поиск"))),
        onClickById = mapOf(
            WA_SEARCH to screenTree(
                WA,
                "WhatsApp",
                uiNode(id = WA_SEARCH, text = contact, clickable = false, editable = true),
                uiNode(text = contact),
            ),
            WA_ENTRY to chat,
            WA_SEND to after,
        ),
        onClickByText = mapOf(contact to chat),
    )
}

class WhatsAppToolsTest {

    private fun sendArgs() = args("name" to text("Елена"), "text" to text("Буду в 8"))

    @Test
    fun sendIsLevelThree() {
        assertEquals(3, WhatsAppSendTool(runnerFor(openChatDriver("Елена", "Буду в 8"))).spec.level(sendArgs(), STATE))
    }

    @Test
    fun sendDescribesContactAndText() {
        val tool = WhatsAppSendTool(runnerFor(openChatDriver("Елена", "Буду в 8")))

        val described = tool.describe(sendArgs())

        assertTrue(described.contains("Елена"))
        assertTrue(described.contains("Буду в 8"))
    }

    @Test
    fun sendRefusesWithoutContact() = runBlocking {
        val tool = WhatsAppSendTool(runnerFor(openChatDriver("Елена", "Буду в 8")))

        val result = tool.execute(args("text" to text("Буду в 8")), "u1")

        assertFalse(result.ok)
        assertEquals("no_contact", result.failure)
    }

    @Test
    fun sendRefusesWithoutText() = runBlocking {
        val tool = WhatsAppSendTool(runnerFor(openChatDriver("Елена", "Буду в 8")))

        val result = tool.execute(args("name" to text("Елена")), "u1")

        assertFalse(result.ok)
        assertEquals("no_text", result.failure)
    }

    @Test
    fun sendFinishesWithSuccessMessage() = runBlocking {
        val tool = WhatsAppSendTool(runnerFor(openChatDriver("Елена", "Буду в 8")))

        val result = tool.execute(sendArgs(), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Елена"))
        assertTrue(tool.verify(sendArgs()))
    }

    @Test
    fun sendReportsFailedStepAndFallback() = runBlocking {
        val driver = ScriptedDriver(start = screenTree(WA, "WhatsApp", uiNode(text = "Пусто")))
        val tool = WhatsAppSendTool(runnerFor(driver))

        val result = tool.execute(sendArgs(), "u1")

        assertFalse(result.ok)
        assertEquals("skill_failed", result.failure)
        assertTrue(result.message.contains("Не удалось"))
        assertTrue(result.message.contains("Открой чат"))
    }

    @Test
    fun sendVerifyNeedsExecution() = runBlocking {
        val tool = WhatsAppSendTool(runnerFor(openChatDriver("Елена", "Буду в 8")))

        assertFalse(tool.verify(sendArgs()))
    }

    @Test
    fun sendIsOfflineAndNotAllowedWhenLocked() {
        val spec = WhatsAppSendTool(runnerFor(openChatDriver("Елена", "Буду в 8"))).spec

        assertTrue(spec.offline)
        assertFalse(spec.allowedWhenLocked)
        assertEquals("skill.whatsapp_send", spec.id)
    }

    @Test
    fun replyIsLevelThree() {
        assertEquals(3, WhatsAppReplyTool(runnerFor(openChatDriver("Елена", "Да"))).spec.level(EMPTY, STATE))
    }

    @Test
    fun replyRefusesWithoutText() = runBlocking {
        val tool = WhatsAppReplyTool(runnerFor(openChatDriver("Елена", "Да")))

        val result = tool.execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("no_text", result.failure)
    }

    @Test
    fun replyDescribesOpenChat() {
        val tool = WhatsAppReplyTool(runnerFor(openChatDriver("Елена", "Да")))

        assertTrue(tool.describe(args("text" to text("Да"))).contains("открытом чате"))
    }

    @Test
    fun voiceMessageIsLevelThree() {
        assertEquals(3, VoiceMessageTool(runnerFor(openChatDriver("Елена", "x"))).spec.level(EMPTY, STATE))
    }

    @Test
    fun voiceMessageRefusesWithoutContact() = runBlocking {
        val result = VoiceMessageTool(runnerFor(openChatDriver("Елена", "x"))).execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("no_contact", result.failure)
    }

    @Test
    fun videoCallIsLevelThree() {
        assertEquals(3, VideoCallTool(runnerFor(openChatDriver("Елена", "x"))).spec.level(EMPTY, STATE))
    }

    @Test
    fun videoCallRefusesWithoutContact() = runBlocking {
        val result = VideoCallTool(runnerFor(openChatDriver("Елена", "x"))).execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("no_contact", result.failure)
    }

    @Test
    fun videoCallRefusesWhenAppIsMissing() = runBlocking {
        val driver = ScriptedDriver(start = screenTree(WA, "WhatsApp", uiNode(text = "Пусто")))
        val tool = VideoCallTool(runnerFor(driver))

        val result = tool.execute(args("name" to text("Елена")), "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("не найдено"))
    }

    @Test
    fun sendSearchesChatByNameKey() = runBlocking {
        val driver = openChatDriver("Елена", "Буду в 8")
        val tool = WhatsAppSendTool(runnerFor(driver))

        val result = tool.execute(
            args("name" to text("Елене"), "nameKey" to text("елен"), "text" to text("Буду в 8")),
            "u1",
        )

        assertTrue(result.ok)
        assertTrue(result.message.contains("Елене"))
        assertTrue(driver.actions.contains("text:" + WA_SEARCH + "=елен"))
    }

    @Test
    fun sendFallsBackToSpokenName() = runBlocking {
        val driver = openChatDriver("Елена", "Буду в 8")
        val tool = WhatsAppSendTool(runnerFor(driver))

        val result = tool.execute(sendArgs(), "u1")

        assertTrue(result.ok)
        assertTrue(driver.actions.contains("text:" + WA_SEARCH + "=Елена"))
    }

    @Test
    fun sendAcceptsOptionalNameKey() {
        val spec = WhatsAppSendTool(runnerFor(openChatDriver("Елена", "Буду в 8"))).spec

        assertTrue(spec.args.validate(sendArgs()).isEmpty())
        assertTrue(
            spec.args.validate(args("name" to text("Елене"), "nameKey" to text("елен"), "text" to text("Буду в 8")))
                .isEmpty(),
        )
    }
}

class SettingsAndStoreToolsTest {

    private fun settingsDriver(): ScriptedDriver = ScriptedDriver(
        start = screenTree(SkillPackages.SETTINGS, "Настройки", uiNode(text = "Цифровой баланс")),
        onOpenApp = mapOf(
            SkillPackages.SETTINGS to screenTree(SkillPackages.SETTINGS, "Настройки", uiNode(text = "Цифровой баланс")),
        ),
        onClickByText = mapOf(
            "Цифровой баланс" to screenTree(SkillPackages.SETTINGS, "Настройки", uiNode(text = "Режим сна")),
            "Режим сна" to screenTree(SkillPackages.SETTINGS, "Настройки", uiNode(text = "Выключено")),
            "Выключено" to screenTree(SkillPackages.SETTINGS, "Настройки", uiNode(text = "Включено")),
        ),
    )

    @Test
    fun settingsModeIsLevelOne() {
        val tool = SettingsModeTool(runnerFor(settingsDriver()))

        assertEquals(1, tool.spec.level(args("mode" to text("sleep"), "on" to flag(true)), STATE))
    }

    @Test
    fun settingsModeSwitchesSleep() = runBlocking {
        val tool = SettingsModeTool(runnerFor(settingsDriver()))

        val result = tool.execute(args("mode" to text("sleep"), "on" to flag(true)), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("включён"))
    }

    @Test
    fun settingsModeRefusesUnknownMode() = runBlocking {
        val tool = SettingsModeTool(runnerFor(settingsDriver()))

        val result = tool.execute(args("mode" to text("unknown"), "on" to flag(true)), "u1")

        assertFalse(result.ok)
        assertEquals("unknown_mode", result.failure)
    }

    @Test
    fun settingsModeDescribesMode() {
        val tool = SettingsModeTool(runnerFor(settingsDriver()))

        assertTrue(tool.describe(args("mode" to text("reading"), "on" to flag(true))).contains("режим чтения"))
    }

    @Test
    fun storeInstallIsLevelThree() {
        val tool = StoreTool(runnerFor(settingsDriver()))

        assertEquals(3, tool.spec.level(args("action" to text("install"), "app" to text("Калькулятор")), STATE))
    }

    @Test
    fun storeUpdateIsLevelThree() {
        val tool = StoreTool(runnerFor(settingsDriver()))

        assertEquals(3, tool.spec.level(args("action" to text("update"), "app" to text("Калькулятор")), STATE))
    }

    @Test
    fun storeUninstallIsLevelThree() {
        val tool = StoreTool(runnerFor(settingsDriver()))

        assertEquals(3, tool.spec.level(args("action" to text("uninstall"), "app" to text("Калькулятор")), STATE))
    }

    @Test
    fun storeClearCacheIsLevelThree() {
        val tool = StoreTool(runnerFor(settingsDriver()))

        assertEquals(3, tool.spec.level(args("action" to text("clear_cache"), "app" to text("Калькулятор")), STATE))
    }

    @Test
    fun storeSearchIsLevelOne() {
        val tool = StoreTool(runnerFor(settingsDriver()))

        assertEquals(1, tool.spec.level(args("action" to text("search"), "app" to text("Калькулятор")), STATE))
    }

    @Test
    fun storeRefusesUnknownAction() = runBlocking {
        val tool = StoreTool(runnerFor(settingsDriver()))

        val result = tool.execute(args("action" to text("fly"), "app" to text("Калькулятор")), "u1")

        assertFalse(result.ok)
        assertEquals("unknown_action", result.failure)
    }

    @Test
    fun storeRefusesWithoutApp() = runBlocking {
        val tool = StoreTool(runnerFor(settingsDriver()))

        val result = tool.execute(args("action" to text("install")), "u1")

        assertFalse(result.ok)
        assertEquals("no_app", result.failure)
    }

    @Test
    fun storeDescribesAction() {
        val tool = StoreTool(runnerFor(settingsDriver()))

        assertTrue(tool.describe(args("action" to text("uninstall"), "app" to text("Калькулятор"))).contains("удалить"))
    }

    @Test
    fun systemUpdateIsLevelOne() {
        assertEquals(1, SystemUpdateTool(runnerFor(settingsDriver())).spec.level(EMPTY, STATE))
    }

    @Test
    fun systemUpdateReportsMissingPath() = runBlocking {
        val tool = SystemUpdateTool(runnerFor(settingsDriver()))

        val result = tool.execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertTrue(result.message.contains("Не удалось"))
    }

    @Test
    fun batteryUsageIsLevelZero() {
        assertEquals(0, BatteryUsageTool(runnerFor(settingsDriver())).spec.level(EMPTY, STATE))
    }

    @Test
    fun batteryUsageSpeaksScreenLines() = runBlocking {
        val driver = ScriptedDriver(
            start = screenTree(SkillPackages.SETTINGS, "Настройки", uiNode(text = "Батарея")),
            onOpenApp = mapOf(
                SkillPackages.SETTINGS to screenTree(SkillPackages.SETTINGS, "Настройки", uiNode(text = "Батарея")),
            ),
            onClickByText = mapOf(
                "Батарея" to screenTree(SkillPackages.SETTINGS, "Настройки", uiNode(text = "Расход заряда")),
                "Расход заряда" to screenTree(
                    SkillPackages.SETTINGS,
                    "Настройки",
                    uiNode(text = "Расход заряда"),
                    uiNode(text = "Telegram 12%"),
                ),
            ),
        )
        val tool = BatteryUsageTool(runnerFor(driver))

        val result = tool.execute(EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Telegram 12%"))
        assertTrue(tool.verify(EMPTY))
    }

    @Test
    fun batteryUsageIsHonestWhenListIsEmpty() = runBlocking {
        val driver = ScriptedDriver(
            start = screenTree(SkillPackages.SETTINGS, "Настройки", uiNode(text = "Батарея")),
            onOpenApp = mapOf(
                SkillPackages.SETTINGS to screenTree(SkillPackages.SETTINGS, "Настройки", uiNode(text = "Батарея")),
            ),
            onClickByText = mapOf(
                "Батарея" to screenTree(SkillPackages.SETTINGS, "Настройки", uiNode(text = "Расход заряда")),
                "Расход заряда" to screenTree(SkillPackages.SETTINGS, "Настройки"),
            ),
        )
        val tool = BatteryUsageTool(runnerFor(driver))

        val result = tool.execute(EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("не вижу"))
    }
}

class OrderToolTest {

    private fun taxiDriver(): ScriptedDriver = ScriptedDriver(
        start = screenTree(SkillPackages.YANDEX_TAXI, "Яндекс Go", uiNode(text = "Куда")),
        onOpenApp = mapOf(
            SkillPackages.YANDEX_TAXI to screenTree(SkillPackages.YANDEX_TAXI, "Яндекс Go", uiNode(text = "Куда")),
        ),
        onClickByText = mapOf(
            "Куда" to screenTree(
                SkillPackages.YANDEX_TAXI,
                "Яндекс Go",
                uiNode(text = "Куда", editable = true, clickable = false),
                uiNode(text = "Заказать"),
            ),
            "Заказать" to screenTree(SkillPackages.YANDEX_TAXI, "Яндекс Go", uiNode(text = "Оплата")),
        ),
    )

    @Test
    fun taxiIsLevelThree() {
        val tool = OrderTool(runnerFor(taxiDriver()))

        assertEquals(3, tool.spec.level(args("kind" to text("taxi")), STATE))
    }

    @Test
    fun unsupportedKindsAreLevelZero() {
        val tool = OrderTool(runnerFor(taxiDriver()))

        assertEquals(0, tool.spec.level(args("kind" to text("pizza")), STATE))
        assertEquals(0, tool.spec.level(args("kind" to text("cinema")), STATE))
        assertEquals(0, tool.spec.level(args("kind" to text("unknown")), STATE))
    }

    @Test
    fun taxiOrdersAndStopsAtPayment() = runBlocking {
        val tool = OrderTool(runnerFor(taxiDriver()))

        val result = tool.execute(args("kind" to text("taxi"), "target" to text("домой")), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("платишь ты"))
    }

    @Test
    fun unsupportedKindRefusesWithoutTouchingScreen() = runBlocking {
        val driver = taxiDriver()
        val tool = OrderTool(runnerFor(driver))

        val result = tool.execute(args("kind" to text("pizza")), "u1")

        assertFalse(result.ok)
        assertEquals("not_configured", result.failure)
        assertTrue(result.message.contains("не настроен"))
        assertEquals(0, driver.dumps)
    }

    @Test
    fun unknownKindIsReported() = runBlocking {
        val result = OrderTool(runnerFor(taxiDriver())).execute(args("kind" to text("unknown")), "u1")

        assertFalse(result.ok)
        assertEquals("unknown_kind", result.failure)
    }

    @Test
    fun taxiDefaultsToHome() = runBlocking {
        val tool = OrderTool(runnerFor(taxiDriver()))

        val result = tool.execute(args("kind" to text("taxi")), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("домой"))
    }

    @Test
    fun orderDescribesKindAndTarget() {
        val tool = OrderTool(runnerFor(taxiDriver()))

        assertTrue(tool.describe(args("kind" to text("taxi"), "target" to text("работа"))).contains("такси"))
    }
}

class ScreenReadToolsTest {

    private fun browserTree(): ScreenTree = ScreenTree(
        packageName = "com.browser",
        appLabel = "Браузер",
        nodes = listOf(UiNode(text = "Оплатить", left = 100, top = 200, right = 300, bottom = 400, clickable = true)),
    )

    @Test
    fun findIsLevelZero() {
        val tool = ScreenFindTool(ScreenInspector(ScriptedDriver(browserTree())))

        assertEquals(0, tool.spec.level(EMPTY, STATE))
    }

    @Test
    fun findReturnsCoordinates() = runBlocking {
        val tool = ScreenFindTool(ScreenInspector(ScriptedDriver(browserTree())))

        val result = tool.execute(args("text" to text("Оплатить")), "u1")

        assertTrue(result.ok)
        assertEquals("200", result.data["x"])
        assertEquals("300", result.data["y"])
        assertTrue(tool.verify(EMPTY))
    }

    @Test
    fun findRefusesWhenTextIsMissing() = runBlocking {
        val tool = ScreenFindTool(ScreenInspector(ScriptedDriver(browserTree())))

        val result = tool.execute(args("text" to text("Купить")), "u1")

        assertFalse(result.ok)
        assertEquals("not_found", result.failure)
        assertTrue(result.message.contains("не выдумываю"))
    }

    @Test
    fun findRefusesWithoutText() = runBlocking {
        val result = ScreenFindTool(ScreenInspector(ScriptedDriver(browserTree()))).execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("no_text", result.failure)
    }

    @Test
    fun findReportsServiceUnavailable() = runBlocking {
        val driver = ScriptedDriver(browserTree())
        driver.dumpOverride = DumpResult.ServiceUnavailable
        val tool = ScreenFindTool(ScreenInspector(driver))

        val result = tool.execute(args("text" to text("Оплатить")), "u1")

        assertFalse(result.ok)
        assertEquals("service_unavailable", result.failure)
    }

    @Test
    fun findReportsProtectedScreen() = runBlocking {
        val driver = ScriptedDriver(browserTree())
        driver.dumpOverride = DumpResult.Protected
        val tool = ScreenFindTool(ScreenInspector(driver))

        val result = tool.execute(args("text" to text("Оплатить")), "u1")

        assertFalse(result.ok)
        assertEquals("nothing_visible", result.failure)
    }

    @Test
    fun inspectorClosesSessionAfterRead() = runBlocking {
        val session = SkillSession()
        val inspector = ScreenInspector(ScriptedDriver(browserTree()), session)

        inspector.read()

        assertEquals(SessionMode.CLOSED, session.mode())
    }

    @Test
    fun translateIsLevelZeroAndNeedsNetwork() {
        val spec = ScreenTranslateTool(ScreenInspector(ScriptedDriver(browserTree())), FakeTranslator()).spec

        assertEquals(0, spec.level(EMPTY, STATE))
        assertFalse(spec.offline)
    }

    @Test
    fun translateUsesScreenText() = runBlocking {
        val translator = FakeTranslator(TranslateResult.Translated("Pay"))
        val tool = ScreenTranslateTool(ScreenInspector(ScriptedDriver(browserTree())), translator)

        val result = tool.execute(EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Pay"))
        assertEquals("русский", translator.language)
        assertTrue(tool.verify(EMPTY))
    }

    @Test
    fun translateRefusesTelegramScreen() = runBlocking {
        val tree = screenTree("org.telegram.messenger", "Telegram", uiNode(text = "Привет"))
        val translator = FakeTranslator()
        val tool = ScreenTranslateTool(ScreenInspector(ScriptedDriver(tree)), translator)

        val result = tool.execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("telegram_refused", result.failure)
        assertEquals(0, translator.calls)
    }

    @Test
    fun translateReportsUnavailableGateway() = runBlocking {
        val tool = ScreenTranslateTool(
            ScreenInspector(ScriptedDriver(browserTree())),
            FakeTranslator(TranslateResult.Unavailable),
        )

        val result = tool.execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("not_configured", result.failure)
    }

    @Test
    fun translateReportsEmptyScreen() = runBlocking {
        val driver = ScriptedDriver(browserTree())
        driver.dumpOverride = DumpResult.Protected
        val tool = ScreenTranslateTool(ScreenInspector(driver), FakeTranslator())

        val result = tool.execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("nothing_visible", result.failure)
    }

    @Test
    fun translateKeepsTargetLanguage() = runBlocking {
        val translator = FakeTranslator(TranslateResult.Translated("Pay"))
        val tool = ScreenTranslateTool(ScreenInspector(ScriptedDriver(browserTree())), translator)

        tool.execute(args("language" to text("английский")), "u1")

        assertEquals("английский", translator.language)
    }

    @Test
    fun orderStatusIsLevelZero() {
        assertEquals(0, OrderStatusTool(ScreenInspector(ScriptedDriver(browserTree()))).spec.level(EMPTY, STATE))
    }

    @Test
    fun orderStatusReadsScreen() = runBlocking {
        val tree = screenTree("ru.delivery", "Доставка", uiNode(text = "Заказ принят"), uiNode(text = "Курьер в пути"))
        val tool = OrderStatusTool(ScreenInspector(ScriptedDriver(tree)))

        val result = tool.execute(EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("Заказ принят"))
        assertTrue(tool.verify(EMPTY))
    }

    @Test
    fun orderStatusRefusesWhenNothingMatches() = runBlocking {
        val tree = screenTree("ru.delivery", "Доставка", uiNode(text = "Меню"))
        val tool = OrderStatusTool(ScreenInspector(ScriptedDriver(tree)))

        val result = tool.execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("no_status", result.failure)
        assertFalse(tool.verify(EMPTY))
    }

    @Test
    fun orderStatusReportsProtectedScreen() = runBlocking {
        val driver = ScriptedDriver(browserTree())
        driver.dumpOverride = DumpResult.Protected
        val result = OrderStatusTool(ScreenInspector(driver)).execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("nothing_visible", result.failure)
    }

    @Test
    fun shareScreenshotIsLevelZero() {
        assertEquals(0, ScreenShareTool(FakeCapture()).spec.level(EMPTY, STATE))
    }

    @Test
    fun shareScreenshotIsHonestAboutSending() = runBlocking {
        val capture = FakeCapture(CaptureResult.Frame("/tmp/shot.png", 1080, 2400, 2048L))
        val tool = ScreenShareTool(capture)

        val result = tool.execute(args("contact" to text("маме")), "u1")

        assertFalse(result.ok)
        assertEquals("send_not_configured", result.failure)
        assertTrue(result.message.contains("Telegram не подключён"))
        assertEquals("/tmp/shot.png", result.data["path"])
        assertTrue(tool.verify(EMPTY))
    }

    @Test
    fun shareScreenshotReportsBlankFrame() = runBlocking {
        val result = ScreenShareTool(FakeCapture(CaptureResult.Blank)).execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("blank_frame", result.failure)
    }

    @Test
    fun shareScreenshotReportsServiceUnavailable() = runBlocking {
        val result = ScreenShareTool(FakeCapture(CaptureResult.ServiceUnavailable)).execute(EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("service_unavailable", result.failure)
    }

    @Test
    fun shareScreenshotDescribesContact() {
        val tool = ScreenShareTool(FakeCapture())

        assertTrue(tool.describe(args("contact" to text("маме"))).contains("маме"))
    }
}
