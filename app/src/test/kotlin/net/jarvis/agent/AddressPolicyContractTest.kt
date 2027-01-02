package net.jarvis.agent

import net.jarvis.agent.core.AddressVerdict
import net.jarvis.agent.core.NetworkAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Блок 19, ADR-108 и блок 20, ADR-109: манифест ссылается на
 * network_security_config. В релизной сборке платформа запрещает cleartext по
 * умолчанию и разрешает его только домашним именам (localhost, 127.0.0.1,
 * *.local, *.lan, *.home.arpa); в отладочной — разрешает полностью. Приложение
 * (NetworkAddress) держит ровно ту же политику: что платформа блокирует, то
 * настройки не принимают.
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

    private fun parse(relative: String): Element =
        DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(findFile(relative))
            .documentElement

    /** Домены релизной конфигурации, которым cleartext разрешён явно. */
    private fun releaseCleartextDomains(): Set<String> {
        val root = parse("src/main/res/xml/network_security_config.xml")
        val configs = root.getElementsByTagName("domain-config")
        val allowed = LinkedHashSet<String>()
        for (i in 0 until configs.length) {
            val config = configs.item(i) as Element
            if (config.getAttribute("cleartextTrafficPermitted") != "true") continue
            val domains = config.getElementsByTagName("domain")
            for (j in 0 until domains.length) {
                val domain = domains.item(j) as Element
                assertEquals("true", domain.getAttribute("includeSubdomains"))
                allowed.add(domain.textContent.trim().lowercase())
            }
        }
        return allowed
    }

    @Test
    fun releaseConfigForbidsCleartextByDefault() {
        val root = parse("src/main/res/xml/network_security_config.xml")
        val nodes = root.getElementsByTagName("base-config")
        assertTrue("нужен base-config", nodes.length > 0)
        val base = nodes.item(0) as Element
        assertEquals("false", base.getAttribute("cleartextTrafficPermitted"))
    }

    @Test
    fun releaseConfigAllowsCleartextForHomeNames() {
        val allowed = releaseCleartextDomains()
        assertTrue(
            "ожидаются домашние имена, найдено: " + allowed,
            allowed.containsAll(listOf("localhost", "127.0.0.1", "local", "lan", "home.arpa")),
        )
    }

    @Test
    fun codePolicyListsExactlyTheReleaseDomains() {
        assertEquals(
            "политика кода должна совпадать с релизным network_security_config",
            releaseCleartextDomains(),
            NetworkAddress.CLEARTEXT_DOMAINS.toSet(),
        )
    }

    @Test
    fun appAcceptsExactlyWhatPlatformLetsThrough() {
        val domains = releaseCleartextDomains()
        val probes = listOf(
            "localhost", "127.0.0.1", "homeassistant.local", "nas.lan", "gw.home.arpa", "local",
            "192.168.1.10", "10.0.0.5", "172.16.0.1", "127.0.0.2", "homeassistant", "example.com",
            "8.8.8.8", "mylocal", "local.example.com", "ha.local.example.com",
        )
        for (host in probes) {
            val platformAllows = domains.any { host == it || host.endsWith("." + it) }
            val appAllows = NetworkAddress.check("http://" + host + ":1234") is AddressVerdict.Ok
            assertEquals("расхождение политики для " + host, platformAllows, appAllows)
        }
    }

    @Test
    fun debugConfigAllowsCleartextEverywhere() {
        val root = parse("src/debug/res/xml/network_security_config.xml")
        val nodes = root.getElementsByTagName("base-config")
        assertTrue("в отладочной сборке нужен base-config", nodes.length > 0)
        val base = nodes.item(0) as Element
        assertEquals("true", base.getAttribute("cleartextTrafficPermitted"))
    }
}