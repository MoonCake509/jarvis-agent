package net.jarvis.agent.tools.system

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import java.io.File

/** Команды музыки: play, pause, next, previous, «что сейчас играет». */
enum class MediaAction(val id: String, val title: String, val done: String) {
    PLAY("media.play", "включить музыку", "Музыка включена."),
    PAUSE("media.pause", "поставить паузу", "Пауза."),
    NEXT("media.next", "следующий трек", "Следующий трек."),
    PREVIOUS("media.previous", "предыдущий трек", "Предыдущий трек."),
    NOW_PLAYING("media.now_playing", "что сейчас играет", ""),
}

/**
 * Управление музыкой. Состояние плеера агент не читает: клавиши уходят
 * текущему сеансу, а «что играет» берётся из уведомления плеера.
 */
class MediaTool(
    private val media: MediaController,
    private val action: MediaAction,
) : Tool {

    private var applied = false

    override val spec = ToolSpec(
        id = action.id,
        title = action.title,
        category = ToolCategory.MEDIA,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> if (action == MediaAction.NOW_PLAYING) 0 else 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = action.title

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        if (action == MediaAction.NOW_PLAYING) {
            val track = media.nowPlaying()
                ?: return ToolResult(ok = true, message = "Сейчас ничего не играет.", data = mapOf("playing" to "no"))
            return ToolResult(ok = true, message = "Сейчас играет: " + track + ".", data = mapOf("playing" to "yes"))
        }
        val result = when (action) {
            MediaAction.PLAY -> media.play()
            MediaAction.PAUSE -> media.pause()
            MediaAction.NEXT -> media.next()
            MediaAction.PREVIOUS -> media.previous()
            MediaAction.NOW_PLAYING -> MediaResult.NothingPlaying
        }
        return when (result) {
            is MediaResult.Applied -> {
                applied = true
                ToolResult(ok = true, message = action.done)
            }
            is MediaResult.NothingPlaying -> ToolResult(ok = true, message = "Сейчас ничего не играет.")
            is MediaResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось управлять музыкой: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Клавиша ушла текущему сеансу; состояние плеера агент прочитать не может. */
    override suspend fun verify(args: Args): Boolean =
        if (action == MediaAction.NOW_PLAYING) true else applied
}

/** «Сделай фото» и «сделай селфи». */
class CameraPhotoTool(private val camera: CameraPort) : Tool {

    private var lastPath: String? = null

    override val spec = ToolSpec(
        id = "camera.photo",
        title = "сделать фото",
        category = ToolCategory.MEDIA,
        args = ArgsSchema.of(ArgField("selfie", ArgType.FLAG, required = false)),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = if (args.flag("selfie") == true) "сделать селфи" else "сделать фото"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val selfie = args.flag("selfie") == true
        return when (val result = camera.shoot(selfie)) {
            is CameraResult.Shot -> {
                lastPath = result.path
                ToolResult(
                    ok = true,
                    message = if (selfie) "Селфи сделано." else "Фото сделано.",
                    data = mapOf("path" to result.path, "bytes" to result.bytes.toString()),
                )
            }
            is CameraResult.NeedsPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на камеру. Выдай его в настройках приложения.",
                failure = "permission:" + result.permission,
            )
            is CameraResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось сделать фото: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val path = lastPath ?: return false
        val file = File(path)
        return file.exists() && file.length() > 0L
    }
}

/** «Покажи последние фото». */
class PhotosLastTool(private val gallery: PhotoGallery) : Tool {

    override val spec = ToolSpec(
        id = "photos.last",
        title = "последние фото",
        category = ToolCategory.MEDIA,
        args = ArgsSchema.of(ArgField("limit", ArgType.NUMBER, required = false)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "последние фото"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        if (!gallery.available()) {
            return ToolResult(
                ok = false,
                message = "Нет доступа к фотографиям. Выдай разрешение в настройках приложения.",
                failure = "permission:photos",
            )
        }
        val limit = (args.number("limit") ?: 5L).toInt().coerceIn(1, 20)
        val photos = gallery.recent(limit)
        if (photos.isEmpty()) {
            return ToolResult(ok = true, message = "Фотографий не нашёл.", data = mapOf("count" to "0"))
        }
        val text = photos.joinToString("; ") { it.name }
        return ToolResult(
            ok = true,
            message = "Последние фото, " + photos.size + ": " + text + ".",
            data = mapOf("count" to photos.size.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean = gallery.available()
}
