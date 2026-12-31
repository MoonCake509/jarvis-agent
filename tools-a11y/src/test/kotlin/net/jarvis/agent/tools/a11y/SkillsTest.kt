package net.jarvis.agent.tools.a11y

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.FixedClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val WA = SkillPackages.WHATSAPP
private const val SET = SkillPackages.SETTINGS
private const val STORE = SkillPackages.PLAY_MARKET
private const val TAXI = SkillPackages.YANDEX_TAXI

private const val WA_SEARCH = "com.whatsapp:id/search"
private const val WA_ENTRY = "com.whatsapp:id/entry"
private const val WA_SEND = "com.whatsapp:id/send"
private const val WA_VOICE = "com.whatsapp:id/voice_note_btn"
private const val WA_VIDEO = "com.whatsapp:id/video_call_btn"
private const val STORE_SEARCH = "com.android.vending:id/search_bar"

private fun runnerFor(driver: ScreenDriver): SkillRunner {
    val clock = FixedClock()
    return SkillRunner(driver, clock, FakeSleeper(clock))
}

private fun chatList(): ScreenTree =
    screenTree(WA, "WhatsApp", uiNode(id = WA_SEARCH, text = "Поиск"), uiNode(text = "Мама"))

private fun searchScreen(contact: String): ScreenTree = screenTree(
    WA,
    "WhatsApp",
    uiNode(id = WA_SEARCH, text = contact, clickable = false, editable = true),
    uiNode(text = contact),
)

private fun chatScreen(contact: String, videoText: String = "Видеозвонок"): ScreenTree = screenTree(
    WA,
    "WhatsApp",
    uiNode(text = contact),
    uiNode(id = WA_ENTRY, text = "", clickable = false, editable = true),
    uiNode(id = WA_SEND, text = "Отправить"),
    uiNode(id = WA_VOICE, text = "Микрофон"),
    uiNode(id = WA_VIDEO, text = videoText),
)

private fun chatAfterSend(contact: String, text: String): ScreenTree = screenTree(
    WA,
    "WhatsApp",
    uiNode(text = contact),
    uiNode(text = text),
    uiNode(id = WA_ENTRY, text = "", clickable = false, editable = true),
    uiNode(id = WA_SEND, text = "Отправить"),
)

private fun whatsappDriver(contact: String, text: String): ScriptedDriver = ScriptedDriver(
    start = chatList(),
    onOpenApp = mapOf(WA to chatList()),
    onClickById = mapOf(
        WA_SEARCH to searchScreen(contact),
        WA_ENTRY to chatScreen(contact),
        WA_SEND to chatAfterSend(contact, text),
    ),
    onClickByText = mapOf(contact to chatScreen(contact)),
)

private fun settingsRoot(): ScreenTree = screenTree(
    SET,
    "Настройки",
    uiNode(text = "Цифровой баланс"),
    uiNode(text = "Экран"),
    uiNode(text = "Батарея"),
    uiNode(text = "Система и обновление"),
    uiNode(text = "Приложения"),
)

private fun settingsDriver(mode: SettingsMode, currentlyOn: Boolean): ScriptedDriver = ScriptedDriver(
    start = settingsRoot(),
    onOpenApp = mapOf(SET to settingsRoot()),
    onClickByText = mapOf(
        mode.path[0] to screenTree(SET, "Настройки", uiNode(text = mode.path[1])),
        mode.path[1] to screenTree(SET, "Настройки", uiNode(text = if (currentlyOn) mode.onText else mode.offText)),
        mode.offText to screenTree(SET, "Настройки", uiNode(text = mode.onText)),
        mode.onText to screenTree(SET, "Настройки", uiNode(text = mode.offText)),
    ),
)

private fun storeHome(): ScreenTree = screenTree(STORE, "Play Маркет", uiNode(id = STORE_SEARCH, text = "Поиск"))

private fun storeSearch(app: String): ScreenTree = screenTree(
    STORE,
    "Play Маркет",
    uiNode(id = STORE_SEARCH, text = app, clickable = false, editable = true),
    uiNode(text = app),
)

private fun appPage(app: String, action: String): ScreenTree =
    screenTree(STORE, "Play Маркет", uiNode(text = app), uiNode(text = action))

private fun appInstalled(app: String): ScreenTree =
    screenTree(STORE, "Play Маркет", uiNode(text = app), uiNode(text = "Открыть"))

class WhatsAppSkillsTest {

    @Test
    fun sendFinishesWhenMessageAppears() = runBlocking {
        val driver = whatsappDriver("Елена", "Буду в 8")

        val result = runnerFor(driver).run(Skills.whatsappSend("Елена", "Буду в 8"))

        assertTrue(result is SkillResult.Finished)
        assertTrue(driver.opened.contains(WA))
        assertTrue(driver.actions.any { it == "text:" + WA_ENTRY + "=Буду в 8" })
    }

    @Test
    fun sendRefusesWhenChatNameDoesNotMatch() = runBlocking {
        val driver = ScriptedDriver(
            start = chatList(),
            onOpenApp = mapOf(WA to chatList()),
            onClickById = mapOf(WA_SEARCH to searchScreen("Елена")),
            onClickByText = mapOf("Елена" to chatScreen("Ольга")),
        )

        val result = runnerFor(driver).run(Skills.whatsappSend("Елена", "Буду в 8"))

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).step.contains("Елена"))
    }

    @Test
    fun sendRefusesWhenMessageDoesNotAppear() = runBlocking {
        val driver = ScriptedDriver(
            start = chatList(),
            onOpenApp = mapOf(WA to chatList()),
            onClickById = mapOf(
                WA_SEARCH to searchScreen("Елена"),
                WA_ENTRY to chatScreen("Елена"),
                WA_SEND to chatScreen("Елена"),
            ),
            onClickByText = mapOf("Елена" to chatScreen("Елена")),
        )

        val result = runnerFor(driver).run(Skills.whatsappSend("Елена", "Буду в 8"))

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("на экране нет"))
    }

    @Test
    fun sendRefusesWhenAppIsMissing() = runBlocking {
        val driver = ScriptedDriver(start = chatList())

        val result = runnerFor(driver).run(Skills.whatsappSend("Елена", "Буду в 8"))

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("не найдено"))
    }

    @Test
    fun replyWorksInOpenChat() = runBlocking {
        val driver = ScriptedDriver(
            start = chatScreen("Елена"),
            onClickById = mapOf(
                WA_ENTRY to chatScreen("Елена"),
                WA_SEND to chatAfterSend("Елена", "Да, договорились"),
            ),
        )

        val result = runnerFor(driver).run(Skills.whatsappReply(null, "Да, договорились"))

        assertTrue(result is SkillResult.Finished)
        assertTrue(driver.opened.isEmpty())
    }

    @Test
    fun replyRefusesWhenChatIsNotOpen() = runBlocking {
        val driver = ScriptedDriver(start = chatList())

        val result = runnerFor(driver).run(Skills.whatsappReply(null, "Да"))

        assertTrue(result is SkillResult.Failed)
        assertTrue(Skills.whatsappReply(null, "Да").fallback.contains("Открой нужный чат"))
    }

    @Test
    fun replyWithContactOpensChat() = runBlocking {
        val driver = whatsappDriver("Елена", "Да, договорились")

        val result = runnerFor(driver).run(Skills.whatsappReply("Елена", "Да, договорились"))

        assertTrue(result is SkillResult.Finished)
        assertTrue(driver.opened.contains(WA))
    }

    @Test
    fun voiceMessageFinishes() = runBlocking {
        val driver = ScriptedDriver(
            start = chatList(),
            onOpenApp = mapOf(WA to chatList()),
            onClickById = mapOf(WA_SEARCH to searchScreen("Елена")),
            onClickByText = mapOf("Елена" to chatScreen("Елена")),
            onLongClickById = mapOf(
                WA_VOICE to screenTree(WA, "WhatsApp", uiNode(text = "Елена"), uiNode(text = "Голосовое сообщение")),
            ),
        )

        val result = runnerFor(driver).run(Skills.voiceMessage("Елена"))

        assertTrue(result is SkillResult.Finished)
        assertTrue(driver.actions.any { it == "long:" + WA_VOICE })
    }

    @Test
    fun voiceMessageRefusesWhenNothingSent() = runBlocking {
        val driver = ScriptedDriver(
            start = chatList(),
            onOpenApp = mapOf(WA to chatList()),
            onClickById = mapOf(WA_SEARCH to searchScreen("Елена")),
            onClickByText = mapOf("Елена" to chatScreen("Елена")),
        )

        val result = runnerFor(driver).run(Skills.voiceMessage("Елена"))

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("Голосовое"))
    }

    @Test
    fun videoCallFinishes() = runBlocking {
        val driver = ScriptedDriver(
            start = chatList(),
            onOpenApp = mapOf(WA to chatList()),
            onClickById = mapOf(
                WA_SEARCH to searchScreen("Елена"),
                WA_VIDEO to screenTree(WA, "WhatsApp", uiNode(text = "Звонок"), uiNode(text = "Елена")),
            ),
            onClickByText = mapOf("Елена" to chatScreen("Елена")),
        )

        val result = runnerFor(driver).run(Skills.videoCall("Елена"))

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun videoCallRefusesWhenCallDoesNotStart() = runBlocking {
        val driver = ScriptedDriver(
            start = chatList(),
            onOpenApp = mapOf(WA to chatList()),
            onClickById = mapOf(WA_SEARCH to searchScreen("Елена")),
            onClickByText = mapOf("Елена" to chatScreen("Елена", videoText = "Камера")),
        )

        val result = runnerFor(driver).run(Skills.videoCall("Елена"))

        assertTrue(result is SkillResult.Failed)
    }

    @Test
    fun whatsappSkillsUseWhatsAppPackages() {
        assertEquals(SkillPackages.WHATSAPP_SET, Skills.whatsappSend("Елена", "x").packages)
        assertEquals(SkillPackages.WHATSAPP_SET, Skills.whatsappReply(null, "x").packages)
        assertEquals(SkillPackages.WHATSAPP_SET, Skills.voiceMessage("Елена").packages)
        assertEquals(SkillPackages.WHATSAPP_SET, Skills.videoCall("Елена").packages)
    }

    @Test
    fun whatsappSendChecksMessageOnScreen() {
        val skill = Skills.whatsappSend("Елена", "Буду в 8")

        assertTrue(skill.steps.last() is Step.AssertText)
        assertEquals("Буду в 8", (skill.steps.last() as Step.AssertText).text)
    }

    @Test
    fun sendSearchesByKeyButSpeaksContact() {
        val skill = Skills.whatsappSend("Елене", "Буду в 8", "елен")

        assertEquals("елен", skill.steps.filterIsInstance<Step.SetText>().first().value)
        assertTrue(skill.success.contains("Елене"))
        assertTrue(skill.fallback.contains("Елене"))
    }

    @Test
    fun replyWithContactSearchesByKey() {
        val skill = Skills.whatsappReply("маме Вале", "Да", "мама вал")

        assertEquals("мама вал", skill.steps.filterIsInstance<Step.SetText>().first().value)
        assertTrue(skill.fallback.contains("маме Вале"))
    }

    @Test
    fun skillsWithoutKeySearchByContact() {
        assertEquals("Елена", Skills.voiceMessage("Елена").steps.filterIsInstance<Step.SetText>().first().value)
        assertEquals("Елена", Skills.videoCall("Елена").steps.filterIsInstance<Step.SetText>().first().value)
    }

    // --- Блок 17: точное совпадение названия чата и вопрос-выбор ---

    private fun searchResults(vararg rows: String): ScreenTree = screenTree(
        WA,
        "WhatsApp",
        uiNode(id = WA_SEARCH, text = "", clickable = false, editable = true),
        *rows.map { uiNode(text = it) }.toTypedArray(),
    )

    @Test
    fun exactChatWinsOverGroupAbove() = runBlocking {
        val driver = ScriptedDriver(
            start = chatList(),
            onOpenApp = mapOf(WA to chatList()),
            onClickById = mapOf(
                WA_SEARCH to searchResults("Подарок для Елены", "Елена"),
                WA_ENTRY to chatScreen("Елена"),
            ),
            onClickByText = mapOf(
                "Подарок для Елены" to chatScreen("Подарок для Елены"),
                "Елена" to chatScreen("Елена"),
            ),
        )

        val result = runnerFor(driver).run(Skills.whatsappSend("Елене", "Буду в 8", "елен"))

        assertTrue("ожидалось выполнение, получено: " + result, result is SkillResult.Finished)
        assertTrue(driver.actions.any { it == "click:Елена" })
        assertTrue(driver.actions.none { it == "click:Подарок для Елены" })
        assertTrue(driver.typed.contains(WA_ENTRY to "Буду в 8"))
    }

    @Test
    fun partialMatchesAskWhichChatToOpen() = runBlocking {
        val driver = ScriptedDriver(
            start = chatList(),
            onOpenApp = mapOf(WA to chatList()),
            onClickById = mapOf(WA_SEARCH to searchResults("Подарок для Елены", "Елена Петровна")),
            onClickByText = mapOf("Подарок для Елены" to chatScreen("Подарок для Елены")),
        )

        val result = runnerFor(driver).run(Skills.whatsappSend("Елене", "Буду в 8", "елен"))

        assertTrue("ожидался вопрос-выбор, получено: " + result, result is SkillResult.Ambiguous)
        val ask = result as SkillResult.Ambiguous
        assertEquals(listOf("Подарок для Елены", "Елена Петровна"), ask.options)
        assertEquals(listOf(1L, 2L), ask.optionIds)
        assertTrue(ask.question.contains("Точного чата «Елене» нет"))
        assertTrue(ask.question.contains("Подарок для Елены"))
        assertTrue(ask.question.contains("Елена Петровна"))
        assertTrue(driver.actions.none { it.startsWith("click:Подарок") || it == "click:Елена Петровна" })
        assertTrue(driver.typed.none { it.first == WA_ENTRY })
    }

    @Test
    fun severalExactChatsAskWhichOne() = runBlocking {
        val driver = ScriptedDriver(
            start = chatList(),
            onOpenApp = mapOf(WA to chatList()),
            onClickById = mapOf(WA_SEARCH to searchResults("Елена", "Елене")),
            onClickByText = mapOf("Елена" to chatScreen("Елена")),
        )

        val result = runnerFor(driver).run(Skills.whatsappSend("Елене", "Буду в 8", "елен"))

        assertTrue("ожидался вопрос-выбор, получено: " + result, result is SkillResult.Ambiguous)
        assertEquals(listOf("Елена", "Елене"), (result as SkillResult.Ambiguous).options)
        assertTrue(driver.actions.none { it == "click:Елена" })
    }

    @Test
    fun chosenVariantOpensSelectedChat() = runBlocking {
        val driver = ScriptedDriver(
            start = chatList(),
            onOpenApp = mapOf(WA to chatList()),
            onClickById = mapOf(
                WA_SEARCH to searchResults("Подарок для Елены", "Елена Петровна"),
                WA_ENTRY to chatScreen("Елена Петровна"),
            ),
            onClickByText = mapOf(
                "Подарок для Елены" to chatScreen("Подарок для Елены"),
                "Елена Петровна" to chatScreen("Елена Петровна"),
            ),
        )

        val result = runnerFor(driver).run(
            Skills.whatsappSend("Елене", "Буду в 8", "елен", chosen = "Елена Петровна"),
        )

        assertTrue("ожидалось выполнение, получено: " + result, result is SkillResult.Finished)
        assertTrue(driver.actions.any { it == "click:Елена Петровна" })
        assertTrue(driver.actions.none { it == "click:Подарок для Елены" })
        assertTrue(driver.typed.contains(WA_ENTRY to "Буду в 8"))
    }

    @Test
    fun noMatchingChatFailsWithoutSending() = runBlocking {
        val driver = ScriptedDriver(
            start = chatList(),
            onOpenApp = mapOf(WA to chatList()),
            onClickById = mapOf(
                WA_SEARCH to searchResults("Мама"),
                WA_ENTRY to chatScreen("Мама"),
            ),
        )

        val result = runnerFor(driver).run(Skills.whatsappSend("Елене", "Буду в 8", "елен"))

        assertTrue("ожидался отказ, получено: " + result, result is SkillResult.Failed)
        val failed = result as SkillResult.Failed
        assertTrue(failed.reason.contains("не нашёл чат"))
        assertTrue(failed.step.contains("Елене"))
        assertTrue(driver.actions.none { it == "click:Мама" })
        assertTrue(driver.typed.none { it.first == WA_ENTRY })
    }

    @Test
    fun chatNamesMatchExactlyNotByPiece() {
        assertTrue(ChatNames.exact("Елена", "елен"))
        assertTrue(ChatNames.exact("Елена", "Елена"))
        assertFalse(ChatNames.exact("Подарок для Елены", "елен"))
        assertTrue(ChatNames.partial("Подарок для Елены", "елен"))
        assertTrue(ChatNames.exact("Мама Валя", "мама вал"))
        assertFalse(ChatNames.exact("Мама Валя 2", "мама вал"))
    }
}

class SettingsSkillsTest {

    @Test
    fun sleepModeTurnsOn() = runBlocking {
        val driver = settingsDriver(SettingsMode.SLEEP, currentlyOn = false)

        val result = runnerFor(driver).run(Skills.settingsMode(SettingsMode.SLEEP, on = true))

        assertTrue(result is SkillResult.Finished)
        assertTrue(result.tree().hasText(SettingsMode.SLEEP.onText))
    }

    @Test
    fun sleepModeTurnsOff() = runBlocking {
        val driver = settingsDriver(SettingsMode.SLEEP, currentlyOn = true)

        val result = runnerFor(driver).run(Skills.settingsMode(SettingsMode.SLEEP, on = false))

        assertTrue(result is SkillResult.Finished)
        assertTrue(result.tree().hasText(SettingsMode.SLEEP.offText))
    }

    @Test
    fun workModeTurnsOn() = runBlocking {
        val driver = settingsDriver(SettingsMode.WORK, currentlyOn = false)

        val result = runnerFor(driver).run(Skills.settingsMode(SettingsMode.WORK, on = true))

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun readingModeTurnsOn() = runBlocking {
        val driver = settingsDriver(SettingsMode.READING, currentlyOn = false)

        val result = runnerFor(driver).run(Skills.settingsMode(SettingsMode.READING, on = true))

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun fontSizeChanges() = runBlocking {
        val driver = settingsDriver(SettingsMode.FONT, currentlyOn = false)

        val result = runnerFor(driver).run(Skills.settingsMode(SettingsMode.FONT, on = true))

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun alreadyInStateDoesNotClick() = runBlocking {
        val driver = settingsDriver(SettingsMode.READING, currentlyOn = true)

        val result = runnerFor(driver).run(Skills.settingsMode(SettingsMode.READING, on = true))

        assertTrue(result is SkillResult.Finished)
        assertEquals(2, driver.actions.count { it.startsWith("click:") })
    }

    @Test
    fun pathNotFoundIsHonest() = runBlocking {
        val driver = ScriptedDriver(start = settingsRoot(), onOpenApp = mapOf(SET to settingsRoot()))

        val result = runnerFor(driver).run(Skills.settingsMode(SettingsMode.SLEEP, on = true))

        assertTrue(result is SkillResult.Failed)
        assertTrue(Skills.settingsMode(SettingsMode.SLEEP, on = true).fallback.contains("не найден"))
    }

    @Test
    fun settingsSkillsUseSettingsPackages() {
        val skill = Skills.settingsMode(SettingsMode.SLEEP, on = true)

        assertEquals(SkillPackages.SETTINGS_SET, skill.packages)
        assertTrue(skill.steps.first() is Step.OpenApp)
    }

    @Test
    fun modesAreFoundByKey() {
        assertEquals(SettingsMode.SLEEP, SettingsMode.byKey("sleep"))
        assertEquals(SettingsMode.WORK, SettingsMode.byKey("WORK"))
        assertNull(SettingsMode.byKey("unknown"))
    }

    @Test
    fun successMessageNamesState() {
        assertTrue(Skills.settingsMode(SettingsMode.READING, on = true).success.contains("включён"))
        assertTrue(Skills.settingsMode(SettingsMode.READING, on = false).success.contains("выключен"))
    }
}

class StoreSkillsTest {

    private fun installDriver(app: String, action: String, after: ScreenTree): ScriptedDriver = ScriptedDriver(
        start = storeHome(),
        onOpenApp = mapOf(STORE to storeHome()),
        onClickById = mapOf(STORE_SEARCH to storeSearch(app)),
        onClickByText = mapOf(app to appPage(app, action), action to after),
    )

    @Test
    fun installFinishesWhenOpenAppears() = runBlocking {
        val driver = installDriver("Калькулятор", "Установить", appInstalled("Калькулятор"))

        val result = runnerFor(driver).run(Skills.storeInstall("Калькулятор"))

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun installRefusesWhenResultIsNotVisible() = runBlocking {
        val driver = installDriver("Калькулятор", "Установить", appPage("Калькулятор", "Установить"))

        val result = runnerFor(driver).run(Skills.storeInstall("Калькулятор"))

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("Открыть"))
    }

    @Test
    fun updateFinishesWhenOpenAppears() = runBlocking {
        val driver = installDriver("Калькулятор", "Обновить", appInstalled("Калькулятор"))

        val result = runnerFor(driver).run(Skills.storeUpdate("Калькулятор"))

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun uninstallConfirmsAndChecks() = runBlocking {
        val driver = ScriptedDriver(
            start = storeHome(),
            onOpenApp = mapOf(STORE to storeHome()),
            onClickById = mapOf(STORE_SEARCH to storeSearch("Калькулятор")),
            onClickByText = mapOf(
                "Калькулятор" to appPage("Калькулятор", "Удалить"),
                "Удалить" to screenTree(STORE, "Play Маркет", uiNode(text = "ОК")),
                "ОК" to screenTree(STORE, "Play Маркет", uiNode(text = "Установить")),
            ),
        )

        val result = runnerFor(driver).run(Skills.storeUninstall("Калькулятор"))

        assertTrue(result is SkillResult.Finished)
        assertEquals(1, Skills.storeUninstall("Калькулятор").attempts)
    }

    @Test
    fun clearCacheGoesThroughSettings() = runBlocking {
        val driver = ScriptedDriver(
            start = settingsRoot(),
            onOpenApp = mapOf(SET to settingsRoot()),
            onClickByText = mapOf(
                "Приложения" to screenTree(SET, "Настройки", uiNode(text = "Калькулятор")),
                "Калькулятор" to screenTree(SET, "Настройки", uiNode(text = "Хранилище")),
                "Хранилище" to screenTree(SET, "Настройки", uiNode(text = "Очистить кэш")),
                "Очистить кэш" to screenTree(SET, "Настройки", uiNode(text = "Кэш: 0")),
            ),
        )

        val result = runnerFor(driver).run(Skills.storeClearCache("Калькулятор"))

        assertTrue(result is SkillResult.Finished)
        assertEquals(SkillPackages.SETTINGS_SET, Skills.storeClearCache("Калькулятор").packages)
    }

    @Test
    fun searchOnlyDoesNotInstall() = runBlocking {
        val driver = ScriptedDriver(
            start = storeHome(),
            onOpenApp = mapOf(STORE to storeHome()),
            onClickById = mapOf(STORE_SEARCH to storeSearch("Калькулятор")),
            onClickByText = mapOf("Калькулятор" to appPage("Калькулятор", "Установить")),
        )

        val result = runnerFor(driver).run(Skills.storeSearchOnly("Калькулятор"))

        assertTrue(result is SkillResult.Finished)
        assertFalse(driver.actions.any { it == "click:Установить" })
    }

    @Test
    fun storeSkillsUseStorePackages() {
        assertEquals(SkillPackages.STORE_SET, Skills.storeInstall("x").packages)
        assertEquals(SkillPackages.STORE_SET, Skills.storeUpdate("x").packages)
        assertEquals(SkillPackages.STORE_SET, Skills.storeUninstall("x").packages)
        assertEquals(SkillPackages.STORE_SET, Skills.storeSearchOnly("x").packages)
    }

    @Test
    fun stateChangingStoreSkillsCheckResult() {
        assertTrue(Skills.storeInstall("x").steps.last() is Step.AssertText)
        assertTrue(Skills.storeUpdate("x").steps.last() is Step.AssertText)
        assertTrue(Skills.storeUninstall("x").steps.last() is Step.AssertText)
        assertTrue(Skills.storeClearCache("x").steps.last() is Step.AssertText)
    }
}

class OrderAndSystemSkillsTest {

    private fun taxiDriver(): ScriptedDriver = ScriptedDriver(
        start = screenTree(TAXI, "Яндекс Go", uiNode(text = "Куда")),
        onOpenApp = mapOf(TAXI to screenTree(TAXI, "Яндекс Go", uiNode(text = "Куда"))),
        onClickByText = mapOf(
            "Куда" to screenTree(
                TAXI,
                "Яндекс Go",
                uiNode(text = "Куда", editable = true, clickable = false),
                uiNode(text = "Заказать"),
            ),
            "Заказать" to screenTree(TAXI, "Яндекс Go", uiNode(text = "Оплата"), uiNode(text = "Картой")),
        ),
    )

    @Test
    fun taxiStopsAtPaymentScreen() = runBlocking {
        val driver = taxiDriver()

        val result = runnerFor(driver).run(Skills.orderTaxi("домой"))

        assertTrue(result is SkillResult.Finished)
        assertTrue(result.tree().hasText("Оплата"))
        assertTrue(Skills.orderTaxi("домой").success.contains("платишь ты"))
    }

    @Test
    fun taxiRefusesWhenPaymentScreenIsMissing() = runBlocking {
        val driver = ScriptedDriver(
            start = screenTree(TAXI, "Яндекс Go", uiNode(text = "Куда")),
            onOpenApp = mapOf(TAXI to screenTree(TAXI, "Яндекс Go", uiNode(text = "Куда"))),
            onClickByText = mapOf(
                "Куда" to screenTree(
                    TAXI,
                    "Яндекс Go",
                    uiNode(text = "Куда", editable = true, clickable = false),
                    uiNode(text = "Заказать"),
                ),
            ),
        )

        val result = runnerFor(driver).run(Skills.orderTaxi("домой"))

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("Оплата"))
    }

    @Test
    fun taxiUsesTaxiPackages() {
        assertEquals(SkillPackages.TAXI_SET, Skills.orderTaxi("домой").packages)
    }

    @Test
    fun onlyTaxiIsConfigured() {
        assertTrue(OrderKind.CONFIGURED.contains(OrderKind.TAXI))
        assertFalse(OrderKind.CONFIGURED.contains(OrderKind.PIZZA))
        assertEquals(OrderKind.DELIVERY, OrderKind.byKey("delivery"))
        assertNull(OrderKind.byKey("unknown"))
    }

    @Test
    fun systemUpdateOpensScreen() = runBlocking {
        val driver = ScriptedDriver(
            start = settingsRoot(),
            onOpenApp = mapOf(SET to settingsRoot()),
            onClickByText = mapOf(
                "Система и обновление" to screenTree(SET, "Настройки", uiNode(text = "Обновление системы")),
                "Обновление системы" to screenTree(
                    SET,
                    "Настройки",
                    uiNode(text = "Обновление"),
                    uiNode(text = "Текущая версия 9.0"),
                ),
            ),
        )

        val result = runnerFor(driver).run(Skills.systemUpdate())

        assertTrue(result is SkillResult.Finished)
        assertFalse(driver.actions.any { it.contains("Обновить") && it.startsWith("click:") })
    }

    @Test
    fun systemUpdateRefusesWhenPathIsMissing() = runBlocking {
        val driver = ScriptedDriver(start = settingsRoot(), onOpenApp = mapOf(SET to settingsRoot()))

        val result = runnerFor(driver).run(Skills.systemUpdate())

        assertTrue(result is SkillResult.Failed)
        assertEquals(1, Skills.systemUpdate().attempts)
    }

    @Test
    fun batteryUsageOpensList() = runBlocking {
        val driver = ScriptedDriver(
            start = settingsRoot(),
            onOpenApp = mapOf(SET to settingsRoot()),
            onClickByText = mapOf(
                "Батарея" to screenTree(SET, "Настройки", uiNode(text = "Расход заряда")),
                "Расход заряда" to screenTree(
                    SET,
                    "Настройки",
                    uiNode(text = "Расход заряда"),
                    uiNode(text = "Telegram 12%"),
                    uiNode(text = "YouTube 8%"),
                ),
            ),
        )

        val result = runnerFor(driver).run(Skills.batteryUsage())

        assertTrue(result is SkillResult.Finished)
        assertTrue(result.tree().hasText("Telegram 12%"))
    }

    @Test
    fun batteryUsageRefusesWhenPathIsMissing() = runBlocking {
        val driver = ScriptedDriver(start = settingsRoot(), onOpenApp = mapOf(SET to settingsRoot()))

        val result = runnerFor(driver).run(Skills.batteryUsage())

        assertTrue(result is SkillResult.Failed)
    }
}

class SkillPackagesTest {

    @Test
    fun telegramIsRecognized() {
        assertTrue(SkillPackages.isTelegram("org.telegram.messenger"))
        assertTrue(SkillPackages.isTelegram("org.thunderdog.challegram"))
        assertFalse(SkillPackages.isTelegram("com.whatsapp"))
    }

    @Test
    fun whitelistsDoNotOverlap() {
        assertFalse(SkillPackages.WHATSAPP_SET.contains(SkillPackages.PLAY_MARKET))
        assertFalse(SkillPackages.STORE_SET.contains(SkillPackages.SETTINGS))
        assertNotNull(SkillPackages.SETTINGS_SET)
    }
}

private fun SkillResult.tree(): ScreenTree = (this as SkillResult.Finished).tree!!
