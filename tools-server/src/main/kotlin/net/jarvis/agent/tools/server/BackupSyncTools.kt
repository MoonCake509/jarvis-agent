package net.jarvis.agent.tools.server

import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue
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

/** «Покажи, что синхронизировано»: старые счётчики и новый статус v2, если сервер его прислал. */
class SyncStatusTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("sync.status", "что синхронизировано", ToolCategory.SECURITY),
    client,
) {

    override fun describe(args: Args): String = "показать, что синхронизировано"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult = readJson("/api/v1/sync/status") { json ->
        val notes = json.get("notes")?.asNum()?.toInt() ?: 0
        val journal = json.get("journal")?.asNum()?.toInt() ?: 0
        val last = json.getString("last_sync")
        val base = "Синхронизировано: заметок " + notes + ", записей журнала " + journal +
            (if (last.isNullOrBlank()) "" else ". Последняя синхронизация: " + last) + "."
        ok((listOf(base) + extended(json)).joinToString(" "))
    }

    /** Новые поля v2: старый ответ без них даёт пустой список и прежний текст. */
    private fun extended(json: JsonValue): List<String> {
        val parts = ArrayList<String>()
        val cursor = json.get("cursor")
        if (cursor != null && cursor.asNum() != null) {
            parts += "Курсор синхронизации: " + (cursor.asLong() ?: 0L) + "."
        }
        val entities = json.get("entities")?.asObj()
        if (entities != null) {
            val counts = ArrayList<String>()
            for ((type, label) in ENTITY_TITLES) {
                val n = entities.entries[type]?.asNum()?.toInt() ?: 0
                if (n > 0) counts += label + " " + n
            }
            for ((type, value) in entities.entries) {
                if (ENTITY_TITLES.none { it.first == type }) {
                    val n = value.asNum()?.toInt() ?: 0
                    if (n > 0) counts += type + " " + n
                }
            }
            parts += if (counts.isEmpty()) "По типам сущностей: пока пусто." else "По типам: " + Say.list(counts) + "."
        }
        val conflicts = json.get("conflicts")
        if (conflicts != null && conflicts.asNum() != null) {
            parts += "Конфликтов: " + (conflicts.asLong() ?: 0L) + "."
        }
        if (json.get("last_push") != null) {
            val value = json.getString("last_push")
            parts += "Последняя отправка: " + (if (value.isNullOrBlank()) "ещё не было" else value) + "."
        }
        if (json.get("last_pull") != null) {
            val value = json.getString("last_pull")
            parts += "Последнее получение: " + (if (value.isNullOrBlank()) "ещё не было" else value) + "."
        }
        return parts
    }

    private companion object {
        val ENTITY_TITLES: List<Pair<String, String>> = listOf(
            "note" to "заметок",
            "journal" to "записей журнала",
            "reminder" to "напоминаний",
            "alarm" to "будильников",
            "task" to "задач",
            "list" to "списков",
            "setting" to "настроек",
            "event" to "событий",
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