package net.jarvis.agent.tools.system

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import java.util.Locale

/** Файл в общем хранилище: имя, путь, размер и время изменения. */
data class FileEntry(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val modifiedMillis: Long,
    val mimeType: String,
)

/** Сколько фото на телефоне и сколько места они занимают. */
data class PhotosStats(val count: Int, val totalBytes: Long)

/** Результат сжатия фото: куда положили и сколько было и стало. */
data class CompressedPhoto(val path: String, val originalBytes: Long, val compressedBytes: Long)

/** Ответ файлового хранилища: успех с данными, нет разрешения или честный сбой. */
sealed class FilesResult<out T> {
    data class Ok<T>(val value: T) : FilesResult<T>()
    object NoPermission : FilesResult<Nothing>()
    data class Failed(val reason: String) : FilesResult<Nothing>()
}

/** Файлы телефона: на устройстве — MediaStore, в тестах — двойник. */
interface FileStore {
    suspend fun recent(limit: Int): FilesResult<List<FileEntry>>
    suspend fun find(name: String): FilesResult<List<FileEntry>>
    suspend fun photosStats(): FilesResult<PhotosStats>

    /** Сколько файлов удалено. */
    suspend fun clearDownloads(): FilesResult<Int>

    /** name = null — последнее фото. */
    suspend fun compressPhoto(name: String?): FilesResult<CompressedPhoto>
}

/** Размер по-человечески: байты, килобайты, мегабайты и гигабайты с русской локалью. */
private object FileSizeText {

    private val RU = Locale.forLanguageTag("ru")
    private const val KB = 1024L
    private const val MB = 1_048_576L
    private const val GB = 1_073_741_824L

    fun format(bytes: Long): String {
        val safe = if (bytes < 0L) 0L else bytes
        return when {
            safe >= GB -> String.format(RU, "%.1f ГБ", safe / GB.toDouble())
            safe >= MB -> String.format(RU, "%.1f МБ", safe / MB.toDouble())
            safe >= KB -> String.format(RU, "%.0f КБ", safe / KB.toDouble())
            else -> safe.toString() + " Б"
        }
    }
}

/** «Покажи последние файлы»: чтение загрузок, уровень 0. */
class RecentFilesTool(private val store: FileStore) : Tool {

    private var last: List<FileEntry>? = null

    override val spec = ToolSpec(
        id = "files.recent",
        title = "последние файлы",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(ArgField("limit", ArgType.NUMBER, required = false)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "последние файлы"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        last = null
        val limit = (args.number("limit") ?: DEFAULT_LIMIT).toInt().coerceIn(1, MAX_LIMIT)
        return when (val result = store.recent(limit)) {
            is FilesResult.Ok -> {
                last = result.value
                if (result.value.isEmpty()) {
                    ToolResult(
                        ok = true,
                        message = "В загрузках последних файлов не нашёл: там пусто.",
                        data = mapOf("count" to "0"),
                    )
                } else {
                    val text = result.value.joinToString("; ") { entry ->
                        entry.name + " (" + FileSizeText.format(entry.sizeBytes) + ")"
                    }
                    ToolResult(
                        ok = true,
                        message = "Последние файлы: " + text + ".",
                        data = mapOf("count" to result.value.size.toString()),
                    )
                }
            }
            is FilesResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на чтение файлов. Выдай его в настройках приложения.",
                failure = "permission:storage",
            )
            is FilesResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось посмотреть файлы: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Порт ответил списком (пустой список — тоже честный ответ); отказ — false. */
    override suspend fun verify(args: Args): Boolean = last != null

    private companion object {
        const val DEFAULT_LIMIT = 10L
        const val MAX_LIMIT = 50
    }
}

/** «Найди файл по имени»: поиск в загрузках, уровень 0. */
class FindFileTool(private val store: FileStore) : Tool {

    private var last: List<FileEntry>? = null

    override val spec = ToolSpec(
        id = "files.find",
        title = "найти файл",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(ArgField("name", ArgType.TEXT)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "найти файл: " + (args.text("name")?.trim() ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        last = null
        val name = args.text("name")?.trim().orEmpty()
        if (name.isEmpty()) {
            return ToolResult(ok = false, message = "Не понял, какой файл искать.", failure = "no_name")
        }
        return when (val result = store.find(name)) {
            is FilesResult.Ok -> {
                last = result.value
                if (result.value.isEmpty()) {
                    ToolResult(
                        ok = true,
                        message = "Не нашёл файл «" + name + "» в загрузках.",
                        data = mapOf("count" to "0"),
                    )
                } else {
                    val text = result.value.joinToString("; ") { entry ->
                        entry.name + " (" + FileSizeText.format(entry.sizeBytes) + ")"
                    }
                    ToolResult(
                        ok = true,
                        message = "Нашёл файлы: " + text + ".",
                        data = mapOf("count" to result.value.size.toString()),
                    )
                }
            }
            is FilesResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на чтение файлов. Выдай его в настройках приложения.",
                failure = "permission:storage",
            )
            is FilesResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось найти файл: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Порт ответил списком (пустой список — честное «не нашёл»); отказ — false. */
    override suspend fun verify(args: Args): Boolean = last != null
}

/** «Сколько места занимают фото»: чтение медиатеки, уровень 0. */
class PhotosSizeTool(private val store: FileStore) : Tool {

    private var stats: PhotosStats? = null

    override val spec = ToolSpec(
        id = "files.photos_size",
        title = "место под фото",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "сколько места занимают фото"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        stats = null
        return when (val result = store.photosStats()) {
            is FilesResult.Ok -> {
                stats = result.value
                val value = result.value
                if (value.count == 0) {
                    ToolResult(
                        ok = true,
                        message = "Фото в галерее не нашёл.",
                        data = mapOf("count" to "0", "bytes" to "0"),
                    )
                } else {
                    val verb = if (value.count == 1) "занимает" else "занимают"
                    ToolResult(
                        ok = true,
                        message = "В галерее " + value.count + " фото, " + verb + " " + FileSizeText.format(value.totalBytes) + ".",
                        data = mapOf(
                            "count" to value.count.toString(),
                            "bytes" to value.totalBytes.toString(),
                            "size" to FileSizeText.format(value.totalBytes),
                        ),
                    )
                }
            }
            is FilesResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на чтение фото. Выдай его в настройках приложения.",
                failure = "permission:photos",
            )
            is FilesResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось посчитать фото: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Порт ответил подсчётом; отказ — false. */
    override suspend fun verify(args: Args): Boolean = stats != null
}

/** «Очисти загрузки»: удаление файлов, уровень 3, обратного действия нет. */
class ClearDownloadsTool(private val store: FileStore) : Tool {

    private var deleted: Int? = null

    override val spec = ToolSpec(
        id = "files.clear_downloads",
        title = "очистить загрузки",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "очистить загрузки"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        deleted = null
        return when (val result = store.clearDownloads()) {
            is FilesResult.Ok -> {
                deleted = result.value
                val message = if (result.value == 0) {
                    "Загрузки уже пусты — удалять нечего."
                } else {
                    "Очистил загрузки: удалено файлов — " + result.value + "."
                }
                ToolResult(ok = true, message = message, data = mapOf("removed" to result.value.toString()))
            }
            is FilesResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на удаление файлов из загрузок. Выдай его в настройках приложения.",
                failure = "permission:storage",
            )
            is FilesResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось очистить загрузки: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Проверяем по данным: после очистки в загрузках не осталось ни одного файла. */
    override suspend fun verify(args: Args): Boolean {
        if (deleted == null) return false
        val after = try {
            store.recent(1)
        } catch (e: Exception) {
            return false
        }
        return after is FilesResult.Ok && after.value.isEmpty()
    }
}

/** «Сожми фото и отправь»: сжатие делает адаптер, отправки нет — Telegram не подключён. */
class CompressPhotoTool(private val store: FileStore) : Tool {

    private var compressed: CompressedPhoto? = null

    override val spec = ToolSpec(
        id = "files.compress_photo",
        title = "сжать фото",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(ArgField("name", ArgType.TEXT, required = false)),
        level = { _, _ -> 2 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val name = args.text("name")?.trim()
        return if (name.isNullOrEmpty()) "сжать последнее фото" else "сжать фото «" + name + "»"
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        compressed = null
        val name = args.text("name")?.trim()?.ifEmpty { null }
        return when (val result = store.compressPhoto(name)) {
            is FilesResult.Ok -> {
                val photo = result.value
                compressed = photo
                val what = if (name == null) "Сжал фото" else "Сжал фото «" + name + "»"
                ToolResult(
                    ok = true,
                    message = what + ": было " + FileSizeText.format(photo.originalBytes) +
                        ", стало " + FileSizeText.format(photo.compressedBytes) +
                        ". Файл сохранён: " + photo.path +
                        ". Отправить файл не могу: Telegram не подключён.",
                    data = mapOf(
                        "path" to photo.path,
                        "originalBytes" to photo.originalBytes.toString(),
                        "compressedBytes" to photo.compressedBytes.toString(),
                    ),
                )
            }
            is FilesResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на чтение фото. Выдай его в настройках приложения.",
                failure = "permission:photos",
            )
            is FilesResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось сжать фото: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Порт подтвердил, что сжатый файл записан; отказ — false. */
    override suspend fun verify(args: Args): Boolean = compressed != null
}
