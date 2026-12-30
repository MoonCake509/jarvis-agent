package net.jarvis.agent.settings

/** Настройки приложения: голос и громкость синтеза, режим подтверждений, папка экспорта. */
data class AppSettings(
    val voice: String? = null,
    val volume: Int = DEFAULT_VOLUME,
    val strictMode: Boolean = false,
    val exportFolder: String? = null,
) {
    companion object {
        const val DEFAULT_VOLUME = 80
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
