package net.jarvis.agent.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Блок 17: http:// — только в домашней сети, для остальных нужен https://. */
class NetworkAddressTest {

    @Test
    fun httpsIsAlwaysAllowed() {
        assertTrue(NetworkAddress.check("https://jarvis.example.com") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("https://192.168.1.10:8443") is AddressVerdict.Ok)
    }

    @Test
    fun httpIsAllowedOnlyForPrivateHosts() {
        assertTrue(NetworkAddress.check("http://192.168.1.10:8150") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("http://10.0.0.2:8150") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("http://172.16.5.4:8123") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("http://172.31.255.1:8123") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("http://127.0.0.1:8123") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("http://localhost:8150") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("http://homeassistant.local:8123") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("http://homeassistant:8123") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("http://[fe80::1]:8123") is AddressVerdict.Ok)
        assertTrue(NetworkAddress.check("http://100.100.1.2:8150") is AddressVerdict.Ok)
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
