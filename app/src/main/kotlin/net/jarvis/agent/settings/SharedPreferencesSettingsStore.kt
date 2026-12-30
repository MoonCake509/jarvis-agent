package net.jarvis.agent.settings

import android.content.Context

/** Настройки в SharedPreferences: переживают перезапуск приложения. Токены здесь не хранятся. */
class SharedPreferencesSettingsStore(context: Context) : SettingsStore {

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
        telegramApiHash = prefs.getString(KEY_TG_API_HASH, null),
        serverBaseUrl = prefs.getString(KEY_SERVER_BASE_URL, null),
        statementUri = prefs.getString(KEY_STATEMENT_URI, null),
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
            .putString(KEY_TG_API_HASH, settings.telegramApiHash)
            .putString(KEY_SERVER_BASE_URL, settings.serverBaseUrl)
            .putString(KEY_STATEMENT_URI, settings.statementUri)
            .apply()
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
    }
}
