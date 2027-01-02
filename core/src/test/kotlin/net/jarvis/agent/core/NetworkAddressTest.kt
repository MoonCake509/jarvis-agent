package net.jarvis.agent.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Блок 20 (ADR-109): http:// — только к тем хостам, которым cleartext разрешает
 * релизная network_security_config; приватные IP и короткие имена отклоняются.
 */
class NetworkAddressTest {

    @Test
    fun httpsIsAlwaysAllowed() {
        assertTrue(NetworkAddress.check("https://jarvis.example.com") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("https://192.168.1.10:8443") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("https://homeassistant:8443") is AddressVerdict.Ok)
    }

    @Test
    fun httpIsAllowedOnlyForPlatformCleartextHosts() {
        assertTrue(NetworkAddress.check("http://localhost:8150") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("http://127.0.0.1:8123") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("http://homeassistant.local:8123") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("http://nas.lan:8150") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("http://gw.home.arpa:8123") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("http://LOCALHOST:8150") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("  http://homeassistant.local:8123  ") is AddressVerdict.Ok)
    }

    @Test
    fun privateIpAndShortNameOverHttpAreRejected() {
        val blocked = listOf(
            "http://192.168.1.10:8150",
            "http://10.0.0.2:8150",
            "http://172.16.5.4:8123",
            "http://172.31.255.1:8123",
            "http://100.100.1.2:8150",
            "http://169.254.1.1:8123",
            "http://127.0.0.2:8123",
            "http://[fe80::1]:8123",
            "http://[::1]:8123",
            "http://homeassistant:8123",
            "http://myserver.local.:8123",
        )
        for (url in blocked) {
            val verdict = NetworkAddress.check(url)
            assertTrue("ожидался отказ для " + url, verdict is AddressVerdict.Reject)
            assertTrue(
                "сообщение должно говорить про https: " + url,
                (verdict as AddressVerdict.Reject).message.contains("Нужен https"),
            )
            assertFalse(NetworkAddress.allowed(url))
        }
    }

    @Test
    fun publicHttpIsRejectedWithHttpsMessage() {
        val verdict = NetworkAddress.check("http://example.com:8150")
        assertTrue(verdict is AddressVerdict.Reject)
        assertTrue((verdict as AddressVerdict.Reject).message.contains("Нужен https"))
        assertFalse(NetworkAddress.allowed("http://8.8.8.8:8150"))
        assertFalse(NetworkAddress.allowed("http://172.32.0.1:8150"))
        assertFalse(NetworkAddress.allowed("http://192.169.1.1:8150"))
        assertFalse(NetworkAddress.allowed("http://10.example.com:8150"))
        assertFalse(NetworkAddress.allowed("http://local.example.com:8150"))
    }

    @Test
    fun cleartextDomainsFollowPlatformRule() {
        assertTrue(NetworkAddress.cleartextAllowed("localhost"))
        assertTrue(NetworkAddress.cleartextAllowed("homeassistant.local"))
        assertTrue(NetworkAddress.cleartextAllowed("nas.lan"))
        assertTrue(NetworkAddress.cleartextAllowed("gw.home.arpa"))
        assertTrue(NetworkAddress.cleartextAllowed("127.0.0.1"))
        assertFalse(NetworkAddress.cleartextAllowed("mylocal"))
        assertFalse(NetworkAddress.cleartextAllowed("local.example.com"))
        assertFalse(NetworkAddress.cleartextAllowed("192.168.1.10"))
        assertFalse(NetworkAddress.cleartextAllowed(""))
    }

    @Test
    fun privateHostsStayRecognisedForMessages() {
        assertTrue(NetworkAddress.isPrivateHost("192.168.1.10"))
        assertTrue(NetworkAddress.isPrivateHost("homeassistant"))
        assertTrue(NetworkAddress.isPrivateHost("homeassistant.local."))
        assertFalse(NetworkAddress.isPrivateHost("example.com"))
    }

    @Test
    fun otherSchemesAndGarbageAreRejected() {
        assertTrue(NetworkAddress.check("ftp://192.168.1.10") is AddressVerdict.Reject)
        assertTrue(NetworkAddress.check("192.168.1.10:8150") is AddressVerdict.Reject)
        assertTrue(NetworkAddress.check("просто текст") is AddressVerdict.Reject)
    }

    @Test
    fun blankAddressIsEmpty() {
        assertTrue(NetworkAddress.check("   ") is AddressVerdict.Empty)
        assertTrue(NetworkAddress.allowed(""))
    }
}