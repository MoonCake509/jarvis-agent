package net.jarvis.agent.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Транспорт-двойник: отдаёт заранее заданные ответы и запоминает запросы. */
class FakeTransport(vararg results: TransportResult) : ServerTransport {

    val requests = mutableListOf<ServerRequest>()
    private val queue = results.toMutableList()

    override fun execute(request: ServerRequest): TransportResult {
        requests += request
        return if (queue.isEmpty()) TransportResult.Reply(ServerReply(200, "{}")) else queue.removeAt(0)
    }

    fun last(): ServerRequest = requests.last()
}

class ServerClientTest {

    private val endpoint = ServerEndpoint("http://localhost:8150", "secret-token")

    private fun clientOf(
        endpoint: ServerEndpoint? = this.endpoint,
        vararg results: TransportResult,
    ): Pair<HttpJarvisServerClient, FakeTransport> {
        val transport = FakeTransport(*results)
        return HttpJarvisServerClient(InMemoryServerSettings(endpoint), transport) to transport
    }

    private fun reply(code: Int, body: String) = TransportResult.Reply(ServerReply(code, body))

    // --- адрес и настройки ---

    @Test
    fun urlWithoutQuery() {
        assertEquals("http://localhost:8150/api/v1/auth/check", endpoint.url("/api/v1/auth/check"))
    }

    @Test
    fun urlAddsLeadingSlash() {
        assertEquals("http://localhost:8150/api/v1/auth/check", endpoint.url("api/v1/auth/check"))
    }

    @Test
    fun urlTrimsTrailingSlash() {
        val withSlash = endpoint.copy(baseUrl = "http://localhost:8150/")
        assertEquals("http://localhost:8150/api/v1/auth/check", withSlash.url("/api/v1/auth/check"))
    }

    @Test
    fun urlSortsQueryParameters() {
        assertEquals(
            "http://localhost:8150/api/v1/finance/summary?date=2026-12-30&period=month",
            endpoint.url("/api/v1/finance/summary", mapOf("period" to "month", "date" to "2026-12-30")),
        )
    }

    @Test
    fun urlSkipsBlankParameters() {
        assertEquals(
            "http://localhost:8150/api/v1/health/summary",
            endpoint.url("/api/v1/health/summary", mapOf("date" to "")),
        )
    }

    @Test
    fun urlEncodesCyrillic() {
        val url = endpoint.url("/api/v1/health/food-estimate", mapOf("name" to "овсянка"))
        assertTrue(url.endsWith("name=" + java.net.URLEncoder.encode("овсянка", "UTF-8")))
    }

    @Test
    fun endpointUsableRequiresBothFields() {
        assertTrue(endpoint.usable())
        assertFalse(endpoint.copy(baseUrl = " ").usable())
        assertFalse(endpoint.copy(token = "").usable())
    }

    // --- отказы без настройки ---

    @Test
    fun notConfiguredWithoutEndpoint() {
        val (client, transport) = clientOf(null)
        val result = client.get("/api/v1/auth/check")
        assertEquals(ServerFailure.NotConfigured, result.failureOrNull())
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun notConfiguredWithBlankBaseUrl() {
        val (client, _) = clientOf(endpoint.copy(baseUrl = ""))
        assertEquals(ServerFailure.NotConfigured, client.get("/api/v1/auth/check").failureOrNull())
    }

    @Test
    fun notConfiguredWithBlankToken() {
        val (client, _) = clientOf(endpoint.copy(token = " "))
        assertEquals(ServerFailure.NotConfigured, client.get("/api/v1/auth/check").failureOrNull())
    }

    // --- запросы ---

    @Test
    fun getSendsBearerToken() {
        val (client, transport) = clientOf(results = arrayOf(reply(200, "{}")))
        client.get("/api/v1/auth/check")
        assertEquals("Bearer secret-token", transport.last().headers["Authorization"])
        assertEquals("GET", transport.last().method)
        assertNull(transport.last().body)
    }

    @Test
    fun getBuildsUrlWithQuery() {
        val (client, transport) = clientOf(results = arrayOf(reply(200, "{}")))
        client.get("/api/v1/finance/summary", mapOf("period" to "month"))
        assertEquals("http://localhost:8150/api/v1/finance/summary?period=month", transport.last().url)
    }

    @Test
    fun postSendsJsonBody() {
        val (client, transport) = clientOf(results = arrayOf(reply(200, "{}")))
        client.post("/api/v1/finance/transactions", net.jarvis.agent.core.Json.obj("amount" to net.jarvis.agent.core.Json.num(-500.0)))
        assertEquals("POST", transport.last().method)
        assertEquals("application/json", transport.last().headers["Content-Type"])
        assertEquals("{\"amount\":-500}", transport.last().body)
    }

    @Test
    fun postTextSendsRawBody() {
        val (client, transport) = clientOf(results = arrayOf(reply(200, "{}")))
        client.postText("/api/v1/finance/import?format=csv", "date;amount", "text/csv; charset=utf-8")
        assertEquals("date;amount", transport.last().body)
        assertEquals("text/csv; charset=utf-8", transport.last().headers["Content-Type"])
    }

    @Test
    fun deleteUsesDeleteMethod() {
        val (client, transport) = clientOf(results = arrayOf(reply(200, "{\"deleted\":true}")))
        val result = client.delete("/api/v1/finance/rules/3")
        assertEquals("DELETE", transport.last().method)
        assertTrue(result.ok)
    }

    @Test
    fun timeoutIsMapped() {
        val (client, _) = clientOf(results = arrayOf(TransportResult.Timeout))
        assertEquals(ServerFailure.Timeout, client.get("/api/v1/auth/check").failureOrNull())
    }

    @Test
    fun networkErrorIsMapped() {
        val (client, _) = clientOf(results = arrayOf(TransportResult.Network("ConnectException")))
        val failure = client.get("/api/v1/auth/check").failureOrNull()
        assertTrue(failure is ServerFailure.Network)
        assertEquals("ConnectException", (failure as ServerFailure.Network).reason)
    }

    // --- ответы ---

    @Test
    fun okResponseIsParsed() {
        val (client, _) = clientOf(results = arrayOf(reply(200, "{\"count\":3}")))
        val result = client.get("/api/v1/mail/unread-count")
        assertTrue(result.ok)
        assertEquals(3.0, result.valueOrNull()?.get("count")?.asNum())
    }

    @Test
    fun unauthorizedOn401() {
        val (client, _) = clientOf(results = arrayOf(reply(401, "{\"error\":{\"code\":\"unauthorized\"}}")))
        assertEquals(ServerFailure.Unauthorized, client.get("/api/v1/auth/check").failureOrNull())
    }

    @Test
    fun unauthorizedOn403() {
        val (client, _) = clientOf(results = arrayOf(reply(403, "")))
        assertEquals(ServerFailure.Unauthorized, client.get("/api/v1/auth/check").failureOrNull())
    }

    @Test
    fun httpErrorMapsCodeAndMessage() {
        val (client, _) = clientOf(
            results = arrayOf(reply(503, "{\"error\":{\"code\":\"telegram_not_connected\",\"message\":\"Telegram не подключён\"}}")),
        )
        val failure = client.post("/api/v1/documents/1/send-telegram", null).failureOrNull()
        assertTrue(failure is ServerFailure.Http)
        val http = failure as ServerFailure.Http
        assertEquals(503, http.code)
        assertEquals("telegram_not_connected", http.errorCode)
        assertEquals("Telegram не подключён", http.reason)
    }

    @Test
    fun httpErrorWithoutJsonBody() {
        val (client, _) = clientOf(results = arrayOf(reply(500, "Internal Server Error")))
        val failure = client.get("/api/v1/auth/check").failureOrNull()
        assertTrue(failure is ServerFailure.Http)
        assertEquals("http_500", (failure as ServerFailure.Http).errorCode)
    }

    @Test
    fun badResponseOnNonJsonSuccess() {
        val (client, _) = clientOf(results = arrayOf(reply(200, "не json")))
        assertTrue(client.get("/api/v1/auth/check").failureOrNull() is ServerFailure.BadResponse)
    }

    // --- разбор моделей ---

    @Test
    fun financeSummaryIsParsed() {
        val body = """
            {"period":{"label":"декабрь 2026","from":"2026-12-01","to":"2026-12-30"},
             "total":1500.5,"count":4,
             "by_category":[{"category":"кафе","amount":1000.0,"share":0.66},{"category":"такси","amount":500.5,"share":0.34}],
             "previous":{"total":1200.0,"delta":300.5,"delta_pct":25.0}}
        """.trimIndent()
        val (client, transport) = clientOf(results = arrayOf(reply(200, body)))
        val summary = client.financeSummary("month", "2026-12-30").valueOrNull()
        assertNotNull(summary)
        assertEquals("декабрь 2026", summary!!.label)
        assertEquals(1500.5, summary.total, 0.001)
        assertEquals(4, summary.count)
        assertEquals(2, summary.byCategory.size)
        assertEquals("кафе", summary.byCategory[0].category)
        assertEquals(1200.0, summary.previousTotal!!, 0.001)
        assertEquals(25.0, summary.deltaPct!!, 0.001)
        assertEquals("http://localhost:8150/api/v1/finance/summary?date=2026-12-30&period=month", transport.last().url)
    }

    @Test
    fun financeSummaryWithoutCategories() {
        val (client, _) = clientOf(results = arrayOf(reply(200, "{\"total\":0,\"count\":0}")))
        val summary = client.financeSummary("week").valueOrNull()!!
        assertTrue(summary.byCategory.isEmpty())
        assertNull(summary.previousTotal)
        assertEquals("", summary.label)
    }

    @Test
    fun healthSummaryIsParsed() {
        val body = """
            {"date":"2026-12-30","steps":8421,"sleep_hours":7.5,"weight_kg":78.2,"pulse_avg":62,"calories":540.0,"water_ml":1250}
        """.trimIndent()
        val (client, _) = clientOf(results = arrayOf(reply(200, body)))
        val summary = client.healthSummary("2026-12-30").valueOrNull()!!
        assertEquals(8421, summary.steps)
        assertEquals(7.5, summary.sleepHours, 0.001)
        assertEquals(78.2, summary.weightKg!!, 0.001)
        assertEquals(62, summary.pulseAvg)
        assertEquals(1250, summary.waterMl)
    }

    @Test
    fun healthSummaryDefaultsForMissingFields() {
        val (client, _) = clientOf(results = arrayOf(reply(200, "{\"date\":\"2026-12-30\"}")))
        val summary = client.healthSummary(null).valueOrNull()!!
        assertEquals(0, summary.steps)
        assertNull(summary.weightKg)
        assertNull(summary.pulseAvg)
    }

    @Test
    fun stepsSeriesIsParsed() {
        val body = """
            {"period":{"label":"неделя"},"total":70000,"average":10000.0,
             "days":[{"date":"2026-12-29","steps":12000},{"date":"2026-12-30","steps":9000}]}
        """.trimIndent()
        val (client, _) = clientOf(results = arrayOf(reply(200, body)))
        val series = client.steps("week", "2026-12-30").valueOrNull()!!
        assertEquals(70000.0, series.total, 0.001)
        assertEquals(2, series.points.size)
        assertEquals(12000.0, series.points[0].value, 0.001)
    }

    @Test
    fun sleepSeriesIsParsed() {
        val body = "{\"period\":{\"label\":\"сегодня\"},\"total\":7.5,\"average\":7.5,\"days\":[{\"date\":\"2026-12-30\",\"hours\":7.5}]}"
        val (client, _) = clientOf(results = arrayOf(reply(200, body)))
        val series = client.sleep("today").valueOrNull()!!
        assertEquals(7.5, series.points[0].value, 0.001)
    }

    @Test
    fun weightProgressIsParsed() {
        val body = """
            {"period":{"label":"месяц"},"current":78.0,"start":80.0,"delta":-2.0,
             "points":[{"date":"2026-12-01","kg":80.0},{"date":"2026-12-30","kg":78.0}]}
        """.trimIndent()
        val (client, _) = clientOf(results = arrayOf(reply(200, body)))
        val progress = client.weight("month").valueOrNull()!!
        assertEquals(78.0, progress.current!!, 0.001)
        assertEquals(-2.0, progress.delta!!, 0.001)
        assertEquals(2, progress.points.size)
    }

    @Test
    fun pulseSeriesIsParsed() {
        val body = "{\"period\":{\"label\":\"неделя\"},\"average\":64.0,\"min\":55,\"max\":80,\"points\":[{\"date\":\"2026-12-30\",\"bpm\":64}]}"
        val (client, _) = clientOf(results = arrayOf(reply(200, body)))
        val series = client.pulse("week").valueOrNull()!!
        assertEquals(64.0, series.average, 0.001)
        assertEquals(80.0, series.total, 0.001)
        assertEquals(64.0, series.points[0].value, 0.001)
    }

    @Test
    fun caloriesSeriesIsParsed() {
        val body = "{\"period\":{\"label\":\"сегодня\"},\"total\":540.0,\"average\":540.0,\"days\":[{\"date\":\"2026-12-30\",\"kcal\":540.0}]}"
        val (client, _) = clientOf(results = arrayOf(reply(200, body)))
        assertEquals(540.0, client.calories("today").valueOrNull()!!.total, 0.001)
    }

    @Test
    fun mailMessagesAreParsed() {
        val body = """
            {"items":[{"id":"1","from":"bank@example.com","subject":"Выписка","date":"2026-11-15","unread":true,"has_attachments":true,"snippet":"Ваша выписка"}],
             "total":1}
        """.trimIndent()
        val (client, _) = clientOf(results = arrayOf(reply(200, body)))
        val messages = client.mailMessages(mapOf("query" to "банк")).valueOrNull()!!
        assertEquals(1, messages.size)
        assertEquals("bank@example.com", messages[0].from)
        assertTrue(messages[0].unread)
        assertTrue(messages[0].hasAttachments)
    }

    @Test
    fun mailMessagesEmptyList() {
        val (client, _) = clientOf(results = arrayOf(reply(200, "{\"items\":[],\"total\":0}")))
        assertTrue(client.mailMessages().valueOrNull()!!.isEmpty())
    }

    @Test
    fun checkCallsAuthEndpoint() {
        val (client, transport) = clientOf(results = arrayOf(reply(200, "{\"ok\":true}")))
        assertTrue(client.check().ok)
        assertEquals("http://localhost:8150/api/v1/auth/check", transport.last().url)
    }

    // --- файлы ---

    @Test
    fun downloadReturnsBytes() {
        val (client, _) = clientOf(results = arrayOf(TransportResult.Reply(ServerReply(200, "", "привет".toByteArray(Charsets.UTF_8)))))
        val bytes = client.download("/api/v1/documents/1/download").valueOrNull()!!
        assertEquals("привет", String(bytes, Charsets.UTF_8))
    }

    @Test
    fun downloadFallsBackToBodyBytes() {
        val (client, _) = clientOf(results = arrayOf(reply(200, "текст")))
        assertEquals("текст", String(client.download("/api/v1/documents/1/download").valueOrNull()!!, Charsets.UTF_8))
    }

    @Test
    fun downloadUnauthorized() {
        val (client, _) = clientOf(results = arrayOf(reply(401, "")))
        assertEquals(ServerFailure.Unauthorized, client.download("/api/v1/documents/1/download").failureOrNull())
    }

    @Test
    fun downloadNotConfigured() {
        val (client, _) = clientOf(null)
        assertEquals(ServerFailure.NotConfigured, client.download("/api/v1/documents/1/download").failureOrNull())
    }

    // --- сообщения об отказах ---

    @Test
    fun failureMessagesAreHonest() {
        val messages = listOf(
            ServerFailure.NotConfigured.message(),
            ServerFailure.Unauthorized.message(),
            ServerFailure.Timeout.message(),
            ServerFailure.Network("ConnectException").message(),
            ServerFailure.Http(503, "not_configured", "Почта не настроена.").message(),
            ServerFailure.BadResponse("ответ не JSON").message(),
        )
        for (message in messages) {
            assertTrue(message.isNotBlank())
            assertFalse(message.contains("Exception"))
        }
        assertEquals("Почта не настроена.", ServerFailure.Http(503, "not_configured", "Почта не настроена.").message())
    }

    @Test
    fun failureCodes() {
        assertEquals("not_configured", ServerFailure.NotConfigured.code())
        assertEquals("unauthorized", ServerFailure.Unauthorized.code())
        assertEquals("timeout", ServerFailure.Timeout.code())
        assertEquals("network", ServerFailure.Network("x").code())
        assertEquals("telegram_not_connected", ServerFailure.Http(503, "telegram_not_connected", "").code())
        assertEquals("bad_response", ServerFailure.BadResponse("x").code())
    }

    @Test
    fun serverResultHelpers() {
        val ok: ServerResult<String> = ServerResult.Ok("значение")
        val failed: ServerResult<String> = ServerResult.Failed(ServerFailure.Timeout)
        assertTrue(ok.ok)
        assertEquals("значение", ok.valueOrNull())
        assertNull(ok.failureOrNull())
        assertFalse(failed.ok)
        assertNull(failed.valueOrNull())
        assertEquals(ServerFailure.Timeout, failed.failureOrNull())
    }

    @Test
    fun inMemorySettingsUpdates() {
        val settings = InMemoryServerSettings()
        assertNull(settings.endpoint())
        settings.update(endpoint)
        assertEquals(endpoint, settings.endpoint())
        settings.update(null)
        assertNull(settings.endpoint())
    }
}