package net.jarvis.agent.tools.a11y

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.FixedClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Блок 20, ADR-110: название чата лежит внутри нажимаемой строки, а не на ней
 * самой. У всех строк один id, поэтому в симуляции строки различаются
 * границами, а нажатие проверяется по границам нажатого узла.
 */
class WhatsAppNestedRowsTest {

    private companion object {
        const val WA = SkillPackages.WHATSAPP
        const val SEARCH = "com.whatsapp:id/search"
        const val ROW = "com.whatsapp:id/row_root"
        const val NAME = "com.whatsapp:id/conversations_row_contact_name"
        const val PREVIEW = "com.whatsapp:id/conversations_row_text_preview"
        const val ENTRY = "com.whatsapp:id/entry"
        const val SEND = "com.whatsapp:id/send"
    }

    /** Строка списка: нажимаемый контейнер и вложенные узлы имени и сообщения. */
    private fun row(top: Int, name: String, preview: String, ownDescription: String = ""): List<UiNode> = listOf(
        UiNode(
            id = ROW,
            description = ownDescription,
            clickable = true,
            left = 0,
            top = top,
            right = 1080,
            bottom = top + 220,
        ),
        UiNode(id = NAME, text = name, left = 160, top = top + 24, right = 760, bottom = top + 84),
        UiNode(id = PREVIEW, text = preview, left = 160, top = top + 100, right = 980, bottom = top + 160),
    )

    private fun results(vararg rows: List<UiNode>): ScreenTree =
        screenTree(
            WA,
            "WhatsApp",
            uiNode(id = SEARCH, text = "", clickable = false, editable = true),
            *rows.flatMap { it }.toTypedArray(),
        )

    private fun chatList(): ScreenTree =
        screenTree(WA, "WhatsApp", uiNode(id = SEARCH, text = "Поиск"), uiNode(text = "Мама"))

    private fun chatScreen(contact: String): ScreenTree = screenTree(
        WA,
        "WhatsApp",
        uiNode(text = contact),
        uiNode(id = ENTRY, text = "", clickable = false, editable = true),
        uiNode(id = SEND, text = "Отправить"),
    )

    private fun afterSend(contact: String, text: String): ScreenTree = screenTree(
        WA,
        "WhatsApp",
        uiNode(text = contact),
        uiNode(text = text),
        uiNode(id = ENTRY, text = "", clickable = false, editable = true),
        uiNode(id = SEND, text = "Отправить"),
    )

    private fun runner(driver: ScreenDriver): SkillRunner {
        val clock = FixedClock()
        return SkillRunner(driver, clock, FakeSleeper(clock))
    }

    @Test
    fun nameInsideRowOpensThatRowAndNotTheGroupAbove() = runBlocking {
        val groupRow = row(200, "Подарок для Елены", "Скинемся?")
        val contactRow = row(420, "Елена", "Буду в 8")
        val driver = ScriptedDriver(
            start = chatList(),
            onOpenApp = mapOf(WA to chatList()),
            onClickById = mapOf(
                SEARCH to results(groupRow, contactRow),
                ENTRY to chatScreen("Елена"),
                SEND to afterSend("Елена", "Буду в 8"),
            ),
            onClickByBounds = mapOf(
                boundsKey(groupRow.first()) to chatScreen("Подарок для Елены"),
                boundsKey(contactRow.first()) to chatScreen("Елена"),
            ),
        )

        val result = runner(driver).run(Skills.whatsappSend("Елене", "Буду в 8", "елен"))

        assertTrue("ожидалось выполнение, получено: " + result, result is SkillResult.Finished)
        assertTrue("нажата строка «Елена»", driver.clicked.any { it.id == ROW && it.top == 420 })
        assertFalse("строка группы не нажималась", driver.clicked.any { it.id == ROW && it.top == 200 })
        assertTrue(driver.typed.contains(ENTRY to "Буду в 8"))
    }

    @Test
    fun rowWithConcatenatedOwnLabelStillMatchesInnerName() = runBlocking {
        val contactRow = row(200, "Елена", "Буду в 8", ownDescription = "Елена, 14:32, Буду в 8")
        val driver = ScriptedDriver(
            start = chatList(),
            onOpenApp = mapOf(WA to chatList()),
            onClickById = mapOf(
                SEARCH to results(contactRow),
                ENTRY to chatScreen("Елена"),
                SEND to afterSend("Елена", "Буду в 8"),
            ),
            onClickByBounds = mapOf(boundsKey(contactRow.first()) to chatScreen("Елена")),
        )

        val result = runner(driver).run(Skills.whatsappSend("Елене", "Буду в 8", "елен"))

        assertTrue("ожидалось выполнение, получено: " + result, result is SkillResult.Finished)
        assertTrue(driver.clicked.any { it.id == ROW && it.top == 200 })
    }

    @Test
    fun twoNestedRowsWithTheSameNameAskWhichOne() = runBlocking {
        val first = row(200, "Елена", "Привет")
        val second = row(420, "Елене", "Буду в 8")
        val driver = ScriptedDriver(
            start = chatList(),
            onOpenApp = mapOf(WA to chatList()),
            onClickById = mapOf(SEARCH to results(first, second)),
        )

        val result = runner(driver).run(Skills.whatsappSend("Елене", "Буду в 8", "елен"))

        assertTrue("ожидался вопрос-выбор, получено: " + result, result is SkillResult.Ambiguous)
        val ask = result as SkillResult.Ambiguous
        assertEquals(listOf("Елена", "Елене"), ask.options)
        assertTrue(driver.clicked.none { it.id == ROW })
    }

    @Test
    fun chosenVariantOpensNestedRowByItsInnerName() = runBlocking {
        val groupRow = row(200, "Подарок для Елены", "Скинемся?")
        val contactRow = row(420, "Елена Петровна", "Буду в 8")
        val driver = ScriptedDriver(
            start = chatList(),
            onOpenApp = mapOf(WA to chatList()),
            onClickById = mapOf(
                SEARCH to results(groupRow, contactRow),
                ENTRY to chatScreen("Елена Петровна"),
                SEND to afterSend("Елена Петровна", "Буду в 8"),
            ),
            onClickByBounds = mapOf(
                boundsKey(groupRow.first()) to chatScreen("Подарок для Елены"),
                boundsKey(contactRow.first()) to chatScreen("Елена Петровна"),
            ),
        )

        val result = runner(driver).run(
            Skills.whatsappSend("Елене", "Буду в 8", "елен", chosen = "Елена Петровна"),
        )

        assertTrue("ожидалось выполнение, получено: " + result, result is SkillResult.Finished)
        assertTrue(driver.clicked.any { it.id == ROW && it.top == 420 })
        assertFalse(driver.clicked.any { it.id == ROW && it.top == 200 })
    }

    @Test
    fun nestedRowsWithoutTheNameFailWithoutSending() = runBlocking {
        val other = row(200, "Мама", "Позвони")
        val driver = ScriptedDriver(
            start = chatList(),
            onOpenApp = mapOf(WA to chatList()),
            onClickById = mapOf(SEARCH to results(other)),
        )

        val result = runner(driver).run(Skills.whatsappSend("Елене", "Буду в 8", "елен"))

        assertTrue("ожидался отказ, получено: " + result, result is SkillResult.Failed)
        assertTrue((result as SkillResult.Failed).reason.contains("не нашёл чат"))
        assertTrue(driver.clicked.none { it.id == ROW })
        assertTrue(driver.typed.none { it.first == ENTRY })
    }
}