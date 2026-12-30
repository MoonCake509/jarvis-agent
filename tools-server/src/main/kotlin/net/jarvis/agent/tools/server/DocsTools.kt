package net.jarvis.agent.tools.server

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.server.JarvisServerClient
import net.jarvis.agent.server.ServerResult
import java.net.URLEncoder

/** «Покажи документ «Договор»». */
class DocsShowTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("docs.show", "показать документ", ToolCategory.MAIL, ArgField("title", ArgType.TEXT)),
    client,
) {

    override fun describe(args: Args): String = "показать документ «" + (args.text("title") ?: "") + "»"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val title = args.text("title")?.trim().orEmpty()
        if (title.isEmpty()) return refuse("Не понял, какой документ.", "no_title")
        val id = findId(title) ?: return refuse("Документа «" + title + "» не нашёл.", "doc_not_found")
        return readJson("/api/v1/documents/" + id) { json ->
            val text = json.getString("text").orEmpty()
            ok("Документ «" + (json.getString("title") ?: title) + "»: " + Say.cut(text))
        }
    }

    private suspend fun findId(title: String): String? {
        val result = client.get("/api/v1/documents", mapOf("query" to title))
        val items = (result as? ServerResult.Ok)?.value?.getArray("items").orEmpty()
        val found = items.firstOrNull { (it.getString("title") ?: "").contains(title, ignoreCase = true) } ?: items.firstOrNull()
        return found?.get("id")?.let { value ->
            value.asNum()?.toLong()?.toString() ?: value.asStr()
        }
    }
}

/** «Найди в документах упоминание «отпуск»». */
class DocsSearchTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("docs.search", "поиск по документам", ToolCategory.MAIL, ArgField("query", ArgType.TEXT)),
    client,
) {

    override fun describe(args: Args): String = "найти в документах «" + (args.text("query") ?: "") + "»"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val query = args.text("query")?.trim().orEmpty()
        if (query.isEmpty()) return refuse("Не понял, что искать.", "no_query")
        return readJson("/api/v1/documents", mapOf("query" to query)) { json ->
            val items = json.getArray("items").orEmpty()
            if (items.isEmpty()) {
                ok("В документах «" + query + "» не встречается.")
            } else {
                val titles = items.take(5).joinToString(", ") { it.getString("title") ?: "документ" }
                ok("Нашёл в документах: " + items.size + ". " + titles + ".")
            }
        }
    }
}

/** «Создай документ с текстом». */
class DocsCreateTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.write(
        "docs.create",
        "создать документ",
        ToolCategory.MAIL,
        ArgField("text", ArgType.TEXT),
        ArgField("title", ArgType.TEXT, required = false),
        ArgField("format", ArgType.TEXT, required = false),
    ),
    client,
) {

    override fun describe(args: Args): String = "создать документ: " + Say.cut(args.text("text") ?: "", 60)

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val text = args.text("text")?.trim().orEmpty()
        if (text.isEmpty()) return refuse("Не понял, какой текст положить в документ.", "no_text")
        val title = args.text("title")?.trim().orEmpty().ifEmpty { Say.cut(text, 40) }
        val body = Json.obj(
            "title" to Json.str(title),
            "text" to Json.str(text),
            "format" to Json.str(args.text("format") ?: "txt"),
        )
        return speak(client.post("/api/v1/documents", body)) { json ->
            ok("Создал документ «" + (json.getString("title") ?: title) + "».")
        }
    }
}

/**
 * «Отправь документ в Telegram»: честный отказ. TDLib не подключён (ADR-036),
 * сервер отвечает 503 telegram_not_connected, и инструмент передаёт этот ответ.
 */
class DocsSendTelegramTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.external("docs.send_telegram", "отправить документ в Telegram", ToolCategory.MAIL, ArgField("title", ArgType.TEXT, required = false)),
    client,
) {

    override fun describe(args: Args): String = "отправить документ в Telegram"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val title = args.text("title")?.trim().orEmpty()
        val id = if (title.isEmpty()) null else findId(title)
        if (title.isNotEmpty() && id == null) {
            return refuse("Документа «" + title + "» не нашёл.", "doc_not_found")
        }
        val path = "/api/v1/documents/" + (id ?: "0") + "/send-telegram"
        return when (val result = client.post(path, null)) {
            is ServerResult.Failed -> failed(result)
            is ServerResult.Ok -> refuse("Telegram не подключён: TDLib отложен (ADR-036). Документ не отправлен.", "telegram_not_connected")
        }
    }

    private suspend fun findId(title: String): String? {
        val result = client.get("/api/v1/documents", mapOf("query" to title))
        val items = (result as? ServerResult.Ok)?.value?.getArray("items").orEmpty()
        val found = items.firstOrNull { (it.getString("title") ?: "").contains(title, ignoreCase = true) } ?: items.firstOrNull()
        return found?.get("id")?.let { value -> value.asNum()?.toLong()?.toString() ?: value.asStr() }
    }
}

/** Кодирование идентификатора документа в пути. */
internal fun encodeDocId(id: String): String = URLEncoder.encode(id, "UTF-8")