package net.jarvis.agent.tools.server

import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.server.JarvisServerClient

/** «Сделай резервную копию»: архив собирает сервер. */
class BackupExportTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.write("backup.export", "сделать резервную копию", ToolCategory.SECURITY),
    client,
) {

    override fun describe(args: Args): String = "сделать резервную копию на сервере"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult =
        speak(client.post("/api/v1/backup/export", null)) { json ->
            val files = json.get("files")?.asNum()?.toInt() ?: 0
            val size = json.get("size")?.asNum() ?: 0.0
            val sha = json.getString("sha256").orEmpty()
            ok(
                "Резервная копия готова: файлов " + files + ", размер " + Say.number(size / 1024.0) + " КБ" +
                    (if (sha.length >= 12) ", sha256 " + sha.take(12) + "…" else "") + ".",
                mapOf("sha256" to sha),
            )
        }
}

/** «Покажи, что синхронизировано». */
class SyncStatusTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("sync.status", "что синхронизировано", ToolCategory.SECURITY),
    client,
) {

    override fun describe(args: Args): String = "показать, что синхронизировано"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult = readJson("/api/v1/sync/status") { json ->
        val notes = json.get("notes")?.asNum()?.toInt() ?: 0
        val journal = json.get("journal")?.asNum()?.toInt() ?: 0
        val last = json.getString("last_sync")
        ok(
            "Синхронизировано: заметок " + notes + ", записей журнала " + journal +
                (if (last.isNullOrBlank()) "" else ". Последняя синхронизация: " + last) + ".",
        )
    }
}

/** «Синхронизируй заметки»: черновик — локальные заметки и журнал уходят на сервер. */
class SyncNotesTool(
    client: JarvisServerClient,
    private val notes: NoteSource,
) : ServerTool(
    ServerSpecs.write("sync.notes", "синхронизировать заметки", ToolCategory.SECURITY),
    client,
) {

    override fun describe(args: Args): String = "синхронизировать заметки и журнал"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val items = notes.items()
        if (items.isEmpty()) {
            return ok("Локальных заметок нет: синхронизировать нечего.")
        }
        val body = Json.obj(
            "items" to Json.arr(
                items.map { item ->
                    Json.obj(
                        "client_id" to Json.str(item.clientId),
                        "kind" to Json.str(item.kind),
                        "text" to Json.str(item.text),
                        "created_at" to Json.str(item.createdAt),
                        "updated_at" to Json.str(item.updatedAt),
                    )
                },
            ),
        )
        return speak(client.post("/api/v1/sync/notes", body)) { json ->
            val accepted = json.get("accepted")?.asNum()?.toInt() ?: 0
            val updated = json.get("updated")?.asNum()?.toInt() ?: 0
            ok("Синхронизировано: отправлено " + items.size + ", принято " + accepted + ", обновлено " + updated + ".")
        }
    }
}