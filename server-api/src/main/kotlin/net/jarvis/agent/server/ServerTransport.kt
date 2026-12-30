package net.jarvis.agent.server

import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

data class ServerRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val timeoutMillis: Long = ServerEndpoint.DEFAULT_TIMEOUT_MILLIS,
)

/** Ответ сервера: код, текст и (для файлов) сырые байты. */
data class ServerReply(val code: Int, val body: String, val bytes: ByteArray? = null)

sealed class TransportResult {
    data class Reply(val reply: ServerReply) : TransportResult()
    object Timeout : TransportResult()
    data class Network(val reason: String) : TransportResult()
}

/** Транспорт сервера: на телефоне — HttpURLConnection, в тестах — двойник. */
interface ServerTransport {
    fun execute(request: ServerRequest): TransportResult
}

class JdkServerTransport : ServerTransport {

    override fun execute(request: ServerRequest): TransportResult {
        var connection: HttpURLConnection? = null
        return try {
            val opened = URL(request.url).openConnection() as HttpURLConnection
            connection = opened
            opened.requestMethod = request.method
            opened.connectTimeout = request.timeoutMillis.toInt()
            opened.readTimeout = request.timeoutMillis.toInt()
            for ((key, value) in request.headers) opened.setRequestProperty(key, value)
            val payload = request.body
            if (payload != null) {
                opened.doOutput = true
                val bytes = payload.toByteArray(Charsets.UTF_8)
                opened.setFixedLengthStreamingMode(bytes.size)
                opened.outputStream.use { it.write(bytes) }
            }
            val code = opened.responseCode
            val stream = if (code in 200..299) opened.inputStream else opened.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            TransportResult.Reply(ServerReply(code, String(bytes, Charsets.UTF_8), bytes))
        } catch (e: SocketTimeoutException) {
            TransportResult.Timeout
        } catch (e: Exception) {
            TransportResult.Network(e.javaClass.simpleName)
        } finally {
            connection?.disconnect()
        }
    }
}