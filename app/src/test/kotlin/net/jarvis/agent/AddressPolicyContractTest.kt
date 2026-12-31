package net.jarvis.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Блок 17: Android при targetSdk 35 блокирует http://, поэтому манифест
 * ссылается на network_security_config, который разрешает cleartext на уровне
 * платформы. Приложение само пускает http:// только к домашним адресам
 * (NetworkAddress) и для остальных требует https://.
 */
class AddressPolicyContractTest {

    private fun findFile(relative: String): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (true) {
            val direct = File(dir, relative)
            if (direct.exists()) return direct
            val fromRoot = File(dir, "app/" + relative)
            if (fromRoot.exists()) return fromRoot
            val parent = dir.parentFile ?: break
            if (parent == dir) break
            dir = parent
        }
        return File(dir, relative)
    }

    @Test
    fun manifestDeclaresNetworkSecurityConfig() {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        val root = factory.newDocumentBuilder().parse(findFile("src/main/AndroidManifest.xml")).documentElement
        val app = root.getElementsByTagName("application").item(0) as Element
        val attr = app.getAttributeNS("http://schemas.android.com/apk/res/android", "networkSecurityConfig")
        assertEquals("@xml/network_security_config", attr)
    }

    @Test
    fun configAllowsCleartextForAppChecks() {
        val root = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(findFile("src/main/res/xml/network_security_config.xml"))
            .documentElement
        val nodes = root.getElementsByTagName("base-config")
        assertTrue("нужен base-config", nodes.length > 0)
        val base = nodes.item(0) as Element
        assertEquals("true", base.getAttribute("cleartextTrafficPermitted"))
    }
}
