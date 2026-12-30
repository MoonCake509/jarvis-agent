package net.jarvis.agent.server

import java.net.URLEncoder

/**
 * Адрес сервера Jarvis, токен и тайм-аут. Токен приходит из Keystore
 * (в настройках приложения), в лог и в сообщения не попадает.
 */
data class ServerEndpoint(
    val baseUrl: String,
    val token: String,
    val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
) {

    fun usable(): Boolean = baseUrl.isNotBlank() && token.isNotBlank()

    /** Полный адрес: база + путь + отсортированные параметры. Пустые параметры не отправляются. */
    fun url(path: String, query: Map<String, String> = emptyMap()): String {
        val base = baseUrl.trimEnd('/')
        val tail = if (path.startsWith("/")) path else "/" + path
        val params = query.entries
            .filter { it.value.isNotBlank() }
            .sortedBy { it.key }
            .joinToString("&") { encode(it.key) + "=" + encode(it.value) }
        return if (params.isEmpty()) base + tail else base + tail + "?" + params
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 10_000L
    }
}

/** Где берём адрес и токен: на телефоне — настройки и Keystore, в тестах — память. */
interface ServerSettings {
    fun endpoint(): ServerEndpoint?
}

class InMemoryServerSettings(private var current: ServerEndpoint? = null) : ServerSettings {

    override fun endpoint(): ServerEndpoint? = current

    fun update(endpoint: ServerEndpoint?) {
        current = endpoint
    }
}