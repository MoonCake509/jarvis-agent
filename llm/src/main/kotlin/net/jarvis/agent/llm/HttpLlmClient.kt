package net.jarvis.agent.llm

import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

data class HttpReply(val code: Int, val body: String)

sealed class TransportResult {
    data class Reply(val reply: HttpReply) : TransportResult()
    object Timeout : TransportResult()
    data class Network(val reason: String) : TransportResult()
}

/** Транспорт шлюза: на телефоне — HttpURLConnection, в тестах — двойник. */
interface LlmTransport {
    fun post(url: String, headers: Map<String, String>, body: String, timeoutMillis: Long): TransportResult
}

class JdkLlmTransport : LlmTransport {

    override fun post(url: String, headers: Map<String, String>, body: String, timeoutMillis: Long): TransportResult {
        var connection: HttpURLConnection? = null
        return try {
            val opened = URL(url).openConnection() as HttpURLConnection
            connection = opened
            opened.requestMethod = "POST"
            opened.connectTimeout = timeoutMillis.toInt()
            opened.readTimeout = timeoutMillis.toInt()
            opened.doOutput = true
            val payload = body.toByteArray(Charsets.UTF_8)
            opened.setFixedLengthStreamingMode(payload.size)
            for ((key, value) in headers) opened.setRequestProperty(key, value)
            opened.outputStream.use { it.write(payload) }
            val code = opened.responseCode
            val stream = if (code in 200..299) opened.inputStream else opened.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            TransportResult.Reply(HttpReply(code, text))
        } catch (e: SocketTimeoutException) {
            TransportResult.Timeout
        } catch (e: Exception) {
            TransportResult.Network(e.javaClass.simpleName)
        } finally {
            connection?.disconnect()
        }
    }
}

/**
 * Клиент OpenAI-совместимого шлюза: адрес, модель и токен берутся из настроек,
 * смена провайдера — через LlmSettings, разовая смена модели — через chat(messages, model).
 * В лог уходит только факт вызова и ошибка, без токена и без текстов.
 */
class HttpLlmClient(
    private val settings: LlmSettings,
    private val transport: LlmTransport = JdkLlmTransport(),
) : LlmClient {

    override fun chat(messages: List<ChatMessage>, model: String?): LlmResult {
        val provider = settings.active()
        if (provider == null || !provider.usable()) {
            LlmLog.event("вызов отклонён: шлюз не настроен")
            return LlmResult.Failed(LlmFailure.NotConfigured)
        }
        if (messages.isEmpty()) {
            return LlmResult.Failed(LlmFailure.BadResponse("нет сообщений"))
        }
        val chosen = model?.takeIf { it.isNotBlank() } ?: provider.model
        LlmLog.event("запрос к шлюзу: модель " + chosen)
        val result = transport.post(provider.endpoint(), headers(provider), requestBody(chosen, messages), provider.timeoutMillis)
        return when (result) {
            is TransportResult.Timeout -> {
                LlmLog.event("тайм-аут шлюза")
                LlmResult.Failed(LlmFailure.Timeout)
            }
            is TransportResult.Network -> {
                LlmLog.event("ошибка сети: " + result.reason)
                LlmResult.Failed(LlmFailure.Network(result.reason))
            }
            is TransportResult.Reply -> read(result.reply, chosen)
        }
    }

    private fun headers(provider: LlmProvider): Map<String, String> = mapOf(
        "Authorization" to "Bearer " + provider.token,
        "Content-Type" to "application/json",
        "Accept" to "application/json",
    )

    private fun requestBody(model: String, messages: List<ChatMessage>): String {
        val items = messages.map { message ->
            LlmJson.obj(
                "role" to LlmJson.Str(message.role.name.lowercase()),
                "content" to LlmJson.Str(message.content),
            )
        }
        return LlmJson.write(
            LlmJson.obj(
                "model" to LlmJson.Str(model),
                "messages" to LlmJson.arr(items),
                "temperature" to LlmJson.Num(0.2),
                "stream" to LlmJson.Bool(false),
            ),
        )
    }

    private fun read(reply: HttpReply, model: String): LlmResult {
        val parsed = LlmJson.parseOrNull(reply.body)
        if (reply.code !in 200..299) {
            LlmLog.event("шлюз вернул код " + reply.code)
            return LlmResult.Failed(LlmFailure.Http(reply.code, errorMessage(parsed) ?: "код " + reply.code))
        }
        if (parsed == null) {
            LlmLog.event("ответ шлюза не разобран")
            return LlmResult.Failed(LlmFailure.BadResponse("ответ не JSON"))
        }
        val choice = parsed.getArray("choices")?.firstOrNull()
        val content = choice?.get("message")?.getString("content")
        if (content.isNullOrBlank()) {
            LlmLog.event("в ответе шлюза нет текста")
            return LlmResult.Failed(LlmFailure.EmptyAnswer)
        }
        return LlmResult.Ok(LlmAnswer(content.trim(), parsed.getString("model") ?: model))
    }

    private fun errorMessage(parsed: LlmJson?): String? {
        val error = parsed?.get("error") ?: return null
        return error.getString("message") ?: error.str()
    }
}
