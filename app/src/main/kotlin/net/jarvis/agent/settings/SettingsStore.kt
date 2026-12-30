package net.jarvis.agent.settings

/** Провайдер шлюза в настройках: имя, адрес и модель. Токен здесь не хранится. */
data class LlmProviderEntry(val name: String, val baseUrl: String, val model: String)

/**
 * Настройки приложения: голос и громкость синтеза, режим подтверждений, папка экспорта,
 * шлюз LLM (адрес и модель) и ключи Telegram. Токен шлюза лежит отдельно, в Keystore.
 */
data class AppSettings(
    val voice: String? = null,
    val volume: Int = DEFAULT_VOLUME,
    val strictMode: Boolean = false,
    val exportFolder: String? = null,
    val llmProviders: List<LlmProviderEntry> = emptyList(),
    val llmProvider: String? = null,
    val llmTimeoutMillis: Long = DEFAULT_LLM_TIMEOUT_MILLIS,
    val telegramApiId: String? = null,
    val telegramApiHash: String? = null,
) {
    companion object {
        const val DEFAULT_VOLUME = 80
        const val DEFAULT_LLM_TIMEOUT_MILLIS = 15_000L
    }
}

/** Где хранятся настройки: на телефоне — SharedPreferences, в тестах — память. */
interface SettingsStore {
    fun load(): AppSettings

    fun save(settings: AppSettings)
}

class InMemorySettingsStore(private var current: AppSettings = AppSettings()) : SettingsStore {

    override fun load(): AppSettings = current

    override fun save(settings: AppSettings) {
        current = settings
    }
}
