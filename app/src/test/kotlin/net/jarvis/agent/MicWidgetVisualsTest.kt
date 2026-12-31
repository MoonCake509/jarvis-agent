package net.jarvis.agent

import net.jarvis.agent.widget.MicWidgetContract
import net.jarvis.agent.widget.MicWidgetState
import net.jarvis.agent.widget.MicWidgetViewCall
import net.jarvis.agent.widget.MicWidgetViewMethod
import net.jarvis.agent.widget.MicWidgetViews
import net.jarvis.agent.widget.MicWidgetVisuals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Блок 15: цвета, иконки и вызовы RemoteViews для каждого состояния виджета. */
class MicWidgetVisualsTest {

    private fun moduleFile(rel: String): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (true) {
            val direct = File(dir, rel)
            if (direct.exists()) return direct
            val fromRoot = File(dir, "app/" + rel)
            if (fromRoot.exists()) return fromRoot
            val parent = dir.parentFile ?: break
            if (parent == dir) break
            dir = parent
        }
        throw AssertionError("Не найден файл " + rel + " от " + System.getProperty("user.dir"))
    }

    private fun parse(rel: String): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        return factory.newDocumentBuilder().parse(moduleFile(rel)).documentElement
    }

    private fun Element.android(name: String): String =
        getAttributeNS("http://schemas.android.com/apk/res/android", name)

    private fun Element.all(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { index -> nodes.item(index) as Element }
    }

    private fun solidOf(drawableRel: String): String =
        parse(drawableRel).all("solid").single().android("color")

    private fun strings(): Map<String, String> =
        parse("src/main/res/values/strings.xml").all("string").associate {
            it.getAttribute("name") to it.textContent.trim()
        }

    @Test
    fun idleVisualIsDarkTileWithMic() {
        val visual = MicWidgetVisuals.of(MicWidgetState.IDLE)

        assertEquals(R.drawable.widget_background, visual.rootBackgroundRes)
        assertEquals(R.drawable.widget_mic_button, visual.buttonBackgroundRes)
        assertEquals(R.drawable.ic_widget_mic, visual.iconRes)
        assertEquals(R.string.widget_mic_content_description, visual.contentDescriptionRes)
    }

    @Test
    fun listeningVisualIsAccentTileWithWaveIcon() {
        val visual = MicWidgetVisuals.of(MicWidgetState.LISTENING)

        assertEquals(R.drawable.widget_background_listening, visual.rootBackgroundRes)
        assertEquals(R.drawable.widget_mic_button_listening, visual.buttonBackgroundRes)
        assertEquals(R.drawable.ic_widget_mic_listening, visual.iconRes)
        assertEquals(R.string.widget_mic_content_description_listening, visual.contentDescriptionRes)
        assertNotEquals(MicWidgetVisuals.IDLE.rootBackgroundRes, visual.rootBackgroundRes)
        assertNotEquals(MicWidgetVisuals.IDLE.buttonBackgroundRes, visual.buttonBackgroundRes)
        assertNotEquals(MicWidgetVisuals.IDLE.iconRes, visual.iconRes)
        assertNotEquals(MicWidgetVisuals.IDLE.contentDescriptionRes, visual.contentDescriptionRes)
    }

    @Test
    fun errorVisualIsRedTileWithMic() {
        val visual = MicWidgetVisuals.of(MicWidgetState.ERROR)

        assertEquals(R.drawable.widget_background_error, visual.rootBackgroundRes)
        assertEquals(R.drawable.widget_mic_button_error, visual.buttonBackgroundRes)
        assertEquals(R.drawable.ic_widget_mic, visual.iconRes)
        assertEquals(R.string.widget_mic_content_description_error, visual.contentDescriptionRes)
        assertNotEquals(MicWidgetVisuals.IDLE.rootBackgroundRes, visual.rootBackgroundRes)
        assertNotEquals(MicWidgetVisuals.LISTENING.rootBackgroundRes, visual.rootBackgroundRes)
    }

    @Test
    fun everyStateHasItsOwnTileBackground() {
        val tiles = MicWidgetState.values().map { MicWidgetVisuals.of(it).rootBackgroundRes }

        assertEquals(MicWidgetState.values().size, tiles.toSet().size)
        assertEquals(MicWidgetState.values().size, MicWidgetState.values().map { MicWidgetVisuals.of(it).buttonBackgroundRes }.toSet().size)
    }

    @Test
    fun remoteViewsCallsDescribeListeningState() {
        val visual = MicWidgetVisuals.of(MicWidgetState.LISTENING)

        assertEquals(
            listOf(
                MicWidgetViewCall(
                    viewId = MicWidgetContract.ROOT_ID,
                    method = MicWidgetViewMethod.SET_BACKGROUND_RESOURCE,
                    resourceRes = R.drawable.widget_background_listening,
                ),
                MicWidgetViewCall(
                    viewId = MicWidgetContract.BUTTON_ID,
                    method = MicWidgetViewMethod.SET_BACKGROUND_RESOURCE,
                    resourceRes = R.drawable.widget_mic_button_listening,
                ),
                MicWidgetViewCall(
                    viewId = MicWidgetContract.BUTTON_ID,
                    method = MicWidgetViewMethod.SET_IMAGE_RESOURCE,
                    resourceRes = R.drawable.ic_widget_mic_listening,
                ),
            ),
            MicWidgetViews.calls(visual),
        )
    }

    @Test
    fun everyStateCallsRemoteViewsOnContractViewsOnly() {
        val allowed = setOf(MicWidgetContract.ROOT_ID, MicWidgetContract.BUTTON_ID)
        MicWidgetState.values().forEach { state ->
            val calls = MicWidgetViews.calls(MicWidgetVisuals.of(state))
            assertEquals("Состояние " + state + ": три вызова RemoteViews", 3, calls.size)
            assertTrue("Состояние " + state + ": только id из контракта", calls.all { it.viewId in allowed })
            assertTrue(
                "Состояние " + state + ": фон плитки, фон кнопки и иконка",
                calls.count { it.method == MicWidgetViewMethod.SET_BACKGROUND_RESOURCE } == 2 &&
                    calls.count { it.method == MicWidgetViewMethod.SET_IMAGE_RESOURCE } == 1,
            )
        }
    }

    @Test
    fun stateDrawablesExistAndUseStateColors() {
        assertEquals("#0B0D10", solidOf("src/main/res/drawable/widget_background.xml"))
        assertEquals("#14171C", solidOf("src/main/res/drawable/widget_mic_button.xml"))
        assertEquals("#1F6FEB", solidOf("src/main/res/drawable/widget_background_listening.xml"))
        assertEquals("#3B82F6", solidOf("src/main/res/drawable/widget_mic_button_listening.xml"))
        assertEquals("#B3261E", solidOf("src/main/res/drawable/widget_background_error.xml"))
        assertEquals("#D93025", solidOf("src/main/res/drawable/widget_mic_button_error.xml"))
        assertTrue(moduleFile("src/main/res/drawable/ic_widget_mic_listening.xml").exists())
    }

    @Test
    fun listeningIconIsWaveAndIdleIconIsMic() {
        val idle = parse("src/main/res/drawable/ic_widget_mic.xml").all("path").single()
        val listening = parse("src/main/res/drawable/ic_widget_mic_listening.xml").all("path").single()

        assertNotEquals(idle.android("pathData"), listening.android("pathData"))
        assertEquals("#FFFFFF", listening.android("fillColor"))
        assertEquals("#E8EAED", idle.android("fillColor"))
    }

    @Test
    fun stringsDescribeListeningAndError() {
        val strings = strings()

        assertEquals("Джарвис: голосовая команда", strings["widget_mic_content_description"])
        assertEquals("Джарвис: слушаю", strings["widget_mic_content_description_listening"])
        assertEquals("Джарвис: микрофон недоступен", strings["widget_mic_content_description_error"])
    }

    @Test
    fun layoutRootAndButtonMatchContractIds() {
        val layout = parse("src/main/res/layout/mic_widget.xml")

        assertEquals("@+id/widget_root", layout.android("id"))
        val image = layout.all("ImageView").single()
        assertEquals("@+id/widget_mic", image.android("id"))
        assertEquals("@drawable/widget_background", layout.android("background"))
        assertEquals("@drawable/widget_mic_button", image.android("background"))
        assertEquals("@drawable/ic_widget_mic", image.android("src"))
    }
}
