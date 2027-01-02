package net.jarvis.agent

import net.jarvis.agent.bridge.AppServerSettings
import net.jarvis.agent.settings.AppSettings
import net.jarvis.agent.settings.InMemorySettingsStore
import net.jarvis.agent.settings.InMemoryTokenStore
import net.jarvis.agent.settings.SettingsController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Экран настроек: голос, громкость, режим подтверждений, папка экспорта. */
class SettingsControllerTest {

    private fun controller(
        store: InMemorySettingsStore = InMemorySettingsStore(),
        voice: FakeVoiceSettings = FakeVoiceSettings(),
    ): SettingsController {
        val harness = Harness()
        return SettingsController(store, voice, harness.gateConfig, harness.registry)
    }

    @Test
    fun stateListsToolsAndSettings() {
        val harness = Harness()
        val settings = SettingsController(
            InMemorySettingsStore(),
            FakeVoiceSettings(),
            harness.gateConfig,
            harness.registry,
        )

        val state = settings.state()

        assertEquals(harness.registry.all().count { it.spec.announced }, state.toolCount)
        assertTrue(state.tools.isNotEmpty())
        assertTrue(state.tools.any { it.startsWith("устройство — ") })
        assertEquals(listOf("ru-RU-x-voice1", "ru-RU-x-voice2"), state.voices)
        assertEquals(80, state.volume)
        assertFalse(state.strictMode)
        assertNull(state.exportFolder)
    }

    @Test
    fun selectVoiceAppliesAndPersists() {
        val store = InMemorySettingsStore()
        val voice = FakeVoiceSettings()
        val settings = controller(store, voice)

        assertTrue(settings.selectVoice("ru-RU-x-voice2"))

        assertEquals("ru-RU-x-voice2", voice.selected)
        assertEquals("ru-RU-x-voice2", store.load().voice)
        assertEquals("ru-RU-x-voice2", settings.state().selectedVoice)
    }

    @Test
    fun systemVoiceResetsSelection() {
        val store = InMemorySettingsStore(AppSettings(voice = "ru-RU-x-voice1"))
        val voice = FakeVoiceSettings()
        val settings = controller(store, voice)

        assertTrue(settings.selectVoice(null))

        assertNull(voice.selected)
        assertNull(store.load().voice)
    }

    @Test
    fun unknownVoiceIsNotPersisted() {
        val store = InMemorySettingsStore()
        val voice = FakeVoiceSettings(known = false)
        val settings = controller(store, voice)

        assertFalse(settings.selectVoice("ru-RU-x-voice1"))

        assertNull(store.load().voice)
    }

    @Test
    fun volumeDeltaClampsAndPersists() {
        val store = InMemorySettingsStore()
        val voice = FakeVoiceSettings(level = 95)
        val settings = controller(store, voice)

        assertEquals(100, settings.volumeDelta(10))
        assertEquals(100, store.load().volume)
        assertEquals(90, settings.volumeDelta(-10))
        assertEquals(90, store.load().volume)
    }

    @Test
    fun strictModePersistsAndApplies() {
        val store = InMemorySettingsStore()
        val harness = Harness()
        val settings = SettingsController(store, FakeVoiceSettings(), harness.gateConfig, harness.registry)

        settings.setStrict(true)

        assertTrue(harness.gateConfig.strict)
        assertTrue(store.load().strictMode)
        assertTrue(settings.state().strictMode)

        settings.setStrict(false)

        assertFalse(harness.gateConfig.strict)
        assertFalse(store.load().strictMode)
    }

    // --- Блок 20: http:// только к тому, что пропускает платформа; остальному нужен https ---

    @Test
    fun serverAcceptsHttpsAndHomeNamesOverHttp() {
        val store = InMemorySettingsStore()
        val tokens = InMemoryTokenStore()
        val harness = Harness()
        val settings = SettingsController(
            store, FakeVoiceSettings(), harness.gateConfig, harness.registry,
            serverTokens = tokens,
        )

        assertTrue(settings.saveServer("https://jarvis.example.com", "tok"))
        assertEquals("https://jarvis.example.com", store.load().serverBaseUrl)
        assertTrue(settings.saveServer("http://localhost:8150", ""))
        assertEquals("http://localhost:8150", store.load().serverBaseUrl)
        assertTrue(settings.saveServer("http://jarvis.local:8150", ""))
        assertEquals("http://jarvis.local:8150", store.load().serverBaseUrl)
        assertEquals("", settings.state().serverError)
        assertEquals("tok", tokens.token())
    }

    @Test
    fun privateIpAndShortNameOverHttpAreRejectedWithPlatformReason() {
        val store = InMemorySettingsStore()
        val serverTokens = InMemoryTokenStore()
        val homeTokens = InMemoryTokenStore()
        val harness = Harness()
        val settings = SettingsController(
            store, FakeVoiceSettings(), harness.gateConfig, harness.registry,
            serverTokens = serverTokens, homeTokens = homeTokens,
        )

        assertFalse(settings.saveServer("http://192.168.1.10:8150", "secret"))
        assertNull(store.load().serverBaseUrl)
        assertNull(serverTokens.token())
        assertTrue(settings.state().serverError.contains("Нужен https"))
        assertTrue(settings.state().serverError.contains("платформа"))

        assertFalse(settings.saveHome("http://10.0.0.5:8123", "secret"))
        assertNull(store.load().homeBaseUrl)
        assertNull(homeTokens.token())
        assertTrue(settings.state().homeError.contains("Нужен https"))

        assertFalse(settings.saveServer("http://homeassistant:8150", "secret"))
        assertNull(store.load().serverBaseUrl)
    }

    @Test
    fun savedBlockedAddressIsReportedAsNotConfigured() {
        val store = InMemorySettingsStore(AppSettings(serverBaseUrl = "http://192.168.1.10:8150"))
        val tokens = InMemoryTokenStore()
        tokens.save("secret")
        val harness = Harness()
        val settings = SettingsController(
            store, FakeVoiceSettings(), harness.gateConfig, harness.registry,
            serverTokens = tokens,
        )

        val state = settings.state()

        assertFalse(state.serverConfigured)
        assertTrue(state.serverError.contains("Нужен https"))
    }

    @Test
    fun publicHttpIsRejectedWithHttpsMessage() {
        val store = InMemorySettingsStore()
        val serverTokens = InMemoryTokenStore()
        val homeTokens = InMemoryTokenStore()
        val llmTokens = InMemoryTokenStore()
        val harness = Harness()
        val settings = SettingsController(
            store, FakeVoiceSettings(), harness.gateConfig, harness.registry,
            tokens = llmTokens, serverTokens = serverTokens, homeTokens = homeTokens,
        )

        assertFalse(settings.saveServer("http://example.com:8150", "secret"))
        assertNull(store.load().serverBaseUrl)
        assertNull(serverTokens.token())
        assertTrue(settings.state().serverError.contains("Нужен https"))

        assertFalse(settings.saveHome("http://ha.example.com:8123", "secret"))
        assertNull(store.load().homeBaseUrl)
        assertNull(homeTokens.token())
        assertTrue(settings.state().homeError.contains("Нужен https"))

        assertFalse(settings.saveLlm("http://api.example.com/v1", "model", "secret"))
        assertTrue(store.load().llmProviders.isEmpty())
        assertNull(llmTokens.token())
        assertTrue(settings.state().llmError.contains("Нужен https"))

        assertTrue(settings.saveServer("https://jarvis.example.com", "tok"))
        assertEquals("", settings.state().serverError)
    }

    @Test
    fun homeAcceptsLocalNamesOverHttp() {
        val store = InMemorySettingsStore()
        val homeTokens = InMemoryTokenStore()
        val harness = Harness()
        val settings = SettingsController(
            store, FakeVoiceSettings(), harness.gateConfig, harness.registry,
            homeTokens = homeTokens,
        )

        assertTrue(settings.saveHome("http://homeassistant.local:8123", "tok"))
        assertEquals("http://homeassistant.local:8123", store.load().homeBaseUrl)
        assertTrue(settings.saveHome("http://127.0.0.1:8123", ""))
        assertEquals("http://127.0.0.1:8123", store.load().homeBaseUrl)
        assertEquals("", settings.state().homeError)
    }

    @Test
    fun appServerSettingsIgnoreAddressesThePlatformBlocks() {
        val store = InMemorySettingsStore(AppSettings(serverBaseUrl = "http://example.com:8150"))
        val tokens = InMemoryTokenStore()
        tokens.save("secret")

        assertNull(AppServerSettings(store, tokens).endpoint())

        store.save(store.load().copy(serverBaseUrl = "http://192.168.1.10:8150"))
        assertNull(AppServerSettings(store, tokens).endpoint())

        store.save(store.load().copy(serverBaseUrl = "http://localhost:8150"))
        assertEquals("http://localhost:8150", AppServerSettings(store, tokens).endpoint()!!.baseUrl)
    }

    @Test
    fun exportFolderPersists() {
        val store = InMemorySettingsStore()
        val settings = controller(store)

        settings.setExportFolder("content://com.android.externalstorage.documents/tree/export")

        assertEquals("content://com.android.externalstorage.documents/tree/export", settings.exportFolder())
        assertEquals("content://com.android.externalstorage.documents/tree/export", settings.state().exportFolder)
    }
}
