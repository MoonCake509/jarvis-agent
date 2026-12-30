package net.jarvis.agent.tools.a11y

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.FixedClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val PKG = "com.whatsapp"

private fun testSkill(
    steps: List<Step>,
    packages: Set<String> = setOf(PKG),
    timeoutMillis: Long = 30_000L,
    attempts: Int = 2,
): Skill = Skill(
    id = "test.skill",
    title = "тестовый навык",
    description = "проверка движка",
    packages = packages,
    steps = steps,
    timeoutMillis = timeoutMillis,
    attempts = attempts,
)

private fun runnerOf(
    driver: ScreenDriver,
    clock: FixedClock = FixedClock(),
    control: SkillControl = SkillControl(),
    session: SkillSession = SkillSession(),
): SkillRunner = SkillRunner(driver, clock, FakeSleeper(clock), control, session)

class SkillRunnerTest {

    @Test
    fun finishedRunsEveryStep() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "Оплатить")))

        val result = runnerOf(driver).run(testSkill(listOf(Step.AssertText("Оплатить"), Step.Back)))

        assertTrue(result is SkillResult.Finished)
        assertEquals(1, (result as SkillResult.Finished).log.count { it.startsWith("попытка") })
        assertTrue(driver.actions.contains("back"))
    }

    @Test
    fun clickByIdMovesToNextScreen() = runBlocking {
        val first = screenTree(PKG, "WhatsApp", uiNode(id = "id:next", text = "Дальше"))
        val second = screenTree(PKG, "WhatsApp", uiNode(text = "Готово"))
        val driver = ScriptedDriver(first, onClickById = mapOf("id:next" to second))

        val result = runnerOf(driver).run(testSkill(listOf(Step.ClickById("id:next"), Step.AssertText("Готово"))))

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun clickByTextMovesToNextScreen() = runBlocking {
        val first = screenTree(PKG, "WhatsApp", uiNode(text = "Оплатить"))
        val second = screenTree(PKG, "WhatsApp", uiNode(text = "Оплачено"))
        val driver = ScriptedDriver(first, onClickByText = mapOf("Оплатить" to second))

        val result = runnerOf(driver).run(testSkill(listOf(Step.ClickByText("Оплатить"), Step.AssertText("Оплачено"))))

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun clickOnMissingNodeFailsWithStepName() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "Другое")))

        val result = runnerOf(driver).run(testSkill(listOf(Step.ClickByText("Оплатить")), attempts = 1))

        assertTrue(result is SkillResult.Failed)
        val failed = result as SkillResult.Failed
        assertTrue(failed.step.contains("Оплатить"))
        assertTrue(failed.reason.contains("не нашёл"))
    }

    @Test
    fun retriesAreLimitedByAttempts() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "Другое")))

        val result = runnerOf(driver).run(testSkill(listOf(Step.ClickByText("Оплатить")), attempts = 3))

        assertTrue(result is SkillResult.Failed)
        assertEquals(3, (result as SkillResult.Failed).log.count { it.startsWith("попытка") })
    }

    @Test
    fun singleAttemptDoesNotRetry() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "Другое")))

        val result = runnerOf(driver).run(testSkill(listOf(Step.AssertText("Нет")), attempts = 1))

        assertTrue(result is SkillResult.Failed)
        assertEquals(1, (result as SkillResult.Failed).log.count { it.startsWith("попытка") })
    }

    @Test
    fun secondAttemptSucceedsAfterFirstFails() = runBlocking {
        val start = screenTree(PKG, "WhatsApp", uiNode(id = "id:send", text = "Отправить"))
        val after = screenTree(PKG, "WhatsApp", uiNode(text = "Сообщение"))
        val driver = ScriptedDriver(start, onClickById = mapOf("id:send" to after))
        driver.failOnce += "id:send"

        val result = runnerOf(driver).run(
            testSkill(listOf(Step.ClickById("id:send"), Step.AssertText("Сообщение")), attempts = 2),
        )

        assertTrue(result is SkillResult.Finished)
        assertEquals(2, driver.actions.count { it == "click:id:send" })
    }

    @Test
    fun waitForPollsUntilTextAppears() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "Загрузка")))
        var seen = 0
        driver.onDump = {
            seen++
            if (seen >= 3) driver.current = screenTree(PKG, "WhatsApp", uiNode(text = "Готово"))
        }

        val result = runnerOf(driver).run(testSkill(listOf(Step.WaitFor(text = "Готово", timeoutMillis = 5_000L))))

        assertTrue(result is SkillResult.Finished)
        assertTrue(seen >= 3)
    }

    @Test
    fun waitForByIdIsSupported() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(id = "id:entry", text = "Поле")))

        val result = runnerOf(driver).run(testSkill(listOf(Step.WaitFor(id = "id:entry", timeoutMillis = 1_000L))))

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun waitForTimesOutHonestly() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "Загрузка")))

        val result = runnerOf(driver).run(
            testSkill(listOf(Step.WaitFor(text = "Готово", timeoutMillis = 1_000L)), attempts = 1),
        )

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("не дождался"))
    }

    @Test
    fun skillTimeoutStopsRun() = runBlocking {
        val clock = FixedClock()
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "x")))

        val result = runnerOf(driver, clock).run(
            testSkill(listOf(Step.Delay(1_000L), Step.AssertText("x")), timeoutMillis = 500L),
        )

        assertTrue(result is SkillResult.Timeout)
    }

    @Test
    fun cancelStopsSkillDuringWait() = runBlocking {
        val control = SkillControl()
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "Загрузка")))
        driver.onDump = { control.cancel() }

        val result = runnerOf(driver, control = control).run(
            testSkill(listOf(Step.WaitFor(text = "Готово", timeoutMillis = 5_000L)), attempts = 1),
        )

        assertTrue(result is SkillResult.Cancelled)
    }

    @Test
    fun cancelWithoutRunningSkillReturnsFalse() {
        val control = SkillControl()

        assertFalse(control.cancel())
        assertFalse(control.isRunning())
        assertFalse(control.isCancelled())
    }

    @Test
    fun controlIsFinishedAfterRun() = runBlocking {
        val control = SkillControl()
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "x")))

        runnerOf(driver, control = control).run(testSkill(listOf(Step.AssertText("x"))))

        assertFalse(control.isRunning())
    }

    @Test
    fun sessionIsClosedAfterRun() = runBlocking {
        val session = SkillSession()
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "x")))

        runnerOf(driver, session = session).run(testSkill(listOf(Step.AssertText("x"))))

        assertEquals(SessionMode.CLOSED, session.mode())
    }

    @Test
    fun serviceUnavailableIsReported() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "x")))
        driver.dumpOverride = DumpResult.ServiceUnavailable

        val result = runnerOf(driver).run(testSkill(listOf(Step.AssertText("x"))))

        assertTrue(result is SkillResult.ServiceUnavailable)
    }

    @Test
    fun foreignPackageIsNotAllowed() = runBlocking {
        val driver = ScriptedDriver(screenTree("com.other", "Чужое", uiNode(text = "x")))

        val result = runnerOf(driver).run(testSkill(listOf(Step.AssertText("x"))))

        assertTrue(result is SkillResult.NotAllowed)
        assertEquals("com.other", (result as SkillResult.NotAllowed).packageName)
    }

    @Test
    fun openAppOutsideWhitelistIsRefused() = runBlocking {
        val start = screenTree(PKG, "WhatsApp", uiNode(text = "x"))
        val driver = ScriptedDriver(start, onOpenApp = mapOf("com.other" to start))

        val result = runnerOf(driver).run(testSkill(listOf(Step.OpenApp("com.other"))))

        assertTrue(result is SkillResult.NotAllowed)
        assertTrue(driver.opened.isEmpty())
    }

    @Test
    fun openAppNotFoundIsHonest() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "x")))

        val result = runnerOf(driver).run(testSkill(listOf(Step.OpenApp(PKG)), attempts = 1))

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("не найдено"))
    }

    @Test
    fun setTextInsertsAndVerifies() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(id = "id:entry", text = "", editable = true)))

        val result = runnerOf(driver).run(
            testSkill(listOf(Step.SetText(value = "привет", id = "id:entry"), Step.AssertText("привет"))),
        )

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun setTextFailsWhenTextDoesNotAppear() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(id = "id:entry", text = "", editable = true)))
        driver.ignoreSetText = true

        val result = runnerOf(driver).run(
            testSkill(listOf(Step.SetText(value = "привет", id = "id:entry")), attempts = 1),
        )

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("не вставился"))
    }

    @Test
    fun setTextRefusesNonEditableField() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(id = "id:entry", text = "Поле", editable = false)))

        val result = runnerOf(driver).run(
            testSkill(listOf(Step.SetText(value = "привет", id = "id:entry")), attempts = 1),
        )

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("не принимает текст"))
    }

    @Test
    fun setTextUsesFirstEditableWhenNoTarget() = runBlocking {
        val driver = ScriptedDriver(
            screenTree(
                PKG,
                "WhatsApp",
                uiNode(text = "Заголовок"),
                uiNode(id = "id:input", text = "", editable = true, clickable = false),
            ),
        )

        val result = runnerOf(driver).run(testSkill(listOf(Step.SetText(value = "привет"), Step.AssertText("привет"))))

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun setTextByTextTarget() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "Такси", uiNode(text = "Куда", editable = true)))

        val result = runnerOf(driver).run(
            testSkill(listOf(Step.SetText(value = "дом", text = "Куда"), Step.AssertText("дом"))),
        )

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun assertTextFailsWhenMissing() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "Другое")))

        val result = runnerOf(driver).run(testSkill(listOf(Step.AssertText("Нет")), attempts = 1))

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("на экране нет"))
    }

    @Test
    fun assertNotTextPassesWhenAbsent() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "Другое")))

        val result = runnerOf(driver).run(testSkill(listOf(Step.AssertNotText("Оплатить"))))

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun assertNotTextFailsWhenPresent() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "Оплатить")))

        val result = runnerOf(driver).run(testSkill(listOf(Step.AssertNotText("Оплатить")), attempts = 1))

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("всё ещё есть"))
    }

    @Test
    fun backMovesToPreviousScreen() = runBlocking {
        val first = screenTree(PKG, "WhatsApp", uiNode(text = "Первый"))
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "Второй")), onBack = first)

        val result = runnerOf(driver).run(testSkill(listOf(Step.Back, Step.AssertText("Первый"))))

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun swipeScrollsScreen() = runBlocking {
        val next = screenTree(PKG, "WhatsApp", uiNode(text = "Ниже"))
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "Выше")), onScroll = next)

        val result = runnerOf(driver).run(testSkill(listOf(Step.Swipe(), Step.AssertText("Ниже"))))

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun swipeByIdUsesNode() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(id = "id:list", text = "Список", scrollable = true)))

        val result = runnerOf(driver).run(testSkill(listOf(Step.Swipe(id = "id:list"))))

        assertTrue(result is SkillResult.Finished)
        assertTrue(driver.actions.contains("scroll:id:list"))
    }

    @Test
    fun delayStepSleeps() = runBlocking {
        val clock = FixedClock()
        val sleeper = FakeSleeper(clock)
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "x")))
        val runner = SkillRunner(driver, clock, sleeper)

        runner.run(testSkill(listOf(Step.Delay(1_500L))))

        assertTrue(sleeper.slept >= 1_500L)
    }

    @Test
    fun toggleToClicksWhenStateDiffers() = runBlocking {
        val off = screenTree(PKG, "Настройки", uiNode(text = "Выключено"))
        val on = screenTree(PKG, "Настройки", uiNode(text = "Включено"))
        val driver = ScriptedDriver(off, onClickByText = mapOf("Выключено" to on))

        val result = runnerOf(driver).run(
            testSkill(listOf(Step.ToggleTo(onText = "Включено", offText = "Выключено", on = true)), attempts = 1),
        )

        assertTrue(result is SkillResult.Finished)
        assertEquals(1, driver.actions.count { it.startsWith("click:") })
    }

    @Test
    fun toggleToDoesNotClickWhenAlreadyInState() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "Настройки", uiNode(text = "Включено")))

        val result = runnerOf(driver).run(
            testSkill(listOf(Step.ToggleTo(onText = "Включено", offText = "Выключено", on = true)), attempts = 1),
        )

        assertTrue(result is SkillResult.Finished)
        assertTrue(driver.actions.none { it.startsWith("click:") })
    }

    @Test
    fun toggleToFailsWhenSwitchMissing() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "Настройки", uiNode(text = "Другое")))

        val result = runnerOf(driver).run(
            testSkill(listOf(Step.ToggleTo(onText = "Включено", offText = "Выключено", on = true)), attempts = 1),
        )

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("не нашёл переключатель"))
    }

    @Test
    fun toggleToFailsWhenStateDoesNotChange() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "Настройки", uiNode(text = "Выключено")))

        val result = runnerOf(driver).run(
            testSkill(listOf(Step.ToggleTo(onText = "Включено", offText = "Выключено", on = true)), attempts = 1),
        )

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("не переключилось"))
    }

    @Test
    fun longClickByIdMovesScreen() = runBlocking {
        val start = screenTree(PKG, "WhatsApp", uiNode(id = "id:mic", text = "Микрофон"))
        val next = screenTree(PKG, "WhatsApp", uiNode(text = "Голосовое"))
        val driver = ScriptedDriver(start, onLongClickById = mapOf("id:mic" to next))

        val result = runnerOf(driver).run(
            testSkill(listOf(Step.LongClick(id = "id:mic"), Step.AssertText("Голосовое"))),
        )

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun longClickByTextMovesScreen() = runBlocking {
        val start = screenTree(PKG, "WhatsApp", uiNode(text = "Микрофон"))
        val next = screenTree(PKG, "WhatsApp", uiNode(text = "Голосовое"))
        val driver = ScriptedDriver(start, onClickByText = mapOf("Микрофон" to next))

        val result = runnerOf(driver).run(
            testSkill(listOf(Step.LongClick(text = "Микрофон"), Step.AssertText("Голосовое"))),
        )

        assertTrue(result is SkillResult.Finished)
    }

    @Test
    fun longClickFailureKeepsReason() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(id = "id:mic", text = "Микрофон")))
        driver.longClickResult = ActionResult.Failed("система не отреагировала")

        val result = runnerOf(driver).run(testSkill(listOf(Step.LongClick(id = "id:mic")), attempts = 1))

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("не отреагировала"))
    }

    @Test
    fun protectedScreenFailsAssert() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "x")))
        driver.dumpOverride = DumpResult.Protected

        val result = runnerOf(driver).run(testSkill(listOf(Step.AssertText("x")), attempts = 1))

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("защищённое окно"))
    }

    @Test
    fun dumpFailureKeepsReason() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "x")))
        driver.dumpOverride = DumpResult.Failed("окно недоступно")

        val result = runnerOf(driver).run(testSkill(listOf(Step.AssertText("x")), attempts = 1))

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("окно недоступно"))
    }

    @Test
    fun clickFailureKeepsReason() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "Оплатить")))
        driver.clickResult = ActionResult.Failed("система не отреагировала")

        val result = runnerOf(driver).run(testSkill(listOf(Step.ClickByText("Оплатить")), attempts = 1))

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("не отреагировала"))
    }

    @Test
    fun clickOnVanishedNodeIsReported() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "Оплатить")))
        driver.clickResult = ActionResult.NotFound

        val result = runnerOf(driver).run(testSkill(listOf(Step.ClickByText("Оплатить")), attempts = 1))

        assertTrue(result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("исчез"))
    }

    @Test
    fun stepTitlesAreHumanReadable() {
        assertEquals("нажать «Оплатить»", Step.ClickByText("Оплатить").title())
        assertEquals("нажать на элемент id:send", Step.ClickById("id:send").title())
        assertEquals("дождаться «Оплатить»", Step.WaitFor(text = "Оплатить").title())
        assertEquals("вернуться назад", Step.Back.title())
        assertEquals("вставить текст", Step.SetText(value = "x").title())
        assertEquals("подождать", Step.Delay(10L).title())
        assertEquals("открыть приложение com.whatsapp", Step.OpenApp(PKG).title())
    }

    @Test
    fun finishedKeepsFinalTree() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "x")))

        val result = runnerOf(driver).run(testSkill(listOf(Step.AssertText("x"))))

        assertEquals(PKG, (result as SkillResult.Finished).tree?.packageName)
    }

    @Test
    fun logRecordsStepTitles() = runBlocking {
        val driver = ScriptedDriver(screenTree(PKG, "WhatsApp", uiNode(text = "Оплатить")))

        val result = runnerOf(driver).run(testSkill(listOf(Step.AssertText("Оплатить"))))

        val log = (result as SkillResult.Finished).log
        assertTrue(log.any { it.contains("Оплатить") })
    }
}

class GuardedScreenDriverTest {

    private val tree = screenTree(PKG, "WhatsApp", uiNode(id = "id:send", text = "Отправить"))

    @Test
    fun dumpIsRefusedWithoutSession() = runBlocking {
        val guarded = GuardedScreenDriver(ScriptedDriver(tree), SkillSession())

        val result = guarded.dump()

        assertTrue(result is DumpResult.Failed)
        assertTrue((result as DumpResult.Failed).reason.contains("только внутри навыка"))
    }

    @Test
    fun readSessionAllowsDumpButNotActions() = runBlocking {
        val session = SkillSession()
        session.openRead()
        val guarded = GuardedScreenDriver(ScriptedDriver(tree), session)

        assertTrue(guarded.dump() is DumpResult.Tree)
        assertTrue(guarded.click(tree.nodes.first()) is ActionResult.NotAllowed)
        assertTrue(guarded.back() is ActionResult.NotAllowed)
    }

    @Test
    fun actSessionBlocksForeignPackage() = runBlocking {
        val session = SkillSession()
        session.openAct(setOf("com.other"))
        val guarded = GuardedScreenDriver(ScriptedDriver(tree), session)

        val result = guarded.dump()

        assertTrue(result is DumpResult.NotAllowed)
    }

    @Test
    fun actSessionAllowsWhitelistedPackage() = runBlocking {
        val session = SkillSession()
        session.openAct(setOf(PKG))
        val guarded = GuardedScreenDriver(ScriptedDriver(tree), session)

        assertTrue(guarded.dump() is DumpResult.Tree)
        assertTrue(guarded.click(tree.nodes.first()) is ActionResult.Done)
    }

    @Test
    fun openAppOutsideWhitelistIsRefused() = runBlocking {
        val session = SkillSession()
        session.openAct(setOf(PKG))
        val guarded = GuardedScreenDriver(ScriptedDriver(tree), session)

        assertTrue(guarded.openApp("com.other") is ActionResult.NotAllowed)
    }

    @Test
    fun closedSessionRefusesOpenApp() = runBlocking {
        val guarded = GuardedScreenDriver(ScriptedDriver(tree), SkillSession())

        assertTrue(guarded.openApp(PKG) is ActionResult.NotAllowed)
    }

    @Test
    fun sessionModesAreReported() {
        val session = SkillSession()
        assertEquals(SessionMode.CLOSED, session.mode())
        session.openRead()
        assertEquals(SessionMode.READ, session.mode())
        assertFalse(session.allowsActions())
        session.openAct(setOf(PKG))
        assertEquals(SessionMode.ACT, session.mode())
        assertTrue(session.allowsActions())
        assertTrue(session.allows(PKG))
        assertFalse(session.allows("com.other"))
        session.close()
        assertEquals(SessionMode.CLOSED, session.mode())
    }
}

class ScreenTreeTest {

    @Test
    fun byTextPrefersClickableNode() {
        val tree = screenTree(
            PKG,
            "WhatsApp",
            uiNode(id = "id:search", text = "Елена", clickable = false, editable = true),
            uiNode(text = "Елена"),
        )

        assertEquals("", tree.byText("Елена")?.id)
    }

    @Test
    fun byTextFallsBackToAnyNode() {
        val tree = screenTree(PKG, "WhatsApp", uiNode(text = "Елена", clickable = false))

        assertEquals("Елена", tree.byText("Елена")?.text)
    }

    @Test
    fun byIdIgnoresEmptyIds() {
        val tree = screenTree(PKG, "WhatsApp", uiNode(text = "Пусто"))

        assertEquals(null, tree.byId(""))
    }

    @Test
    fun textsSkipEmptyLabels() {
        val tree = screenTree(PKG, "WhatsApp", uiNode(id = "id:empty"), uiNode(text = "Строка"))

        assertEquals(listOf("Строка"), tree.texts())
    }

    @Test
    fun nodeLabelUsesDescriptionWhenTextIsEmpty() {
        val node = uiNode(description = "Отправить")

        assertEquals("Отправить", node.label)
    }

    @Test
    fun nodeCenterIsMiddleOfBounds() {
        val node = UiNode(left = 10, top = 20, right = 30, bottom = 40)

        assertEquals(20, node.centerX)
        assertEquals(30, node.centerY)
    }
}
