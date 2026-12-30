package net.jarvis.agent.tools.server

import net.jarvis.agent.server.HttpJarvisServerClient
import net.jarvis.agent.server.InMemoryServerSettings
import net.jarvis.agent.server.JarvisServerClient
import net.jarvis.agent.server.ServerEndpoint
import net.jarvis.agent.server.ServerReply
import net.jarvis.agent.server.ServerRequest
import net.jarvis.agent.server.ServerTransport
import net.jarvis.agent.server.TransportResult

/** Транспорт-двойник: отвечает по пути, запоминает запросы. */
class FakeTransport : ServerTransport {

    private val routes = LinkedHashMap<String, TransportResult>()
    val requests = mutableListOf<ServerRequest>()
    var fallback: TransportResult = TransportResult.Reply(ServerReply(200, "{}"))

    fun on(path: String, body: String, code: Int = 200): FakeTransport {
        routes[path] = TransportResult.Reply(ServerReply(code, body))
        return this
    }

    fun onResult(path: String, result: TransportResult): FakeTransport {
        routes[path] = result
        return this
    }

    override fun execute(request: ServerRequest): TransportResult {
        requests += request
        val path = pathOf(request.url)
        return routes[path] ?: fallback
    }

    private fun pathOf(url: String): String = url.substringAfter("http://localhost:8150").substringBefore("?")

    fun lastUrl(): String = requests.last().url

    fun lastMethod(): String = requests.last().method

    fun lastBody(): String? = requests.last().body

    fun callsTo(path: String): Int = requests.count { pathOf(it.url) == path }

    fun queryOf(path: String): String =
        requests.last { pathOf(it.url) == path }.url.substringAfter("?", "")
}

fun fakeClient(transport: FakeTransport): JarvisServerClient =
    HttpJarvisServerClient(InMemoryServerSettings(ServerEndpoint("http://localhost:8150", "token")), transport)

class FakeStatementSource(private val csv: String?) : StatementSource {

    var reads = 0

    override suspend fun read(): String? {
        reads++
        return csv
    }
}

class FakeReminderPort(private val ok: Boolean = true) : ReminderPort {

    val created = mutableListOf<Pair<Long, String>>()

    override suspend fun create(triggerAtMillis: Long, text: String): Boolean {
        created += triggerAtMillis to text
        return ok
    }
}

class FakeNoteSource(private val items: List<SyncItem>) : NoteSource {
    override suspend fun items(): List<SyncItem> = items
}

class FakeAttachmentSink(private val path: String? = "/storage/emulated/0/Download/file.txt") : AttachmentSink {

    val saved = mutableListOf<Pair<String, Int>>()

    override suspend fun save(name: String, bytes: ByteArray): String? {
        saved += name to bytes.size
        return path
    }
}

class FakeOpener : ScreenOpener {
    val opened = mutableListOf<String>()

    override fun open(screen: String) {
        opened += screen
    }
}