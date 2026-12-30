package net.jarvis.agent.llm

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Клиент шлюза на мок-сервере: запрос, ответ, ошибки, тайм-аут, лог без токена.
 * Сервер написан на сокетах: в Android-тестах нет com.sun.net.httpserver.
 */
class LlmClientTest {

    private class Request(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
    )

    private class MockServer(private val handler: (Request) -> Pair<Int, String>) {

        private val socket = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        private val thread: Thread

        @Volatile
        private var running = true

        val requests = mutableListOf<Request>()

        val baseUrl: String get() = "http://127.0.0.1:" + socket.localPort + "/v1"

        init {
            thread = Thread {
                while (running) {
                    val accepted = try {
                        socket.accept()
                    } catch (e: Exception) {
                        null
                    }
                    if (accepted == null) continue
                    try {
                        accepted.use { serve(it) }
                    } catch (e: Exception) {
                        // соединение закрыто клиентом: следующий цикл
                    }
                }
            }
            thread.isDaemon = true
            thread.start()
        }

        fun stop() {
            running = false
            try {
                socket.close()
            } catch (e: Exception) {
                // уже закрыт
            }
        }

        private fun serve(client: Socket) {
            val request = read(client.getInputStream()) ?: return
            synchronized(requests) { requests += request }
            val (code, body) = handler(request)
            val bytes = body.toByteArray(Charsets.UTF_8)
            val head = "HTTP/1.1 " + code + " OK\r\n" +
                "Content-Type: application/json\r\n" +
                "Content-Length: " + bytes.size + "\r\n" +
                "Connection: close\r\n\r\n"
            val out = client.getOutputStream()
            out.write(head.toByteArray(Charsets.UTF_8))
            out.write(bytes)
            out.flush()
        }

        private fun read(input: InputStream): Request? {
            val head = ByteArrayOutputStream()
            var state = 0
            while (state < 4) {
                val byte = input.read()
                if (byte < 0) return null
                head.write(byte)
                state = when {
                    state == 0 && byte == 13 -> 1
                    state == 1 && byte == 10 -> 2
                    state == 2 && byte == 13 -> 3
                    state == 3 && byte == 10 -> 4
                    byte == 13 -> 1
                    else -> 0
                }
            }
            val lines = String(head.toByteArray(), Charsets.UTF_8).split("\r\n")
            val requestLine = lines.firstOrNull()?.split(" ") ?: return null
            val headers = LinkedHashMap<String, String>()
            for (line in lines.drop(1)) {
                if (line.isEmpty()) continue
                val index = line.indexOf(':')
                if (index > 0) {
                    headers[line.substring(0, index).trim().lowercase()] = line.substring(index + 1).trim()
                }
            }
            val length = headers["content-length"]?.toIntOrNull() ?: 0
            val body = ByteArray(length)
            var read = 0
            while (read < length) {
                val count = input.read(body, read, length - read)
                if (count < 0) break
                read += count
            }
            return Request(
                method = requestLine.getOrElse(0) { "" },
                path = requestLine.getOrElse(1) { "" },
                headers = headers,
                body = String(body, 0, read, Charsets.UTF_8),
            )
        }
    }

    private var server: MockServer? = null

    @After
    fun stop() {
        server?.stop()
        server = null
        LlmLog.sink = NoopLlmLogSink
    }

    private fun start(handler: (Request) -> Pair<Int, String>): MockServer {
        val mock = MockServer(handler)
        server = mock
        return mock
    }

    private fun provider(
        baseUrl: String,
        token: String = "secret-token",
        model: String = "gpt-test",
        timeout: Long = 3_000L,
        name: String = "main",
    ) = LlmProvider(name, baseUrl, model, token, timeout)

    private fun messages() = listOf(
        ChatMessage(ChatRole.SYSTEM, "правила"),
        ChatMessage(ChatRole.USER, "сколько калорий в банане"),
    )

    private val okBody = """{"choices":[{"message":{"role":"assistant","content":"ок"}}],"model":"gpt-test"}"""

    @Test
    fun requestIsOpenAiCompatible() {
        val mock = start { 200 to okBody }

        val result = HttpLlmClient(InMemoryLlmSettings(provider(mock.baseUrl))).chat(messages())

        assertTrue(result is LlmResult.Ok)
        val request = mock.requests.single()
        assertEquals("POST", request.method)
        assertEquals("/v1/chat/completions", request.path)
        assertEquals("Bearer secret-token", request.headers["authorization"])
        val json = LlmJson.parse(request.body)
        assertEquals("gpt-test", json.getString("model"))
        val items = json.getArray("messages")!!
        assertEquals(2, items.size)
        assertEquals("system", items[0].getString("role"))
        assertEquals("правила", items[0].getString("content"))
        assertEquals("user", items[1].getString("role"))
        assertEquals("сколько калорий в банане", items[1].getString("content"))
        assertEquals(false, json.get("stream")?.bool())
    }

    @Test
    fun answerIsReadFromChoices() {
        val mock = start { 200 to okBody }

        val result = HttpLlmClient(InMemoryLlmSettings(provider(mock.baseUrl))).chat(messages())

        val answer = (result as LlmResult.Ok).answer
        assertEquals("ок", answer.text)
        assertEquals("gpt-test", answer.model)
    }

    @Test
    fun httpErrorIsReportedWithCode() {
        val mock = start { 503 to """{"error":{"message":"шлюз перегружен"}}""" }

        val result = HttpLlmClient(InMemoryLlmSettings(provider(mock.baseUrl))).chat(messages())

        val failure = (result as LlmResult.Failed).failure
        assertTrue(failure is LlmFailure.Http)
        val http = failure as LlmFailure.Http
        assertEquals(503, http.code)
        assertEquals("шлюз перегружен", http.reason)
    }

    @Test
    fun unauthorizedIsReportedWithCode() {
        val mock = start { 401 to """{"error":{"message":"нет токена"}}""" }

        val result = HttpLlmClient(InMemoryLlmSettings(provider(mock.baseUrl))).chat(messages())

        val failure = (result as LlmResult.Failed).failure
        assertTrue(failure is LlmFailure.Http)
        val http = failure as LlmFailure.Http
        assertEquals(401, http.code)
        assertTrue(http.reason.isNotBlank())
        assertTrue(http.message().contains("401"))
    }

    @Test
    fun gatewayMessageIsReadFromErrorBody() {
        val transport = object : LlmTransport {
            override fun post(
                url: String,
                headers: Map<String, String>,
                body: String,
                timeoutMillis: Long,
            ): TransportResult = TransportResult.Reply(
                HttpReply(401, """{"error":{"message":"нет токена"}}"""),
            )
        }

        val client = HttpLlmClient(InMemoryLlmSettings(provider("http://127.0.0.1:1/v1")), transport)

        val failure = (client.chat(messages()) as LlmResult.Failed).failure as LlmFailure.Http
        assertEquals(401, failure.code)
        assertEquals("нет токена", failure.reason)
    }

    @Test
    fun notJsonIsBadResponse() {
        val mock = start { 200 to "это не json" }

        val result = HttpLlmClient(InMemoryLlmSettings(provider(mock.baseUrl))).chat(messages())

        assertTrue((result as LlmResult.Failed).failure is LlmFailure.BadResponse)
    }

    @Test
    fun emptyChoicesIsEmptyAnswer() {
        val mock = start { 200 to """{"choices":[]}""" }

        val result = HttpLlmClient(InMemoryLlmSettings(provider(mock.baseUrl))).chat(messages())

        assertTrue((result as LlmResult.Failed).failure is LlmFailure.EmptyAnswer)
    }

    @Test
    fun timeoutIsTimeoutFailure() {
        val mock = start {
            Thread.sleep(1_500L)
            200 to okBody
        }

        val result = HttpLlmClient(InMemoryLlmSettings(provider(mock.baseUrl, timeout = 200L))).chat(messages())

        assertTrue((result as LlmResult.Failed).failure is LlmFailure.Timeout)
    }

    @Test
    fun networkErrorIsNetworkFailure() {
        val mock = start { 200 to okBody }
        val base = mock.baseUrl
        mock.stop()
        server = null

        val result = HttpLlmClient(InMemoryLlmSettings(provider(base))).chat(messages())

        assertTrue((result as LlmResult.Failed).failure is LlmFailure.Network)
    }

    @Test
    fun notConfiguredWithoutProvider() {
        val result = HttpLlmClient(InMemoryLlmSettings(null)).chat(messages())

        assertTrue((result as LlmResult.Failed).failure is LlmFailure.NotConfigured)
    }

    @Test
    fun blankTokenIsNotConfigured() {
        val result = HttpLlmClient(InMemoryLlmSettings(provider("http://127.0.0.1:1/v1", token = ""))).chat(messages())

        assertTrue((result as LlmResult.Failed).failure is LlmFailure.NotConfigured)
    }

    @Test
    fun emptyMessagesIsBadResponse() {
        val result = HttpLlmClient(InMemoryLlmSettings(provider("http://127.0.0.1:1/v1"))).chat(emptyList())

        assertTrue((result as LlmResult.Failed).failure is LlmFailure.BadResponse)
    }

    @Test
    fun modelOverrideIsUsed() {
        val mock = start { 200 to okBody }

        HttpLlmClient(InMemoryLlmSettings(provider(mock.baseUrl))).chat(messages(), "other-model")

        assertEquals("other-model", LlmJson.parse(mock.requests.single().body).getString("model"))
    }

    @Test
    fun providerSwitchChangesEndpoint() {
        val first = start { 200 to okBody }
        val firstBase = first.baseUrl
        val second = start { 200 to okBody }
        val settings = InMemoryLlmSettings(provider(firstBase, name = "first"))
        settings.add(provider(second.baseUrl, name = "second", model = "second-model"))

        assertTrue(settings.select("second"))
        val result = HttpLlmClient(settings).chat(messages())

        assertTrue(result is LlmResult.Ok)
        assertEquals(0, first.requests.size)
        assertEquals(1, second.requests.size)
    }

    @Test
    fun tokenIsNeverLogged() {
        val log = CollectingLlmLogSink()
        LlmLog.sink = log
        val mock = start { 200 to okBody }
        val client = HttpLlmClient(InMemoryLlmSettings(provider(mock.baseUrl, token = "super-secret")))

        client.chat(messages())

        val lines = log.lines()
        assertTrue(lines.isNotEmpty())
        assertTrue(lines.any { it.contains("запрос к шлюзу") })
        assertFalse(lines.any { it.contains("super-secret") })
    }

    @Test
    fun logRecordsOnlyErrorFact() {
        val log = CollectingLlmLogSink()
        LlmLog.sink = log
        val mock = start { 500 to """{"error":{"message":"сбой"}}""" }

        HttpLlmClient(InMemoryLlmSettings(provider(mock.baseUrl, token = "super-secret"))).chat(messages())

        val lines = log.lines()
        assertTrue(lines.any { it.contains("500") })
        assertFalse(lines.any { it.contains("super-secret") })
        assertFalse(lines.any { it.contains("сколько калорий") })
    }

    @Test
    fun failureMessagesAreHonest() {
        assertTrue(LlmFailure.Timeout.message().contains("Не смог связаться"))
        assertTrue(LlmFailure.Network("нет сети").message().contains("Не смог связаться"))
        assertTrue(LlmFailure.NotConfigured.message().contains("не настроен"))
    }
}
