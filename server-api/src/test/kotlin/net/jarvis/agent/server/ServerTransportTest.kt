package net.jarvis.agent.server

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Транспорт на настоящем HTTP: локальный сервер поднимается на свободном порту.
 * Сервер — обычный сокет: так тест не зависит от com.sun.net.httpserver, которого
 * нет в тестовом classpath Android.
 */
class ServerTransportTest {

    private lateinit var socket: ServerSocket
    private var port = 0
    private val seen = CopyOnWriteArrayList<Map<String, String>>()
    private lateinit var worker: Thread

    @Before
    fun start() {
        socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        port = socket.localPort
        worker = Thread { serve() }
        worker.isDaemon = true
        worker.start()
    }

    @After
    fun stop() {
        runCatching { socket.close() }
        worker.join(2_000)
    }

    private fun url(path: String) = "http://127.0.0.1:" + port + path

    @Test
    fun getReturnsCodeAndBody() {
        val result = JdkServerTransport().execute(ServerRequest("GET", url("/ok")))
        assertTrue(result is TransportResult.Reply)
        val reply = (result as TransportResult.Reply).reply
        assertEquals(200, reply.code)
        assertEquals("{\"ok\":true}", reply.body)
    }

    @Test
    fun postSendsBody() {
        val result = JdkServerTransport().execute(
            ServerRequest("POST", url("/echo"), mapOf("Content-Type" to "application/json"), "{\"amount\":500}"),
        )
        assertEquals("{\"amount\":500}", (result as TransportResult.Reply).reply.body)
    }

    @Test
    fun headersAreForwarded() {
        JdkServerTransport().execute(
            ServerRequest("GET", url("/ok"), mapOf("Authorization" to "Bearer token-123")),
        )
        assertEquals("Bearer token-123", seen.last()["authorization"])
    }

    @Test
    fun errorStatusReadsErrorStream() {
        val result = JdkServerTransport().execute(ServerRequest("GET", url("/fail")))
        val reply = (result as TransportResult.Reply).reply
        assertEquals(404, reply.code)
        assertTrue(reply.body.contains("not_found"))
    }

    @Test
    fun bytesArePreserved() {
        val result = JdkServerTransport().execute(ServerRequest("GET", url("/ok")))
        val reply = (result as TransportResult.Reply).reply
        assertTrue(reply.bytes != null)
        assertEquals("{\"ok\":true}", String(reply.bytes!!, Charsets.UTF_8))
    }

    @Test
    fun unreachableHostIsNetworkError() {
        val result = JdkServerTransport().execute(ServerRequest("GET", "http://127.0.0.1:1/ok", emptyMap(), null, 2000L))
        assertTrue(result is TransportResult.Network)
    }

    @Test
    fun slowServerIsTimeout() {
        val result = JdkServerTransport().execute(ServerRequest("GET", url("/slow"), emptyMap(), null, 300L))
        assertTrue("ожидался тайм-аут, получено: " + result, result is TransportResult.Timeout)
    }

    private fun serve() {
        while (!socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (e: Exception) {
                return
            }
            try {
                handle(client)
            } catch (e: Exception) {
                // клиент отвалился по тайм-ауту — сервер продолжает работать
            } finally {
                runCatching { client.close() }
            }
        }
    }

    private fun handle(client: Socket) {
        val input = client.getInputStream()
        val requestLine = readLine(input) ?: return
        val path = requestLine.split(' ').getOrNull(1).orEmpty()
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        val body = String(input.readNBytes(length), StandardCharsets.UTF_8)
        seen += headers
        when {
            path.startsWith("/echo") -> respond(client, 200, body)
            path.startsWith("/fail") -> respond(client, 404, FAIL_BODY)
            path.startsWith("/slow") -> {
                Thread.sleep(1_500)
                respond(client, 200, "{}")
            }
            else -> respond(client, 200, "{\"ok\":true}")
        }
    }

    /** Строка запроса или заголовка: до перевода строки, без CRLF. */
    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (true) {
            val next = input.read()
            if (next < 0) return if (line.isEmpty()) null else line.toString()
            if (next == LF) return line.toString().removeSuffix("\r")
            line.append(next.toChar())
        }
    }

    private fun respond(client: Socket, code: Int, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val output: OutputStream = client.getOutputStream()
        val head = "HTTP/1.1 " + code + " " + reason(code) + "\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: " + bytes.size + "\r\n" +
            "Connection: close\r\n" +
            "\r\n"
        output.write(head.toByteArray(StandardCharsets.UTF_8))
        output.write(bytes)
        output.flush()
    }

    private fun reason(code: Int): String = if (code == 200) "OK" else "Not Found"

    private companion object {
        const val LF = '\n'.code
        const val FAIL_BODY = "{\"error\":{\"code\":\"not_found\",\"message\":\"Нет такого\"}}"
    }
}
