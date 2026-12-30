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
    val llmBaseUrl: String = "",
    val llmModel: String = "",
    val llmTokenSaved: Boolean = false,
    val llmConfigured: Boolean = false,
    val telegramApiId: String = "",
    val serverBaseUrl: String = "",
    val serverTokenSaved: Boolean = false,
    val serverConfigured: Boolean = false,
    val statementUri: String? = null,
    val tools: List<String> = emptyList(),
    val toolCount: Int = 0,
)

/**
 * Настройки приложения: голос и громкость синтеза, строгий режим подтверждений,
 * папка экспорта, шлюз LLM, сервер Jarvis и файл выписки. Всё, что меняется
 * на лету, применяется сразу и запоминается.
 */
class SettingsController(
    private val store: SettingsStore,
    private val voice: VoiceSettings,
    private val gateConfig: GateConfig,
    private val registry: ToolRegistry,
    private val tokens: TokenStore? = null,
    private val serverTokens: TokenStore? = null,
) {

    fun state(): SettingsUiState {
        val saved = store.load()
        val announced = registry.all().filter { it.spec.announced }
        val tools = announced
            .groupBy { it.spec.category }
            .entries
            .sortedBy { it.key }
            .map { entry -> entry.key + " — " + entry.value.size }
        val provider = saved.llmProviders.firstOrNull { it.name == saved.llmProvider }
            ?: saved.llmProviders.firstOrNull()
        val tokenSaved = tokens?.token()?.isNotBlank() == true
        val serverTokenSaved = serverTokens?.token()?.isNotBlank() == true
        val serverBaseUrl = saved.serverBaseUrl.orEmpty()
        return SettingsUiState(
            voices = voice.voices(),
            selectedVoice = voice.selectedVoice() ?: saved.voice,
            volume = voice.volume(),
            strictMode = gateConfig.strict,
            exportFolder = saved.exportFolder,
            llmBaseUrl = provider?.baseUrl.orEmpty(),
            llmModel = provider?.model.orEmpty(),
            llmTokenSaved = tokenSaved,
            llmConfigured = provider != null && provider.baseUrl.isNotBlank() &&
                provider.model.isNotBlank() && tokenSaved,
            telegramApiId = saved.telegramApiId.orEmpty(),
            serverBaseUrl = serverBaseUrl,
            serverTokenSaved = serverTokenSaved,
            serverConfigured = serverBaseUrl.isNotBlank() && serverTokenSaved,
            statementUri = saved.statementUri,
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

    /**
     * Адрес и модель шлюза — в настройках, токен — в Keystore. Пустой токен
     * сохранённый не трогает: чтобы сменить токен, введи новый.
     */
    fun saveLlm(baseUrl: String, model: String, token: String) {
        val saved = store.load()
        val entry = LlmProviderEntry(DEFAULT_PROVIDER, baseUrl.trim(), model.trim())
        val updated = saved.llmProviders.filterNot { it.name == DEFAULT_PROVIDER } + entry
        store.save(saved.copy(llmProviders = updated, llmProvider = DEFAULT_PROVIDER))
        if (token.isNotBlank()) tokens?.save(token.trim())
    }

    fun clearLlmToken() {
        tokens?.clear()
    }

    /** Ключи Telegram: api_id и api_hash лежат в настройках, не в коде. */
    fun saveTelegramKeys(apiId: String, apiHash: String) {
        store.save(store.load().copy(telegramApiId = apiId.trim(), telegramApiHash = apiHash.trim()))
    }

    /**
     * Адрес сервера Jarvis — в настройках, токен — в Keystore под своим ключом.
     * Пустой токен сохранённый не трогает.
     */
    fun saveServer(baseUrl: String, token: String) {
        store.save(store.load().copy(serverBaseUrl = baseUrl.trim()))
        if (token.isNotBlank()) serverTokens?.save(token.trim())
    }

    fun clearServerToken() {
        serverTokens?.clear()
    }

    fun statementUri(): String? = store.load().statementUri

    fun setStatementUri(uri: String) {
        store.save(store.load().copy(statementUri = uri))
    }

    private companion object {
        const val DEFAULT_PROVIDER = "шлюз"
    }
}
