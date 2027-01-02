package net.jarvis.agent.settings

import net.jarvis.agent.assistant.AssistantRoleText
import net.jarvis.agent.core.AddressVerdict
import net.jarvis.agent.core.GateConfig
import net.jarvis.agent.core.NetworkAddress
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
    /** Почему адрес шлюза не сохранён (нужен https и т. п.); пусто — ошибки нет. */
    val llmError: String = "",
    val telegramApiId: String = "",
    val serverBaseUrl: String = "",
    val serverTokenSaved: Boolean = false,
    val serverConfigured: Boolean = false,
    val serverError: String = "",
    val statementUri: String? = null,
    val syncEnabled: Boolean = false,
    val syncIntervalMinutes: Int = AppSettings.DEFAULT_SYNC_INTERVAL_MINUTES,
    /** Статус синхронизации и время последнего обмена: текст для экрана настроек. */
    val syncStatus: String = "",
    val homeBaseUrl: String = "",
    val homeTokenSaved: Boolean = false,
    val homeConfigured: Boolean = false,
    val homeError: String = "",
    val quietEnabled: Boolean = true,
    val quietFromHour: Int = AppSettings.DEFAULT_QUIET_FROM_HOUR,
    val quietToHour: Int = AppSettings.DEFAULT_QUIET_TO_HOUR,
    val tools: List<String> = emptyList(),
    val toolCount: Int = 0,
    /** Роль ассистента: доступна ли на устройстве и назначен ли Джарвис (блок 18). */
    val assistantAvailable: Boolean = false,
    val assistantHeld: Boolean = false,
    val assistantStatus: String = "",
    /** Шифрование локальной базы: статус для экрана (блок 18). */
    val databaseSecurity: String = "",
    /** Движок распознавания и статус офлайн-модели (блок 18, пункт 2). */
    val sttEngine: String = AppSettings.STT_SYSTEM,
    val tinyAsrStatus: String = "",
    /** Telegram: подключён ли сеанс и что делать дальше (блок 18, пункт 3). */
    val telegramStatus: String = "",
    /** Health Connect: установлен ли и выданы ли разрешения (блок 18, пункт 6). */
    val healthStatus: String = "",
)

/**
 * Что рассказать о синхронизации: включена или нет, что синхронизировано
 * и когда был последний обмен. Приложение читает это у движка, тесты — у двойника.
 */
interface SyncStatusSource {
    fun summary(): String
}

/**
 * Настройки приложения: голос и громкость синтеза, строгий режим подтверждений,
 * папка экспорта, шлюз LLM, сервер Jarvis, файл выписки, синхронизация,
 * умный дом и тихие часы. Всё, что меняется на лету, применяется сразу и запоминается.
 */
class SettingsController(
    private val store: SettingsStore,
    private val voice: VoiceSettings,
    private val gateConfig: GateConfig,
    private val registry: ToolRegistry,
    private val tokens: TokenStore? = null,
    private val serverTokens: TokenStore? = null,
    private val homeTokens: TokenStore? = null,
    private val syncStatus: SyncStatusSource? = null,
    /** Что сделать после изменения включения или интервала: пересчитать фоновую работу. */
    private val onSyncChanged: (() -> Unit)? = null,
    /** Статус роли ассистента; null — устройство о роли не знает. */
    private val assistantRole: AssistantRoleStatus? = null,
    /** Текст о шифровании базы; пусто — неизвестно. */
    private val databaseSecurityText: String = "",
    /** Статус офлайн-распознавания: библиотека, модель на диске. */
    private val tinyAsrStatus: () -> String = { "" },
    /** Статус сеанса Telegram; библиотеку не запускает. */
    private val telegramStatusText: () -> String = { "" },
    /** Статус Health Connect: по последним известным разрешениям. */
    private val healthStatusText: () -> String = { "" },
    /** api_hash Telegram: в Keystore, не в настройках (блок 21, M4). */
    private val telegramSecrets: TelegramSecrets? = null,
) {

    private var lastLlmError: String = ""
    private var lastServerError: String = ""
    private var lastHomeError: String = ""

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
        val homeTokenSaved = homeTokens?.token()?.isNotBlank() == true
        val homeBaseUrl = saved.homeBaseUrl.orEmpty()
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
                provider.model.isNotBlank() && tokenSaved &&
                NetworkAddress.check(provider.baseUrl) !is AddressVerdict.Reject,
            llmError = lastLlmError.ifEmpty {
                provider?.baseUrl?.let { addressRejection(it) }.orEmpty()
            },
            telegramApiId = saved.telegramApiId.orEmpty(),
            serverBaseUrl = serverBaseUrl,
            serverTokenSaved = serverTokenSaved,
            serverConfigured = serverBaseUrl.isNotBlank() && serverTokenSaved &&
                NetworkAddress.check(serverBaseUrl) !is AddressVerdict.Reject,
            serverError = lastServerError.ifEmpty { addressRejection(serverBaseUrl).orEmpty() },
            statementUri = saved.statementUri,
            syncEnabled = saved.syncEnabled,
            syncIntervalMinutes = saved.syncIntervalMinutes,
            syncStatus = syncStatus?.summary().orEmpty(),
            homeBaseUrl = homeBaseUrl,
            homeTokenSaved = homeTokenSaved,
            homeConfigured = homeBaseUrl.isNotBlank() && homeTokenSaved &&
                NetworkAddress.check(homeBaseUrl) !is AddressVerdict.Reject,
            homeError = lastHomeError.ifEmpty { addressRejection(homeBaseUrl).orEmpty() },
            quietEnabled = saved.quietEnabled,
            quietFromHour = saved.quietFromHour,
            quietToHour = saved.quietToHour,
            tools = tools,
            toolCount = announced.size,
            assistantAvailable = assistantRole?.available() == true,
            assistantHeld = assistantRole?.held() == true,
            assistantStatus = AssistantRoleText.status(
                assistantRole?.available() == true,
                assistantRole?.held() == true,
            ),
            databaseSecurity = databaseSecurityText,
            sttEngine = saved.sttEngine,
            tinyAsrStatus = tinyAsrStatus(),
            telegramStatus = telegramStatusText(),
            healthStatus = healthStatusText(),
        )
    }

    /** Выбрать движок распознавания: системный или офлайн tinyasr. */
    fun setSttEngine(engine: String) {
        val safe = if (engine == AppSettings.STT_TINYASR) AppSettings.STT_TINYASR else AppSettings.STT_SYSTEM
        store.save(store.load().copy(sttEngine = safe))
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
    fun saveLlm(baseUrl: String, model: String, token: String): Boolean {
        val base = baseUrl.trim()
        val rejected = addressRejection(base)
        if (rejected != null) {
            lastLlmError = rejected
            return false
        }
        lastLlmError = ""
        val saved = store.load()
        val entry = LlmProviderEntry(DEFAULT_PROVIDER, base, model.trim())
        val updated = saved.llmProviders.filterNot { it.name == DEFAULT_PROVIDER } + entry
        store.save(saved.copy(llmProviders = updated, llmProvider = DEFAULT_PROVIDER))
        if (token.isNotBlank()) tokens?.save(token.trim())
        return true
    }

    fun clearLlmToken() {
        tokens?.clear()
    }

    /** Ключи Telegram: api_id — в настройках, api_hash — в Keystore (блок 21, M4). */
    fun saveTelegramKeys(apiId: String, apiHash: String) {
        store.save(store.load().copy(telegramApiId = apiId.trim()))
        telegramSecrets?.saveApiHash(apiHash.trim())
    }

    /**
     * Адрес сервера Jarvis — в настройках, токен — в Keystore под своим ключом.
     * Пустой токен сохранённый не трогает.
     */
    fun saveServer(baseUrl: String, token: String): Boolean {
        val base = baseUrl.trim()
        val rejected = addressRejection(base)
        if (rejected != null) {
            lastServerError = rejected
            return false
        }
        lastServerError = ""
        store.save(store.load().copy(serverBaseUrl = base))
        if (token.isNotBlank()) serverTokens?.save(token.trim())
        return true
    }

    fun clearServerToken() {
        serverTokens?.clear()
    }

    /** Включение и выключение синхронизации: фоновый обмен смотрит на эту настройку. */
    fun setSyncEnabled(enabled: Boolean) {
        store.save(store.load().copy(syncEnabled = enabled))
        onSyncChanged?.invoke()
    }

    /** Интервал фоновой синхронизации: меньше 15 минут WorkManager не примет. */
    fun setSyncInterval(minutes: Int): Int {
        val safe = minutes.coerceIn(
            AppSettings.MIN_SYNC_INTERVAL_MINUTES,
            AppSettings.MAX_SYNC_INTERVAL_MINUTES,
        )
        store.save(store.load().copy(syncIntervalMinutes = safe))
        onSyncChanged?.invoke()
        return safe
    }

    /** Адрес Home Assistant — в настройках, токен — в Keystore под своим ключом. */
    fun saveHome(baseUrl: String, token: String): Boolean {
        val base = baseUrl.trim()
        val rejected = addressRejection(base)
        if (rejected != null) {
            lastHomeError = rejected
            return false
        }
        lastHomeError = ""
        store.save(store.load().copy(homeBaseUrl = base))
        if (token.isNotBlank()) homeTokens?.save(token.trim())
        return true
    }

    fun clearHomeToken() {
        homeTokens?.clear()
    }

    /** Тихие часы: с какого и до какого часа проактивные уведомления не показываются. */
    fun setQuietHours(enabled: Boolean, fromHour: Int, toHour: Int) {
        store.save(
            store.load().copy(
                quietEnabled = enabled,
                quietFromHour = fromHour.coerceIn(0, 23),
                quietToHour = toHour.coerceIn(0, 23),
            ),
        )
    }

    fun statementUri(): String? = store.load().statementUri

    fun setStatementUri(uri: String) {
        store.save(store.load().copy(statementUri = uri))
    }

    /** Текст отказа по адресу или null, если адрес подходит (или пустой). */
    private fun addressRejection(baseUrl: String): String? =
        (NetworkAddress.check(baseUrl) as? AddressVerdict.Reject)?.message

    private companion object {
        const val DEFAULT_PROVIDER = "шлюз"
    }
}

/**
 * Статус роли ассистента на устройстве (блок 18): доступна ли роль и держит ли
 * её приложение. Экран настроек показывает честный статус, тесты — двойник.
 */
interface AssistantRoleStatus {
    fun available(): Boolean
    fun held(): Boolean
}
