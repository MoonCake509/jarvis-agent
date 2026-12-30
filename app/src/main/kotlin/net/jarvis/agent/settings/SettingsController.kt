package net.jarvis.agent.settings

import net.jarvis.agent.core.GateConfig
import net.jarvis.agent.core.ToolRegistry
import net.jarvis.agent.voice.VoiceSettings

/** Что показывает экран настроек. */
data class SettingsUiState(
    val voices: List<String> = emptyList(),
    val selectedVoice: String? = null,
    val volume: Int = AppSettings.DEFAULT_VOLUME,
    val strictMode: Boolean = false,
    val exportFolder: String? = null,
    val tools: List<String> = emptyList(),
    val toolCount: Int = 0,
)

/**
 * Настройки приложения: голос и громкость синтеза, строгий режим подтверждений,
 * папка экспорта. Всё, что меняется на лету, применяется сразу и запоминается.
 */
class SettingsController(
    private val store: SettingsStore,
    private val voice: VoiceSettings,
    private val gateConfig: GateConfig,
    private val registry: ToolRegistry,
) {

    fun state(): SettingsUiState {
        val saved = store.load()
        val announced = registry.all().filter { it.spec.announced }
        val tools = announced
            .groupBy { it.spec.category }
            .entries
            .sortedBy { it.key }
            .map { entry -> entry.key + " — " + entry.value.size }
        return SettingsUiState(
            voices = voice.voices(),
            selectedVoice = voice.selectedVoice() ?: saved.voice,
            volume = voice.volume(),
            strictMode = gateConfig.strict,
            exportFolder = saved.exportFolder,
            tools = tools,
            toolCount = announced.size,
        )
    }

    /** null — вернуть системный голос по умолчанию. */
    fun selectVoice(name: String?): Boolean {
        val applied = voice.selectVoice(name)
        if (applied) store.save(store.load().copy(voice = name))
        return applied
    }

    fun volumeDelta(delta: Int): Int {
        val next = voice.setVolume(voice.volume() + delta)
        store.save(store.load().copy(volume = next))
        return next
    }

    fun setStrict(strict: Boolean) {
        gateConfig.strict = strict
        store.save(store.load().copy(strictMode = strict))
    }

    fun exportFolder(): String? = store.load().exportFolder

    fun setExportFolder(folder: String) {
        store.save(store.load().copy(exportFolder = folder))
    }
}
