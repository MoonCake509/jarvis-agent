package net.jarvis.agent.tools.a11y

import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import java.io.File

/** Сценарий 13: «Сделай скриншот того, что на экране» — уровень 0. */
class ScreenshotTool(private val capture: ScreenCapture) : Tool {

    override val spec = ToolSpec(
        id = "screen.screenshot",
        title = "скриншот экрана",
        category = ToolCategory.SCREEN,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "скриншот экрана"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        return when (val result = capture.capture()) {
            is CaptureResult.Frame -> ToolResult(
                ok = true,
                message = "Скриншот сделан.",
                data = mapOf(
                    "path" to result.path,
                    "width" to result.width.toString(),
                    "height" to result.height.toString(),
                    "bytes" to result.bytes.toString(),
                ),
            )
            is CaptureResult.Blank -> ToolResult(
                ok = false,
                message = "Кадр получился пустым: на экране защищённое окно или ничего не отображается. " +
                    "Содержимое не выдумываю.",
                failure = "blank_frame",
            )
            is CaptureResult.ServiceUnavailable -> ToolResult(
                ok = false,
                message = "Служба доступности не включена. Включи её в настройках приложения.",
                failure = "service_unavailable",
            )
            is CaptureResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось снять скриншот: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val frame = capture.lastFrame() ?: return false
        val file = File(frame.path)
        return file.exists() && file.length() > 0L
    }
}
