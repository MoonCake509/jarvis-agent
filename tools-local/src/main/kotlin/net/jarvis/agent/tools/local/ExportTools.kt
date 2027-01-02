package net.jarvis.agent.tools.local

import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.Journal
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Что ответило хранилище файлов на попытку записи. */
sealed class ExportResult {
    data class Written(val name: String, val bytes: Long) : ExportResult()
    object NeedsPermission : ExportResult()
    data class Failed(val reason: String) : ExportResult()
}

/**
 * Куда писать экспорт. На телефоне — Storage Access Framework,
 * в тестах — папка на диске.
 */
interface ExportSink {
    suspend fun write(name: String, bytes: ByteArray): ExportResult

    /** Прочитать последний записанный файл: проверка результата по данным. */
    suspend fun readLast(): ByteArray?
}

/**
 * Сборка выгрузки: ZIP с одним JSON-файлом. Формат читается без агента,
 * поэтому экспорт не привязан к приложению.
 */
object ExportBuilder {

    const val FORMAT = "jarvis-export"
    const val VERSION = 1L
    const val ENTRY = "jarvis-export.json"
    const val JOURNAL_LIMIT = 2_000

    suspend fun build(store: LocalStore, journal: Journal, nowMillis: Long): ByteArray {
        val journalSize = journal.size()
        val entries = journal.recent(minOf(journalSize, JOURNAL_LIMIT))
        val counts = Json.obj(
            "alarms" to Json.num(store.alarms().size),
            "timers" to Json.num(store.timers().size),
            "reminders" to Json.num(store.reminders().size),
            "notes" to Json.num(store.notes().size),
            "tasks" to Json.num(store.tasks().size),
            "lists" to Json.num(store.listNames().size),
            "listItems" to Json.num(store.allListItems().size),
            "journal" to Json.num(entries.size),
        )
        val root = Json.obj(
            "format" to Json.str(FORMAT),
            "version" to Json.num(VERSION),
            "createdAtMillis" to Json.num(nowMillis),
            "counts" to counts,
            "alarms" to Json.arr(store.alarms().map { alarm ->
                Json.obj(
                    "id" to Json.num(alarm.id),
                    "hour" to Json.num(alarm.hour),
                    "minute" to Json.num(alarm.minute),
                    "enabled" to Json.bool(alarm.enabled),
                    "daysMask" to Json.num(alarm.daysMask),
                    "label" to Json.str(alarm.label),
                    "dateEpochDay" to (alarm.dateEpochDay?.let { Json.num(it) } ?: JsonValue.Null),
                    "skipEpochDay" to (alarm.skipEpochDay?.let { Json.num(it) } ?: JsonValue.Null),
                    "createdAtMillis" to Json.num(alarm.createdAtMillis),
                    "oneShot" to Json.bool(alarm.oneShot),
                )
            }),
            "timers" to Json.arr(store.timers().map { timer ->
                Json.obj(
                    "id" to Json.num(timer.id),
                    "durationMillis" to Json.num(timer.durationMillis),
                    "startedAtMillis" to Json.num(timer.startedAtMillis),
                    "endsAtMillis" to Json.num(timer.endsAtMillis),
                    "label" to Json.str(timer.label),
                    "active" to Json.bool(timer.active),
                )
            }),
            "reminders" to Json.arr(store.reminders().map { reminder ->
                Json.obj(
                    "id" to Json.num(reminder.id),
                    "triggerAtMillis" to Json.num(reminder.triggerAtMillis),
                    "text" to Json.str(reminder.text),
                    "done" to Json.bool(reminder.done),
                    "createdAtMillis" to Json.num(reminder.createdAtMillis),
                )
            }),
            "notes" to Json.arr(store.notes().map { note ->
                Json.obj(
                    "id" to Json.num(note.id),
                    "text" to Json.str(note.text),
                    "createdAtMillis" to Json.num(note.createdAtMillis),
                )
            }),
            "tasks" to Json.arr(store.tasks().map { task ->
                Json.obj(
                    "id" to Json.num(task.id),
                    "text" to Json.str(task.text),
                    "dueAtMillis" to (task.dueAtMillis?.let { Json.num(it) } ?: JsonValue.Null),
                    "done" to Json.bool(task.done),
                    "createdAtMillis" to Json.num(task.createdAtMillis),
                )
            }),
            "lists" to Json.arr(store.listNames().map { Json.str(it) }),
            "listItems" to Json.arr(store.allListItems().map { item ->
                Json.obj(
                    "id" to Json.num(item.id),
                    "listName" to Json.str(item.listName),
                    "text" to Json.str(item.text),
                    "checked" to Json.bool(item.checked),
                    "createdAtMillis" to Json.num(item.createdAtMillis),
                )
            }),
            "journal" to Json.arr(entries.map { entry ->
                Json.obj(
                    "id" to Json.num(entry.id),
                    "timestampMillis" to Json.num(entry.timestampMillis),
                    "utteranceId" to Json.str(entry.utteranceId),
                    "phrase" to Json.str(entry.phrase),
                    "parse" to Json.str(entry.parse),
                    "confidence" to Json.num(entry.confidence),
                    "level" to Json.num(entry.level),
                    "decision" to Json.str(entry.decision),
                    "result" to Json.str(entry.result),
                )
            }),
        )
        val text = Json.write(root)
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry(ENTRY))
            zip.write(text.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return bytes.toByteArray()
    }

    /** Счётчики из готового файла; null — файл не наш. */
    fun counts(bytes: ByteArray): Map<String, Long>? {
        val text = readEntry(bytes) ?: return null
        val root = Json.parseOrNull(text) ?: return null
        if (root.getString("format") != FORMAT) return null
        val counts = root.get("counts")?.asObj() ?: return null
        val result = LinkedHashMap<String, Long>()
        for ((key, value) in counts.entries) {
            result[key] = value.asLong() ?: return null
        }
        return result
    }

    fun total(counts: Map<String, Long>): Long = counts.values.sum()

    private fun readEntry(bytes: ByteArray): String? {
        return try {
            var found: String? = null
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.name == ENTRY) {
                        found = zip.readBytes().toString(Charsets.UTF_8)
                        break
                    }
                }
            }
            found
        } catch (e: Exception) {
            null
        }
    }
}

/** «Экспортируй мои данные» — уровень 3. */
class DataExportTool(
    private val store: LocalStore,
    private val journal: Journal,
    private val sink: ExportSink,
    private val clock: Clock = SystemClock,
) : Tool {

    private var expectedTotal = -1L

    override val spec = ToolSpec(
        id = "data.export",
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
        title = "экспорт данных",
        category = ToolCategory.SECURITY,
    )

    override fun describe(args: Args): String = "выгрузить все данные агента в файл"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val now = clock.nowMillis()
        val bytes = try {
            ExportBuilder.build(store, journal, now)
        } catch (e: Exception) {
            return ToolResult(
                ok = false,
                message = "Не получилось собрать выгрузку: " + (e.message ?: e.javaClass.simpleName) + ".",
                failure = "build_failed",
            )
        }
        val counts = ExportBuilder.counts(bytes) ?: emptyMap()
        expectedTotal = ExportBuilder.total(counts)
        val name = "jarvis-export-" + STAMP.format(Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())) + ".zip"
        return when (val result = sink.write(name, bytes)) {
            is ExportResult.Written -> ToolResult(
                ok = true,
                message = "Экспорт готов: " + result.name + ", записей " + expectedTotal + ".",
                data = mapOf("name" to result.name, "bytes" to result.bytes.toString(), "records" to expectedTotal.toString()),
            )
            is ExportResult.NeedsPermission -> ToolResult(
                ok = false,
                message = "Нет доступа к файлам: разреши сохранение в настройках приложения и повтори.",
                failure = "permission",
            )
            is ExportResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось сохранить файл: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        if (expectedTotal < 0L) return false
        val back = sink.readLast() ?: return false
        val counts = ExportBuilder.counts(back) ?: return false
        return ExportBuilder.total(counts) == expectedTotal
    }

    private companion object {
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    }
}

/** Запись в папку на диске: тесты и запасной путь без SAF. */
class FileExportSink(private val directory: File) : ExportSink {

    private var last: File? = null

    override suspend fun write(name: String, bytes: ByteArray): ExportResult {
        return try {
            if (!directory.exists()) directory.mkdirs()
            val file = File(directory, name)
            file.writeBytes(bytes)
            last = file
            ExportResult.Written(name, file.length())
        } catch (e: Exception) {
            ExportResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override suspend fun readLast(): ByteArray? {
        val file = last ?: return null
        return try {
            if (file.exists()) file.readBytes() else null
        } catch (e: Exception) {
            null
        }
    }
}
