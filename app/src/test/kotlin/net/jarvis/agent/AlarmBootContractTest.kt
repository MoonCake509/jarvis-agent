package net.jarvis.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Блок 17: манифест полноценного будильника и восстановления до разблокировки. */
class AlarmBootContractTest {

    private fun manifest(): Element {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (true) {
            val direct = File(dir, "src/main/AndroidManifest.xml")
            if (direct.exists()) break
            val fromRoot = File(dir, "app/src/main/AndroidManifest.xml")
            if (fromRoot.exists()) return factory(fromRoot)
            val parent = dir.parentFile ?: break
            if (parent == dir) break
            dir = parent
        }
        return factory(File(dir, "src/main/AndroidManifest.xml"))
    }

    private fun factory(file: File): Element {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = true
        return f.newDocumentBuilder().parse(file).documentElement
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
    fun bootReceiverRunsBeforeUnlock() {
        val receiver = find("receiver", "net.jarvis.agent.tools.local.android.BootReceiver")
        assertNotNull("BootReceiver должен быть в манифесте", receiver)
        assertEquals("true", receiver!!.android("directBootAware"))
        val actions = receiver.all("action").map { it.android("name") }
        assertTrue("нужен BOOT_COMPLETED", actions.contains("android.intent.action.BOOT_COMPLETED"))
        assertTrue("нужен LOCKED_BOOT_COMPLETED", actions.contains("android.intent.action.LOCKED_BOOT_COMPLETED"))
    }

    @Test
    fun alarmReceiversAndRingServiceAreDirectBootAware() {
        assertEquals(
            "true",
            find("receiver", "net.jarvis.agent.tools.local.android.JarvisAlarmReceiver")!!.android("directBootAware"),
        )
        assertEquals(
            "true",
            find("receiver", "net.jarvis.agent.tools.local.android.NotificationActionReceiver")!!.android("directBootAware"),
        )
        val service = find("service", "net.jarvis.agent.tools.local.android.AlarmRingService")
        assertNotNull("нужна служба звонка будильника", service)
        assertEquals("true", service!!.android("directBootAware"))
        assertTrue(service.android("foregroundServiceType").contains("mediaPlayback"))
    }

    @Test
    fun alarmRingActivityShowsOverLockScreen() {
        val activity = find("activity", "net.jarvis.agent.tools.local.android.AlarmRingActivity")
        assertNotNull("нужен экран звонящего будильника", activity)
        assertEquals("true", activity!!.android("directBootAware"))
        assertEquals("true", activity.android("showWhenLocked"))
        assertEquals("true", activity.android("turnScreenOn"))
    }

    private fun source(rel: String): String {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (true) {
            val direct = File(dir, rel)
            if (direct.exists()) return direct.readText()
            val parent = dir.parentFile ?: break
            if (parent == dir) break
            dir = parent
        }
        throw AssertionError("не найден " + rel)
    }

    @Test
    fun appContainerIsLazyForDirectBoot() {
        val text = source("app/src/main/kotlin/net/jarvis/agent/JarvisApp.kt")
        assertTrue(
            "контейнер должен строиться при первом обращении",
            text.contains("val container: AppContainer by lazy { AppContainer(this) }"),
        )
        assertFalse(
            "нельзя строить контейнер в onCreate: до разблокировки CE-хранилище недоступно",
            text.contains("container = AppContainer("),
        )
        assertFalse("lateinit снова сделает создание жадным", text.contains("lateinit var container"))
    }

    @Test
    fun manifestDeclaresAlarmRingPermissions() {
        val permissions = manifest().all("uses-permission").map { it.android("name") }
        assertTrue(permissions.contains("android.permission.USE_FULL_SCREEN_INTENT"))
        assertTrue(permissions.contains("android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK"))
        assertTrue(permissions.contains("android.permission.WAKE_LOCK"))
    }
}
