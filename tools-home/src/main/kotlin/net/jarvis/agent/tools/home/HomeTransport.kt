package net.jarvis.agent.tools.home

import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

sealed interface HomeTransportResult {
    data class Reply(val code: Int, val body: String) : HomeTransportResult
    object Timeout : HomeTransportResult
    data class Network(val reason: String) : HomeTransportResult
}

interface HomeTransport {
    suspend fun get(path: String): HomeTransportResult
    suspend fun post(path: String, body: String): HomeTransportResult
}

/** Где взять адрес и токен Home Assistant. Пусто/null — хаб не настроен. */
interface HomeSettings {
    fun baseUrl(): String?
    fun token(): String?
}

class InMemoryHomeSettings(private var url: String? = null, private var key: String? = null) : HomeSettings {

    override fun baseUrl(): String? = url

    override fun token(): String? = key

    fun update(baseUrl: String?, token: String?) {
        url = baseUrl
        key = token
    }
}

/**
 * Транспорт Home Assistant через HttpURLConnection: новых зависимостей нет.
 * Токен уходит только в заголовке Authorization и в сообщения не попадает.
 */
class HttpHomeTransport(
    private val baseUrl: String,
    private val token: String,
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
) : HomeTransport {

    override suspend fun get(path: String): HomeTransportResult = call("GET", path, null)

    override suspend fun post(path: String, body: String): HomeTransportResult = call("POST", path, body)

    private fun call(method: String, path: String, body: String?): HomeTransportResult {
        var connection: HttpURLConnection? = null
        return try {
            val base = baseUrl.trimEnd('/')
            val tail = if (path.startsWith("/")) path else "/" + path
            val opened = URL(base + tail).openConnection() as HttpURLConnection
            connection = opened
            opened.requestMethod = method
            val timeout = timeoutMillis.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
            opened.connectTimeout = timeout
            opened.readTimeout = timeout
            opened.setRequestProperty("Authorization", "Bearer " + token)
            opened.setRequestProperty("Accept", "application/json")
            if (body != null) {
                opened.doOutput = true
                opened.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val bytes = body.toByteArray(Charsets.UTF_8)
                opened.setFixedLengthStreamingMode(bytes.size)
                opened.outputStream.use { it.write(bytes) }
            }
            val code = opened.responseCode
            val stream = if (code in 200..299) opened.inputStream else opened.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            HomeTransportResult.Reply(code, String(bytes, Charsets.UTF_8))
        } catch (e: SocketTimeoutException) {
            HomeTransportResult.Timeout
        } catch (e: Exception) {
            HomeTransportResult.Network(e.javaClass.simpleName)
        } finally {
            connection?.disconnect()
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 5000L
    }
}
