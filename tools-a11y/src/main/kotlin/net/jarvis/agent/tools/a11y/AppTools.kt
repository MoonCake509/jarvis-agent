package net.jarvis.agent.tools.a11y

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec

private fun sameApp(current: String, wanted: String): Boolean =
    current.contains(wanted, ignoreCase = true) || wanted.contains(current, ignoreCase = true)

/**
 * «Закрой приложение Х»: убирает приложение с экрана. Полностью закрыть
 * процесс агент не может — это делает система, и он говорит об этом прямо.
 */
class AppCloseTool(private val apps: ScreenApps) : Tool {

    private var closed: String? = null

    override val spec = ToolSpec(
        id = "app.close",
        title = "закрыть приложение",
        category = ToolCategory.APPS,
        args = ArgsSchema.of(ArgField("name", ArgType.TEXT)),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "закрыть приложение «" + (args.text("name") ?: "") + "»"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val name = args.text("name")?.trim()
        if (name.isNullOrEmpty()) {
            return ToolResult(ok = false, message = "Не понял, какое приложение закрыть.", failure = "no_name")
        }
        val current = apps.foreground()
            ?: return ToolResult(
                ok = false,
                message = "Не смог прочитать, какое приложение сейчас на экране.",
                failure = "unavailable",
            )
        if (!sameApp(current, name)) {
            return ToolResult(
                ok = false,
                message = "На экране не «" + name + "», а «" + current + "». Скажи точнее.",
                failure = "not_on_screen",
            )
        }
        return when (val result = apps.close()) {
            is AppActionResult.Done -> {
                closed = name
                ToolResult(
                    ok = true,
                    message = "Убрал «" + current + "» с экрана. Полностью закрыть приложение может только система.",
                    data = mapOf("app" to current),
                )
            }
            is AppActionResult.ServiceUnavailable -> ToolResult(
                ok = false,
                message = "Служба доступности не включена. Включи её в настройках приложения.",
                failure = "service_unavailable",
            )
            is AppActionResult.NeedsPermission -> ToolResult(
                ok = false,
                message = "Нет доступа к истории приложений. Выдай его в настройках приложения.",
                failure = "permission:usage",
            )
            is AppActionResult.NothingFound -> ToolResult(
                ok = false,
                message = "Не нашёл приложение «" + name + "» на экране.",
                failure = "not_found",
            )
            is AppActionResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось закрыть приложение: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Приложения с этим именем на экране больше нет. */
    override suspend fun verify(args: Args): Boolean {
        val name = closed ?: return false
        val current = apps.foreground() ?: return false
        return !sameApp(current, name)
    }
}

/** «Переключись на предыдущее приложение»: локальное действие, уровень 1. */
class AppPreviousTool(private val apps: ScreenApps) : Tool {

    private var before: String? = null
    private var switched = false

    override val spec = ToolSpec(
        id = "app.previous",
        title = "предыдущее приложение",
        category = ToolCategory.APPS,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "переключиться на предыдущее приложение"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        before = apps.foreground()
        switched = false
        return when (val result = apps.previous()) {
            is AppActionResult.Done -> {
                switched = true
                ToolResult(ok = true, message = "Переключился на предыдущее приложение.")
            }
            is AppActionResult.NeedsPermission -> ToolResult(
                ok = false,
                message = "Нет доступа к истории приложений. Выдай его в настройках: «доступ к данным об использовании».",
                failure = "permission:usage",
            )
            is AppActionResult.NothingFound -> ToolResult(
                ok = false,
                message = "Не нашёл приложение, которое было открыто до текущего.",
                failure = "not_found",
            )
            is AppActionResult.ServiceUnavailable -> ToolResult(
                ok = false,
                message = "Служба доступности не включена. Включи её в настройках приложения.",
                failure = "service_unavailable",
            )
            is AppActionResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось переключиться: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** На экране действительно другое приложение. */
    override suspend fun verify(args: Args): Boolean {
        if (!switched) return false
        val current = apps.foreground() ?: return false
        return current != before
    }
}
