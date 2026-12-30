package net.jarvis.agent.tools.a11y

import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.InverseAction
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import java.io.File

/**
 * «Начни запись экрана»: внешнее действие, уровень 3. Кроме «да» от владельца
 * система сама спросит разрешение — без него запись не начинается.
 */
class ScreenRecordStartTool(private val recorder: ScreenRecorder) : Tool {

    override val spec = ToolSpec(
        id = "screen.record_start",
        title = "запись экрана",
        category = ToolCategory.SCREEN,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = "screen.record_stop",
    )

    override fun describe(args: Args): String = "начать запись экрана"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        return when (val result = recorder.start()) {
            is RecordResult.Started -> ToolResult(
                ok = true,
                message = "Запись экрана началась.",
                inverse = InverseAction("screen.record_stop", Args.EMPTY),
            )
            is RecordResult.AlreadyRecording -> ToolResult(ok = true, message = "Запись экрана уже идёт.")
            is RecordResult.NeedsConsent -> ToolResult(
                ok = false,
                message = "Система спрашивает разрешение на запись экрана. Подтверди в окне и скажи снова.",
                failure = "needs_consent",
            )
            is RecordResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось начать запись: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Запись действительно идёт, а не просто вызвана. */
    override suspend fun verify(args: Args): Boolean = recorder.isRecording()
}

/** «Останови запись экрана»: локальное действие, уровень 1. */
class ScreenRecordStopTool(private val recorder: ScreenRecorder) : Tool {

    private var saved: StopResult.Saved? = null
    private var stopped = false

    override val spec = ToolSpec(
        id = "screen.record_stop",
        title = "остановить запись экрана",
        category = ToolCategory.SCREEN,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "остановить запись экрана"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        return when (val result = recorder.stop()) {
            is StopResult.Saved -> {
                saved = result
                stopped = true
                val seconds = (result.durationMillis / 1000L).coerceAtLeast(0L)
                ToolResult(
                    ok = true,
                    message = "Запись остановлена: " + seconds + " секунд, файл сохранён.",
                    data = mapOf(
                        "path" to result.path,
                        "seconds" to seconds.toString(),
                        "bytes" to result.bytes.toString(),
                    ),
                )
            }
            is StopResult.NotRecording -> {
                stopped = true
                ToolResult(ok = true, message = "Запись экрана не велась.")
            }
            is StopResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось остановить запись: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Проверяем по файлу: он есть и не пустой. После сбоя подтверждения нет. */
    override suspend fun verify(args: Args): Boolean {
        if (!stopped) return false
        val result = saved ?: return !recorder.isRecording()
        val file = File(result.path)
        return file.exists() && file.length() > 0L
    }
}
