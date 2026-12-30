package net.jarvis.agent

import net.jarvis.agent.server.HttpJarvisServerClient
import net.jarvis.agent.server.InMemoryServerSettings
import net.jarvis.agent.server.JarvisServerClient
import net.jarvis.agent.server.ServerEndpoint
import net.jarvis.agent.server.ServerReply
import net.jarvis.agent.server.ServerRequest
import net.jarvis.agent.server.ServerTransport
import net.jarvis.agent.server.TransportResult
import net.jarvis.agent.tools.server.AttachmentSink
import net.jarvis.agent.tools.server.StatementSource

/** Транспорт-двойник: отвечает по пути, запоминает запросы. */
class FakeServerTransport : ServerTransport {

    private val routes = LinkedHashMap<String, TransportResult>()
    val requests = mutableListOf<ServerRequest>()
    var fallback: TransportResult = TransportResult.Reply(ServerReply(200, "{}"))

    fun on(path: String, body: String, code: Int = 200): FakeServerTransport {
        routes[path] = TransportResult.Reply(ServerReply(code, body))
        return this
    }

    fun onResult(path: String, result: TransportResult): FakeServerTransport {
        routes[path] = result
        return this
    }

    override fun execute(request: ServerRequest): TransportResult {
        requests += request
        return routes[pathOf(request.url)] ?: fallback
    }

    fun pathOf(url: String): String = url.substringAfter("http://localhost:8150").substringBefore("?")

    fun lastMethod(): String = requests.last().method

    fun lastBody(): String? = requests.last().body

    fun queryOf(path: String): String = requests.last { pathOf(it.url) == path }.url.substringAfter("?", "")
}

fun fakeServerClient(transport: FakeServerTransport): JarvisServerClient =
    HttpJarvisServerClient(InMemoryServerSettings(ServerEndpoint("http://localhost:8150", "token")), transport)

/** Выписка-двойник: файл, который владелец выбрал в настройках. */
class FakeStatementSource(var csv: String? = null) : StatementSource {

    var reads = 0

    override suspend fun read(): String? {
        reads++
        return csv
    }
}

/** Куда сохраняется вложение: путь или null. */
class FakeAttachmentSink(private val path: String? = "Загрузки/Jarvis/file.txt") : AttachmentSink {

    val saved = mutableListOf<Pair<String, Int>>()

    override suspend fun save(name: String, bytes: ByteArray): String? {
        saved += name to bytes.size
        return path
    }
}
