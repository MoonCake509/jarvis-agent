package net.jarvis.agent.settings

import android.content.Context

/**
 * Блок 21 (M4): api_hash Telegram — секрет, поэтому лежит в Keystore, как
 * токены, а не в SharedPreferences. Значение, которое прежняя версия держала
 * в настройках, при первом чтении переносится в Keystore и оттуда удаляется.
 */
interface LegacyApiHashSource {
    /** Значение из настроек прежней версии; null — его там нет. */
    fun legacyApiHash(): String?

    /** Убрать значение из настроек после переноса. */
    fun forgetLegacyApiHash()
}

class TelegramSecrets(
    private val hashStore: TokenStore,
    private val legacy: LegacyApiHashSource? = null,
) {

    /** api_hash: из Keystore, а при первом чтении — перенос из настроек. */
    fun apiHash(): String {
        val stored = hashStore.token()
        if (!stored.isNullOrBlank()) {
            // Значение уже в Keystore — оно главное. Остаток прежней версии из
            // настроек убираем: api_hash не должен оставаться в открытом виде
            // (например, если запись в Keystore прошла, а удаление не успело).
            if (!legacy?.legacyApiHash().isNullOrBlank()) legacy?.forgetLegacyApiHash()
            return stored
        }
        val old = legacy?.legacyApiHash()?.trim().orEmpty()
        if (old.isEmpty()) return ""
        hashStore.save(old)
        legacy?.forgetLegacyApiHash()
        return old
    }

    /** Сохранить api_hash в Keystore; пустое значение сохранённое не трогает. */
    fun saveApiHash(hash: String) {
        val trimmed = hash.trim()
        if (trimmed.isEmpty()) return
        hashStore.save(trimmed)
        legacy?.forgetLegacyApiHash()
    }

    fun clearApiHash() {
        hashStore.clear()
    }
}

/** api_hash Telegram: отдельный ключ Keystore, чтобы не путать его с токенами. */
fun telegramApiHashStore(context: Context): TokenStore =
    KeystoreTokenStore(context, "jarvis-secrets", "telegram_api_hash", "jarvis-telegram-api-hash")