package net.jarvis.agent.server

import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue

/**
 * Клиент сервера Jarvis: адрес и токен из настроек, тайм-аут, честные ошибки.
 * Все методы возвращают ServerResult: либо данные, либо причина отказа.
 */
interface JarvisServerClient {

    fun get(path: String, query: Map<String, String> = emptyMap()): ServerResult<JsonValue>

    fun post(path: String, body: JsonValue? = null): ServerResult<JsonValue>

    fun postText(path: String, body: String, contentType: String = "text/plain; charset=utf-8"): ServerResult<JsonValue>

    fun delete(path: String): ServerResult<JsonValue>

    /** Файл с сервера: вложение письма или документ. */
    fun download(path: String): ServerResult<ByteArray>

    fun financeSummary(period: String, date: String? = null): ServerResult<FinanceSummary>

    fun healthSummary(date: String? = null): ServerResult<HealthSummary>

    fun steps(period: String, date: String? = null): ServerResult<Series>

    fun sleep(period: String, date: String? = null): ServerResult<Series>

    fun weight(period: String, date: String? = null): ServerResult<WeightProgress>

    fun pulse(period: String, date: String? = null): ServerResult<Series>

    fun calories(period: String, date: String? = null): ServerResult<Series>

    fun mailMessages(query: Map<String, String> = emptyMap()): ServerResult<List<MailMessage>>

    /** Проверка токена и доступности: 200 — сервер отвечает. */
    fun check(): ServerResult<JsonValue>
}

class HttpJarvisServerClient(
    private val settings: ServerSettings,
    private val transport: ServerTransport = JdkServerTransport(),
) : JarvisServerClient {

    override fun get(path: String, query: Map<String, String>): ServerResult<JsonValue> =
        call("GET", path, query, null, "application/json")

    override fun post(path: String, body: JsonValue?): ServerResult<JsonValue> =
        call("POST", path, emptyMap(), body?.let { Json.write(it) }, "application/json")

    override fun postText(path: String, body: String, contentType: String): ServerResult<JsonValue> =
        call("POST", path, emptyMap(), body, contentType)

    override fun delete(path: String): ServerResult<JsonValue> =
        call("DELETE", path, emptyMap(), null, "application/json")

    override fun download(path: String): ServerResult<ByteArray> {
        val endpoint = settings.endpoint()
        if (endpoint == null || !endpoint.usable()) {
            return ServerResult.Failed(ServerFailure.NotConfigured)
        }
        val headers = mapOf(
            "Authorization" to "Bearer " + endpoint.token,
            "Accept" to "*/*",
        )
        val request = ServerRequest("GET", endpoint.url(path), headers, null, endpoint.timeoutMillis)
        return when (val result = transport.execute(request)) {
            TransportResult.Timeout -> ServerResult.Failed(ServerFailure.Timeout)
            is TransportResult.Network -> ServerResult.Failed(ServerFailure.Network(result.reason))
            is TransportResult.Reply -> {
                val reply = result.reply
                when {
                    reply.code == 401 || reply.code == 403 -> ServerResult.Failed(ServerFailure.Unauthorized)
                    reply.code !in 200..299 -> ServerResult.Failed(errorOf(reply))
                    else -> ServerResult.Ok(reply.bytes ?: reply.body.toByteArray(Charsets.UTF_8))
                }
            }
        }
    }

    override fun check(): ServerResult<JsonValue> = get("/api/v1/auth/check")

    override fun financeSummary(period: String, date: String?): ServerResult<FinanceSummary> =
        typed(get("/api/v1/finance/summary", queryOf("period" to period, "date" to date.orEmpty()))) { Models.financeSummary(it) }

    override fun healthSummary(date: String?): ServerResult<HealthSummary> =
        typed(get("/api/v1/health/summary", queryOf("date" to date.orEmpty()))) { Models.healthSummary(it) }

    override fun steps(period: String, date: String?): ServerResult<Series> =
        typed(get("/api/v1/health/steps", queryOf("period" to period, "date" to date.orEmpty()))) { Models.series(it, "steps") }

    override fun sleep(period: String, date: String?): ServerResult<Series> =
        typed(get("/api/v1/health/sleep", queryOf("period" to period, "date" to date.orEmpty()))) { Models.series(it, "hours") }

    override fun weight(period: String, date: String?): ServerResult<WeightProgress> =
        typed(get("/api/v1/health/weight", queryOf("period" to period, "date" to date.orEmpty()))) { Models.weight(it) }

    override fun pulse(period: String, date: String?): ServerResult<Series> =
        typed(get("/api/v1/health/pulse", queryOf("period" to period, "date" to date.orEmpty()))) { Models.pulse(it) }

    override fun calories(period: String, date: String?): ServerResult<Series> =
        typed(get("/api/v1/health/calories", queryOf("period" to period, "date" to date.orEmpty()))) { Models.series(it, "kcal") }

    override fun mailMessages(query: Map<String, String>): ServerResult<List<MailMessage>> =
        typed(get("/api/v1/mail/messages", query)) { Models.mailMessages(it) }

    private fun queryOf(vararg pairs: Pair<String, String>): Map<String, String> =
        pairs.filter { it.second.isNotBlank() }.toMap()

    private fun <T> typed(result: ServerResult<JsonValue>, mapper: (JsonValue) -> T): ServerResult<T> =
        when (result) {
            is ServerResult.Ok -> try {
                ServerResult.Ok(mapper(result.value))
            } catch (e: RuntimeException) {
                ServerResult.Failed(ServerFailure.BadResponse("не разобрал ответ: " + e.javaClass.simpleName))
            }
            is ServerResult.Failed -> result
        }

    private fun call(
        method: String,
        path: String,
        query: Map<String, String>,
        body: String?,
        contentType: String,
    ): ServerResult<JsonValue> {
        val endpoint = settings.endpoint()
        if (endpoint == null || !endpoint.usable()) {
            return ServerResult.Failed(ServerFailure.NotConfigured)
        }
        val headers = mapOf(
            "Authorization" to "Bearer " + endpoint.token,
            "Accept" to "application/json",
            "Content-Type" to contentType,
        )
        val request = ServerRequest(method, endpoint.url(path, query), headers, body, endpoint.timeoutMillis)
        return when (val result = transport.execute(request)) {
            TransportResult.Timeout -> ServerResult.Failed(ServerFailure.Timeout)
            is TransportResult.Network -> ServerResult.Failed(ServerFailure.Network(result.reason))
            is TransportResult.Reply -> read(result.reply)
        }
    }

    private fun read(reply: ServerReply): ServerResult<JsonValue> {
        if (reply.code == 401 || reply.code == 403) {
            return ServerResult.Failed(ServerFailure.Unauthorized)
        }
        val parsed = Json.parseOrNull(reply.body)
        if (reply.code !in 200..299) {
            return ServerResult.Failed(errorOf(reply, parsed))
        }
        if (parsed == null) {
            return ServerResult.Failed(ServerFailure.BadResponse("ответ не JSON"))
        }
        return ServerResult.Ok(parsed)
    }

    private fun errorOf(reply: ServerReply, parsed: JsonValue? = Json.parseOrNull(reply.body)): ServerFailure {
        val error = parsed?.get("error")
        return ServerFailure.Http(
            code = reply.code,
            errorCode = error?.getString("code") ?: ("http_" + reply.code),
            reason = error?.getString("message") ?: ("Сервер ответил кодом " + reply.code + "."),
        )
    }
}