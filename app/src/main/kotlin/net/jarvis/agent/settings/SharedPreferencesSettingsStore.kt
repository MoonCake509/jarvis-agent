package net.jarvis.agent.settings

import android.content.Context

/**
 * Настройки в SharedPreferences: переживают перезапуск приложения. Токены здесь
 * не хранятся; api_hash Telegram тоже лежит в Keystore (блок 21, M4), а из
 * настроек прежней версии только переносится оттуда при первом чтении.
 */
class SharedPreferencesSettingsStore(context: Context) : SettingsStore, LegacyApiHashSource {

    private val prefs = context.applicationContext
        .getSharedPreferences(NAME, Context.MODE_PRIVATE)

    override fun load(): AppSettings = AppSettings(
        voice = prefs.getString(KEY_VOICE, null),
        volume = prefs.getInt(KEY_VOLUME, AppSettings.DEFAULT_VOLUME),
        strictMode = prefs.getBoolean(KEY_STRICT, false),
        exportFolder = prefs.getString(KEY_EXPORT, null),
        llmProviders = decodeProviders(prefs.getString(KEY_LLM_PROVIDERS, null)),
        llmProvider = prefs.getString(KEY_LLM_PROVIDER, null),
        llmTimeoutMillis = prefs.getLong(KEY_LLM_TIMEOUT, AppSettings.DEFAULT_LLM_TIMEOUT_MILLIS),
        telegramApiId = prefs.getString(KEY_TG_API_ID, null),
        serverBaseUrl = prefs.getString(KEY_SERVER_BASE_URL, null),
        statementUri = prefs.getString(KEY_STATEMENT_URI, null),
        syncEnabled = prefs.getBoolean(KEY_SYNC_ENABLED, false),
        syncIntervalMinutes = prefs.getInt(KEY_SYNC_INTERVAL, AppSettings.DEFAULT_SYNC_INTERVAL_MINUTES)
            .coerceIn(AppSettings.MIN_SYNC_INTERVAL_MINUTES, AppSettings.MAX_SYNC_INTERVAL_MINUTES),
        homeBaseUrl = prefs.getString(KEY_HOME_BASE_URL, null),
        quietEnabled = prefs.getBoolean(KEY_QUIET_ENABLED, true),
        quietFromHour = prefs.getInt(KEY_QUIET_FROM, AppSettings.DEFAULT_QUIET_FROM_HOUR).coerceIn(0, 23),
        quietToHour = prefs.getInt(KEY_QUIET_TO, AppSettings.DEFAULT_QUIET_TO_HOUR).coerceIn(0, 23),
        sttEngine = prefs.getString(KEY_STT_ENGINE, AppSettings.STT_SYSTEM) ?: AppSettings.STT_SYSTEM,
    )

    override fun save(settings: AppSettings) {
        prefs.edit()
            .putString(KEY_VOICE, settings.voice)
            .putInt(KEY_VOLUME, settings.volume)
            .putBoolean(KEY_STRICT, settings.strictMode)
            .putString(KEY_EXPORT, settings.exportFolder)
            .putString(KEY_LLM_PROVIDERS, encodeProviders(settings.llmProviders))
            .putString(KEY_LLM_PROVIDER, settings.llmProvider)
            .putLong(KEY_LLM_TIMEOUT, settings.llmTimeoutMillis)
            .putString(KEY_TG_API_ID, settings.telegramApiId)
            // Блок 21 (M4): api_hash в настройках не хранится — ключ убираем.
            .remove(KEY_TG_API_HASH)
            .putString(KEY_SERVER_BASE_URL, settings.serverBaseUrl)
            .putString(KEY_STATEMENT_URI, settings.statementUri)
            .putBoolean(KEY_SYNC_ENABLED, settings.syncEnabled)
            .putInt(
                KEY_SYNC_INTERVAL,
                settings.syncIntervalMinutes
                    .coerceIn(AppSettings.MIN_SYNC_INTERVAL_MINUTES, AppSettings.MAX_SYNC_INTERVAL_MINUTES),
            )
            .putString(KEY_HOME_BASE_URL, settings.homeBaseUrl)
            .putBoolean(KEY_QUIET_ENABLED, settings.quietEnabled)
            .putInt(KEY_QUIET_FROM, settings.quietFromHour.coerceIn(0, 23))
            .putInt(KEY_QUIET_TO, settings.quietToHour.coerceIn(0, 23))
            .putString(KEY_STT_ENGINE, settings.sttEngine)
            .apply()
    }

    /** Блок 21 (M4): значение api_hash из настроек прежней версии — только для переноса. */
    override fun legacyApiHash(): String? = prefs.getString(KEY_TG_API_HASH, null)

    /** После переноса в Keystore значение из настроек убираем. */
    override fun forgetLegacyApiHash() {
        prefs.edit().remove(KEY_TG_API_HASH).apply()
    }

    /** Провайдеры одной строкой: «имя|адрес|модель», по одному на строку. */
    private fun encodeProviders(list: List<LlmProviderEntry>): String =
        list.joinToString("\n") { entry ->
            listOf(entry.name, entry.baseUrl, entry.model).joinToString("|") { it.replace("|", " ").replace("\n", " ") }
        }

    private fun decodeProviders(raw: String?): List<LlmProviderEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split("\n").mapNotNull { line ->
            val parts = line.split("|")
            if (parts.size != 3) return@mapNotNull null
            LlmProviderEntry(parts[0], parts[1], parts[2])
        }
    }

    private companion object {
        const val NAME = "jarvis-settings"
        const val KEY_VOICE = "voice"
        const val KEY_VOLUME = "volume"
        const val KEY_STRICT = "strict"
        const val KEY_EXPORT = "export_folder"
        const val KEY_LLM_PROVIDERS = "llm_providers"
        const val KEY_LLM_PROVIDER = "llm_provider"
        const val KEY_LLM_TIMEOUT = "llm_timeout"
        const val KEY_TG_API_ID = "telegram_api_id"
        const val KEY_TG_API_HASH = "telegram_api_hash"
        const val KEY_SERVER_BASE_URL = "server_base_url"
        const val KEY_STATEMENT_URI = "statement_uri"
        const val KEY_SYNC_ENABLED = "sync_enabled"
        const val KEY_SYNC_INTERVAL = "sync_interval_minutes"
        const val KEY_HOME_BASE_URL = "home_base_url"
        const val KEY_QUIET_ENABLED = "quiet_enabled"
        const val KEY_QUIET_FROM = "quiet_from_hour"
        const val KEY_QUIET_TO = "quiet_to_hour"
        const val KEY_STT_ENGINE = "stt_engine"
    }
}
