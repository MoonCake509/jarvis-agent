package net.jarvis.agent.settings

import android.content.Context

/** Настройки в SharedPreferences: переживают перезапуск приложения. */
class SharedPreferencesSettingsStore(context: Context) : SettingsStore {

    private val prefs = context.applicationContext
        .getSharedPreferences(NAME, Context.MODE_PRIVATE)

    override fun load(): AppSettings = AppSettings(
        voice = prefs.getString(KEY_VOICE, null),
        volume = prefs.getInt(KEY_VOLUME, AppSettings.DEFAULT_VOLUME),
        strictMode = prefs.getBoolean(KEY_STRICT, false),
        exportFolder = prefs.getString(KEY_EXPORT, null),
    )

    override fun save(settings: AppSettings) {
        prefs.edit()
            .putString(KEY_VOICE, settings.voice)
            .putInt(KEY_VOLUME, settings.volume)
            .putBoolean(KEY_STRICT, settings.strictMode)
            .putString(KEY_EXPORT, settings.exportFolder)
            .apply()
    }

    private companion object {
        const val NAME = "jarvis-settings"
        const val KEY_VOICE = "voice"
        const val KEY_VOLUME = "volume"
        const val KEY_STRICT = "strict"
        const val KEY_EXPORT = "export_folder"
    }
}
