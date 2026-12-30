package net.jarvis.agent

import net.jarvis.agent.settings.AppSettings
import net.jarvis.agent.settings.InMemorySettingsStore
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

    @Test
    fun exportFolderPersists() {
        val store = InMemorySettingsStore()
        val settings = controller(store)

        settings.setExportFolder("content://com.android.externalstorage.documents/tree/export")

        assertEquals("content://com.android.externalstorage.documents/tree/export", settings.exportFolder())
        assertEquals("content://com.android.externalstorage.documents/tree/export", settings.state().exportFolder)
    }
}
