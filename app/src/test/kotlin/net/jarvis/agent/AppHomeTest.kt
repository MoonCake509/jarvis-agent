package net.jarvis.agent

import net.jarvis.agent.bridge.AppHomeSettings
import net.jarvis.agent.bridge.AppHomeTransport
import net.jarvis.agent.settings.AppSettings
import net.jarvis.agent.settings.InMemorySettingsStore
import net.jarvis.agent.settings.InMemoryTokenStore
import net.jarvis.agent.tools.home.HomeTransportResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Умный дом в приложении: адрес из настроек, токен из Keystore, транспорт. */
class AppHomeTest {

    private val settings = InMemorySettingsStore()
    private val tokens = InMemoryTokenStore()
    private val home = AppHomeSettings(settings, tokens)

    @Test
    fun notConfiguredByDefault() {
        assertNull(home.baseUrl())
        assertNull(home.token())
    }

    @Test
    fun readsSettingsAndTokenStore() {
        settings.save(AppSettings(homeBaseUrl = " http://ha.local:8123 "))
        tokens.save(" secret ")

        assertEquals("http://ha.local:8123", home.baseUrl())
        assertEquals("secret", home.token())
    }

    @Test
    fun blankMeansNotConfigured() {
        settings.save(AppSettings(homeBaseUrl = "   "))
        tokens.save("  ")

        assertNull(home.baseUrl())
        assertNull(home.token())
    }

    @Test
    fun settingsFollowChanges() {
        settings.save(AppSettings(homeBaseUrl = "http://first:8123"))
        assertEquals("http://first:8123", home.baseUrl())

        settings.save(AppSettings(homeBaseUrl = "http://second:8123"))
        assertEquals("http://second:8123", home.baseUrl())
    }

    @Test
    fun transportWithoutSettingsDoesNotTouchNetwork() {
        val transport = AppHomeTransport(home, 300L)

        val result = runBlocking { transport.get("/api/states") }

        assertTrue(result is HomeTransportResult.Network)
        assertEquals("not_configured", (result as HomeTransportResult.Network).reason)
    }

    @Test
    fun transportWithoutTokenDoesNotTouchNetwork() {
        settings.save(AppSettings(homeBaseUrl = "http://127.0.0.1:9"))
        val transport = AppHomeTransport(home, 300L)

        val result = runBlocking { transport.post("/api/services/light/turn_on", "{}") }

        assertEquals("not_configured", (result as HomeTransportResult.Network).reason)
    }

    @Test
    fun transportRefusesPublicHttp() {
        settings.save(AppSettings(homeBaseUrl = "http://example.com:8123"))
        tokens.save("token")
        val transport = AppHomeTransport(home, 300L)

        val result = runBlocking { transport.get("/api/states") }

        assertTrue(result is HomeTransportResult.Network)
        assertEquals("not_configured", (result as HomeTransportResult.Network).reason)
    }

    @Test
    fun transportWithSettingsReportsNetworkFailure() {
        settings.save(AppSettings(homeBaseUrl = "http://127.0.0.1:9"))
        tokens.save("token")
        val transport = AppHomeTransport(home, 300L)

        val result = runBlocking { transport.post("/api/services/light/turn_on", "{}") }

        assertTrue(result is HomeTransportResult.Network)
        assertNotEquals("not_configured", (result as HomeTransportResult.Network).reason)
    }
}
