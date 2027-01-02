package net.jarvis.agent

import net.jarvis.agent.widget.MicWidgetContract
import net.jarvis.agent.widget.MicWidgetIntents
import net.jarvis.agent.widget.VoiceCaptureActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Блок 14: контракт виджета, его манифест и ресурсы 1x1. */
class MicWidgetContractTest {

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

    private fun Element.all(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { index -> nodes.item(index) as Element }
    }

    private fun Element.android(name: String): String =
        getAttributeNS("http://schemas.android.com/apk/res/android", name)

    private fun Element.nameAttr(): String =
        android("name").ifEmpty { getAttribute("name") }

    private fun resolveName(raw: String): String =
        if (raw.startsWith(".")) "net.jarvis.agent" + raw else raw

    @Test
    fun widgetClickSpecTargetsCaptureActivity() {
        val spec = MicWidgetIntents.clickSpec()

        assertEquals(MicWidgetContract.CAPTURE_ACTION, spec.action)
        assertEquals(VoiceCaptureActivity::class.java.name, spec.activityClassName)
        assertEquals(VoiceCaptureActivity::class.java.name, MicWidgetContract.CAPTURE_ACTIVITY_NAME)
        assertEquals(MicWidgetContract.REQUEST_CODE_CAPTURE, spec.requestCode)
        assertTrue("PendingIntent должен быть immutable", spec.pendingIntentFlags and 0x04000000 != 0)
        assertTrue("PendingIntent должен обновляться", spec.pendingIntentFlags and 0x08000000 != 0)
    }

    @Test
    fun widgetUsesMicLayoutAndButton() {
        assertEquals(R.layout.mic_widget, MicWidgetContract.LAYOUT_RES)
        assertEquals(R.id.widget_mic, MicWidgetContract.BUTTON_ID)
        assertEquals(R.string.widget_mic_content_description, MicWidgetContract.MIC_CONTENT_DESCRIPTION_RES)
        assertTrue(R.layout.mic_widget != 0)
        assertTrue(R.id.widget_mic != 0)
        assertTrue(R.string.widget_mic_content_description != 0)
    }

    @Test
    fun manifestDeclaresWidgetProviderAndCaptureActivity() {
        val manifest = parse("src/main/AndroidManifest.xml")

        val receiver = manifest.all("receiver").firstOrNull {
            resolveName(it.android("name")) == "net.jarvis.agent.widget.MicWidgetProvider"
        }
        assertNotNull("Провайдер виджета должен быть объявлен", receiver)
        receiver!!
        assertEquals("true", receiver.android("exported"))
        assertEquals("@string/widget_label", receiver.android("label"))
        assertTrue(
            receiver.all("action").any {
                it.android("name") == "android.appwidget.action.APPWIDGET_UPDATE"
            },
        )
        val metadata = receiver.all("meta-data").firstOrNull {
            it.android("name") == "android.appwidget.provider"
        }
        assertNotNull("meta-data провайдера виджета", metadata)
        assertEquals("@xml/mic_widget_info", metadata!!.android("resource"))

        val activity = manifest.all("activity").firstOrNull {
            resolveName(it.android("name")) == "net.jarvis.agent.widget.VoiceCaptureActivity"
        }
        assertNotNull("Прозрачная capture activity должна быть объявлена", activity)
        activity!!
        assertEquals("true", activity.android("exported")) // Блок 18: intent-filter ASSIST требует exported=true
        assertEquals("true", activity.android("excludeFromRecents"))
        assertEquals("true", activity.android("noHistory"))
        assertEquals("singleTop", activity.android("launchMode"))
        assertEquals("@style/Theme.Jarvis.Capture", activity.android("theme"))
        assertEquals("net.jarvis.agent.voicecapture", activity.android("taskAffinity"))
        assertEquals(
            "активность захвата должна требовать наше signature-разрешение (блок 21, H2)",
            "net.jarvis.agent.permission.START_VOICE_CAPTURE",
            activity.android("permission"),
        )
    }

    @Test
    fun widgetInfoIsOneByOneHomeScreenWidget() {
        val info = parse("src/main/res/xml/mic_widget_info.xml")

        assertEquals("appwidget-provider", info.tagName)
        assertEquals("@layout/mic_widget", info.android("initialLayout"))
        assertEquals("@layout/mic_widget", info.android("previewLayout"))
        assertEquals("@drawable/ic_widget_mic", info.android("previewImage"))
        assertEquals("@string/widget_description", info.android("description"))
        assertEquals("1", info.android("targetCellWidth"))
        assertEquals("1", info.android("targetCellHeight"))
        assertEquals("40dp", info.android("minWidth"))
        assertEquals("40dp", info.android("minHeight"))
        assertEquals("0", info.android("updatePeriodMillis"))
        assertEquals("home_screen", info.android("widgetCategory"))
        assertEquals("none", info.android("resizeMode"))
    }

    @Test
    fun widgetLayoutHasSingleMicButton() {
        val layout = parse("src/main/res/layout/mic_widget.xml")
        assertEquals("FrameLayout", layout.tagName)
        assertEquals("@drawable/widget_background", layout.android("background"))

        val images = layout.all("ImageView")
        assertEquals("В виджете должна быть одна кнопка-микрофон", 1, images.size)
        val button = images.single()
        assertEquals("@+id/widget_mic", button.android("id"))
        assertEquals("@string/widget_mic_content_description", button.android("contentDescription"))
        assertEquals("@drawable/ic_widget_mic", button.android("src"))
        assertEquals("@drawable/widget_mic_button", button.android("background"))

        assertTrue(moduleFile("src/main/res/drawable/ic_widget_mic.xml").exists())
        assertTrue(moduleFile("src/main/res/drawable/widget_background.xml").exists())
        assertTrue(moduleFile("src/main/res/drawable/widget_mic_button.xml").exists())
    }

    @Test
    fun captureThemeIsTranslucent() {
        val themes = parse("src/main/res/values/themes.xml")
        val capture = themes.all("style").firstOrNull {
            it.nameAttr() == "Theme.Jarvis.Capture"
        }
        assertNotNull("Прозрачная тема capture activity", capture)
        assertEquals("android:Theme.Translucent.NoTitleBar", capture!!.getAttribute("parent"))
        val items = capture.all("item").associate { it.nameAttr() to it.textContent.trim() }
        assertEquals("@android:color/transparent", items["android:windowBackground"])
        assertEquals("true", items["android:windowIsTranslucent"])
        assertEquals("false", items["android:backgroundDimEnabled"])
    }

    @Test
    fun widgetStringsAreHonest() {
        val strings = parse("src/main/res/values/strings.xml").all("string").associate {
            it.nameAttr() to it.textContent.trim()
        }

        assertEquals("Джарвис — микрофон", strings["widget_label"])
        assertEquals("Джарвис: голосовая команда", strings["widget_mic_content_description"])
        assertTrue(strings["widget_description"]?.isNotBlank() == true)
        assertTrue(strings["widget_mic_unavailable"]?.contains("Открой") == true)
        assertTrue(strings["widget_mic_unavailable"]?.contains("разреши") == true)
        assertTrue(strings["widget_stt_unavailable"]?.contains("Открой") == true)
    }
}
