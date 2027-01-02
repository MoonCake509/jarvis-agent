package net.jarvis.agent

import net.jarvis.agent.assistant.AssistantRoleText
import net.jarvis.agent.widget.JarvisTileState
import net.jarvis.agent.widget.MicWidgetState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Блок 18: роль ассистента и плитка быстрых настроек. */
class AssistantTileContractTest {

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
        throw AssertionError("Не найден файл " + rel)
    }

    private fun manifest(): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        return factory.newDocumentBuilder().parse(moduleFile("src/main/AndroidManifest.xml")).documentElement
    }

    private fun Element.all(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { index -> nodes.item(index) as Element }
    }

    private fun Element.android(name: String): String =
        getAttributeNS("http://schemas.android.com/apk/res/android", name)

    private fun find(tag: String, name: String): Element? =
        manifest().all(tag).firstOrNull { it.android("name") == name }

    @Test
    fun captureActivityHandlesAssistIntent() {
        val activity = find("activity", "net.jarvis.agent.widget.VoiceCaptureActivity")
        assertNotNull("нужна activity голосового захвата", activity)
        assertEquals("true", activity!!.android("exported"))
        val actions = activity.all("action").map { it.android("name") }
        assertTrue("нужен ACTION_ASSIST", actions.contains("android.intent.action.ASSIST"))
        val categories = activity.all("category").map { it.android("name") }
        assertTrue("нужна категория DEFAULT", categories.contains("android.intent.category.DEFAULT"))
    }

    @Test
    fun captureActivityDoesNotRequireSignaturePermission() {
        // Блок 22 (ADR-129): signature-разрешение не пускало SystemUI к роли ассистента.
        assertNull(
            "разрешение START_VOICE_CAPTURE больше не объявляется",
            find("permission", "net.jarvis.agent.permission.START_VOICE_CAPTURE"),
        )
        val activity = find("activity", "net.jarvis.agent.widget.VoiceCaptureActivity")
        assertNotNull("нужна activity голосового захвата", activity)
        assertTrue(
            "на activity не должно быть разрешения: доступ решает VoiceCaptureGate",
            activity!!.android("permission").isEmpty(),
        )
    }

    @Test
    fun quickSettingsTileIsDeclared() {
        val service = find("service", "net.jarvis.agent.widget.JarvisTileService")
        assertNotNull("нужна служба плитки", service)
        assertEquals("true", service!!.android("exported"))
        assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", service.android("permission"))
        val actions = service.all("action").map { it.android("name") }
        assertTrue(actions.contains("android.service.quicksettings.action.QS_TILE"))
    }

    @Test
    fun tileServiceStartsSameCapture() {
        val text = moduleFile("src/main/kotlin/net/jarvis/agent/widget/JarvisTileService.kt").readText()
        assertTrue(text.contains("MicWidgetIntents.captureIntent"))
        assertTrue(text.contains("startActivityAndCollapse"))
        assertTrue(text.contains("MicWidgetController.read"))
    }

    @Test
    fun tileStateFollowsCapture() {
        assertEquals(JarvisTileState.STATE_ACTIVE, JarvisTileState.tileState(MicWidgetState.LISTENING))
        assertEquals(JarvisTileState.STATE_INACTIVE, JarvisTileState.tileState(MicWidgetState.IDLE))
        assertEquals(JarvisTileState.STATE_INACTIVE, JarvisTileState.tileState(MicWidgetState.ERROR))
    }

    @Test
    fun assistantRoleTextIsHonest() {
        assertEquals(AssistantRoleText.UNAVAILABLE, AssistantRoleText.status(available = false, held = false))
        assertEquals(AssistantRoleText.HELD, AssistantRoleText.status(available = true, held = true))
        assertEquals(AssistantRoleText.NOT_HELD, AssistantRoleText.status(available = true, held = false))
        assertNotEquals(AssistantRoleText.HELD, AssistantRoleText.NOT_HELD)
    }
}
