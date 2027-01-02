package net.jarvis.agent.tools.a11y

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Блок 20, ADR-110: сопоставление узла снимка с живым узлом. У строк списка
 * один id на все строки, поэтому без границ нужную строку не отличить.
 */
class NodeMatchTest {

    private fun row(id: String, top: Int): UiNode =
        UiNode(id = id, clickable = true, left = 0, top = top, right = 1080, bottom = top + 220)

    private fun live(id: String, top: Int, text: String = ""): LiveNode =
        LiveNode(id = id, text = text, left = 0, top = top, right = 1080, bottom = top + 220)

    @Test
    fun boundsTellApartRowsWithTheSameId() {
        val wanted = row("com.whatsapp:id/row_root", 420)

        assertTrue(NodeMatch.withBounds(wanted, live("com.whatsapp:id/row_root", 420)))
        assertFalse(NodeMatch.withBounds(wanted, live("com.whatsapp:id/row_root", 200)))
    }

    @Test
    fun identityNeedsEveryNonEmptyField() {
        val wanted = UiNode(id = "id/pay", text = "Оплатить")

        assertTrue(NodeMatch.identity(wanted, LiveNode(id = "id/pay", text = "Оплатить")))
        assertFalse(NodeMatch.identity(wanted, LiveNode(id = "id/pay", text = "Отмена")))
        assertFalse(NodeMatch.identity(wanted, LiveNode(id = "id/other", text = "Оплатить")))
    }

    @Test
    fun nodeWithoutFieldsIsNotRecognised() {
        val wanted = UiNode()

        assertFalse(NodeMatch.recognisable(wanted))
        assertFalse(NodeMatch.identity(wanted, LiveNode(id = "id/pay", text = "Оплатить")))
        assertFalse(NodeMatch.any(wanted, LiveNode(id = "id/pay")))
    }

    @Test
    fun nodeWithoutBoundsIsMatchedByFieldsOnly() {
        val wanted = UiNode(id = "id/pay", text = "Оплатить")

        assertFalse(NodeMatch.withBounds(wanted, LiveNode(id = "id/pay", text = "Оплатить")))
        assertTrue(NodeMatch.identity(wanted, LiveNode(id = "id/pay", text = "Оплатить")))
    }

    @Test
    fun legacyRuleMatchesByOneField() {
        val wanted = UiNode(id = "id/pay", text = "Оплатить")

        assertTrue(NodeMatch.any(wanted, LiveNode(id = "id/pay", text = "Отмена")))
        assertTrue(NodeMatch.any(wanted, LiveNode(id = "id/other", text = "Оплатить")))
        assertFalse(NodeMatch.any(wanted, LiveNode(id = "id/other", text = "Отмена")))
    }

    @Test
    fun descriptionIsComparedCaseInsensitively() {
        assertTrue(NodeMatch.identity(UiNode(description = "Отправить"), LiveNode(description = "отправить")))
    }
}