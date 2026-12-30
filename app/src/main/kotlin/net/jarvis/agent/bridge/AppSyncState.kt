package net.jarvis.agent.bridge

import android.content.SharedPreferences
import net.jarvis.agent.settings.SettingsStore
import net.jarvis.agent.settings.SyncStatusSource
import net.jarvis.agent.sync.SyncStateStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Минимальное хранилище «ключ-значение» для состояния синхронизации и
 * проактивных уведомлений: на телефоне — SharedPreferences, в тестах — память.
 */
interface SyncPrefs {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
    fun getLong(key: String): Long?
    fun putLong(key: String, value: Long)
}

class SharedPreferencesSyncPrefs(private val prefs: SharedPreferences) : SyncPrefs {

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String?) {
        prefs.edit().putString(key, value).apply()
    }

    override fun getLong(key: String): Long? = if (prefs.contains(key)) prefs.getLong(key, 0L) else null

    override fun putLong(key: String, value: Long) {
        prefs.edit().putLong(key, value).apply()
    }
}

class InMemorySyncPrefs : SyncPrefs {

    private val values = mutableMapOf<String, Any>()

    override fun getString(key: String): String? = values[key] as? String

    override fun putString(key: String, value: String?) {
        if (value == null) values.remove(key) else values[key] = value
    }

    override fun getLong(key: String): Long? = values[key] as? Long

    override fun putLong(key: String, value: Long) {
        values[key] = value
    }
}

/**
 * Состояние синхронизации на устройстве. Включение живёт в настройках
 * приложения: тумблер на экране и движок читают одно и то же значение.
 * Курсор и время последнего обмена — в отдельных настройках.
 */
class AppSyncStateStore(
    private val settings: SettingsStore,
    private val prefs: SyncPrefs,
) : SyncStateStore, SyncStatusSource {

    override suspend fun enabled(): Boolean = settings.load().syncEnabled

    override suspend fun setEnabled(value: Boolean) {
        settings.save(settings.load().copy(syncEnabled = value))
    }

    override suspend fun cursor(): String? = prefs.getString(KEY_CURSOR)

    override suspend fun setCursor(value: String?) {
        prefs.putString(KEY_CURSOR, value)
    }

    override suspend fun lastPushMillis(): Long? = prefs.getLong(KEY_LAST_PUSH)

    override suspend fun setLastPushMillis(value: Long) {
        prefs.putLong(KEY_LAST_PUSH, value)
    }

    override suspend fun lastPullMillis(): Long? = prefs.getLong(KEY_LAST_PULL)

    override suspend fun setLastPullMillis(value: Long) {
        prefs.putLong(KEY_LAST_PULL, value)
    }

    /** Интервал, который уже применён к фоновой работе: null — работа снята. */
    fun appliedIntervalMinutes(): Int? = prefs.getString(KEY_APPLIED_INTERVAL)?.toIntOrNull()

    fun setAppliedIntervalMinutes(value: Int?) {
        prefs.putString(KEY_APPLIED_INTERVAL, value?.toString())
    }

    /**
     * Идентификатор устройства для обмена: создаётся один раз и дальше не
     * меняется, пока настройки приложения на месте.
     */
    fun deviceId(): String {
        val saved = prefs.getString(KEY_DEVICE_ID)
        if (!saved.isNullOrBlank()) return saved
        val generated = "android-" + UUID.randomUUID().toString().take(8)
        prefs.putString(KEY_DEVICE_ID, generated)
        return generated
    }

    override fun summary(): String {
        val saved = settings.load()
        if (!saved.syncEnabled) return "Синхронизация выключена."
        val push = prefs.getLong(KEY_LAST_PUSH)
        val pull = prefs.getLong(KEY_LAST_PULL)
        if (push == null && pull == null) return "Синхронизация включена. Обмена ещё не было."
        return "Последний обмен: отправлено " + format(push) + ", принято " + format(pull) + "."
    }

    private fun format(millis: Long?): String =
        if (millis == null) {
            "ещё не было"
        } else {
            SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.forLanguageTag("ru")).format(Date(millis))
        }

    private companion object {
        const val KEY_CURSOR = "sync_cursor"
        const val KEY_LAST_PUSH = "sync_last_push"
        const val KEY_LAST_PULL = "sync_last_pull"
        const val KEY_APPLIED_INTERVAL = "sync_applied_interval"
        const val KEY_DEVICE_ID = "sync_device_id"
    }
}
