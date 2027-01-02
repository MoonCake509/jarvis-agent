package net.jarvis.agent.settings

/** Провайдер шлюза в настройках: имя, адрес и модель. Токен здесь не хранится. */
data class LlmProviderEntry(val name: String, val baseUrl: String, val model: String)

/**
 * Настройки приложения: голос и громкость синтеза, режим подтверждений, папка экспорта,
 * шлюз LLM (адрес и модель), ключи Telegram, адрес сервера Jarvis, файл выписки,
 * синхронизация, умный дом и тихие часы.
 * Токены шлюза, сервера и умного дома лежат отдельно, в Keystore. Туда же
 * перенесён api_hash Telegram (блок 21, M4): в настройках его больше нет.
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
    /** Адрес сервера Jarvis, например https://jarvis.example.com или http://jarvis.local:8150. */
    val serverBaseUrl: String? = null,
    /** Файл выписки банка, который владелец выбрал в настройках. */
    val statementUri: String? = null,
    /** Синхронизация включена владельцем: без этого фоновый обмен не запускается. */
    val syncEnabled: Boolean = false,
    /** Интервал фоновой синхронизации в минутах: WorkManager не запускает задачи чаще 15 минут. */
    val syncIntervalMinutes: Int = DEFAULT_SYNC_INTERVAL_MINUTES,
    /** Адрес Home Assistant, например https://ha.example.com или http://homeassistant.local:8123. */
    val homeBaseUrl: String? = null,
    /** Тихие часы: проактивные уведомления не показываются. */
    val quietEnabled: Boolean = true,
    val quietFromHour: Int = DEFAULT_QUIET_FROM_HOUR,
    val quietToHour: Int = DEFAULT_QUIET_TO_HOUR,
    /** Движок распознавания: системный или офлайн tinyasr (блок 18, пункт 2). */
    val sttEngine: String = STT_SYSTEM,
) {
    companion object {
        const val STT_SYSTEM = "system"
        const val STT_TINYASR = "tinyasr"
        const val DEFAULT_VOLUME = 80
        const val DEFAULT_LLM_TIMEOUT_MILLIS = 15_000L
        const val DEFAULT_SYNC_INTERVAL_MINUTES = 30
        const val MIN_SYNC_INTERVAL_MINUTES = 15
        const val MAX_SYNC_INTERVAL_MINUTES = 360
        const val DEFAULT_QUIET_FROM_HOUR = 22
        const val DEFAULT_QUIET_TO_HOUR = 8
    }
}

/** Тихий час: интервал может переходить через полночь (с 22 до 8). */
fun AppSettings.quietNow(hour: Int): Boolean {
    if (!quietEnabled) return false
    return if (quietFromHour <= quietToHour) {
        hour >= quietFromHour && hour < quietToHour
    } else {
        hour >= quietFromHour || hour < quietToHour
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
