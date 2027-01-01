package net.jarvis.agent.telegram

/**
 * Ключи приложения Telegram: api_id — целое положительное число, api_hash —
 * 32 шестнадцатеричных символа. В APK их нет: они лежат в настройках телефона
 * (блок 18, пункт 3).
 */
object TelegramKeys {

    /** Текст отказа или null, если ключи подходят. */
    fun problem(apiId: String, apiHash: String): String? {
        val id = apiId.trim()
        val hash = apiHash.trim()
        if (id.isEmpty() || hash.isEmpty()) return "Укажи api_id и api_hash: их выдаёт my.telegram.org."
        val number = id.toIntOrNull()
        if (number == null || number <= 0) return "api_id должен быть целым положительным числом."
        if (!isHash(hash)) return "api_hash — 32 шестнадцатеричных символа."
        return null
    }

    /** api_id как число; null — ключа нет или он испорчен. */
    fun apiIdOrNull(apiId: String?): Int? {
        val number = apiId?.trim()?.toIntOrNull() ?: return null
        return if (number > 0) number else null
    }

    private fun isHash(value: String): Boolean =
        value.length == 32 && value.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }
}
