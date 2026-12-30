package net.jarvis.agent.tools.a11y

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.LowercaseNameNormalizer
import net.jarvis.agent.core.NameNormalizer
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import java.io.File

private const val HEAD_LINES = 5
private const val MAX_SPOKEN_CHARS = 900

/** Строки экрана, которые можно прочитать вслух: с ограничением по длине. */
private fun spoken(lines: List<String>): String {
    val builder = StringBuilder()
    for (line in lines) {
        if (builder.length + line.length > MAX_SPOKEN_CHARS) break
        if (builder.isNotEmpty()) builder.append(". ")
        builder.append(line)
    }
    return builder.toString()
}

/** «Что сейчас на экране»: приложение и первые строки. */
class ScreenDescribeTool(private val reader: ScreenReader) : Tool {

    private var last: ScreenContent? = null

    override val spec = ToolSpec(
        id = "screen.describe",
        title = "что на экране",
        category = ToolCategory.SCREEN,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "что сейчас на экране"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        return when (val result = reader.read()) {
            is ScreenReadResult.Content -> {
                last = result.content
                val content = result.content
                val message = StringBuilder("На экране ")
                    .append(if (content.appLabel.isEmpty()) "неизвестное приложение" else "приложение «" + content.appLabel + "»")
                val head = content.lines.take(HEAD_LINES).joinToString("; ")
                if (head.isNotEmpty()) message.append(". Видно: ").append(head).append(".")
                ToolResult(
                    ok = true,
                    message = message.toString(),
                    data = mapOf(
                        "app" to content.appLabel,
                        "package" to content.packageName,
                        "lines" to content.lines.size.toString(),
                    ),
                )
            }
            is ScreenReadResult.NothingVisible -> ToolResult(
                ok = false,
                message = "На экране нет текста: защищённое окно или пустой экран. Содержимое не выдумываю.",
                failure = "nothing_visible",
            )
            is ScreenReadResult.ServiceUnavailable -> ToolResult(
                ok = false,
                message = "Служба доступности не включена. Включи её в настройках приложения.",
                failure = "service_unavailable",
            )
            is ScreenReadResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось прочитать экран: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean = last != null
}

/** «Прочитай текст с экрана»: все видимые строки, вслух. */
class ScreenReadTextTool(private val reader: ScreenReader) : Tool {

    private var last: ScreenContent? = null

    override val spec = ToolSpec(
        id = "screen.read_text",
        title = "текст с экрана",
        category = ToolCategory.SCREEN,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "прочитать текст с экрана"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        return when (val result = reader.read()) {
            is ScreenReadResult.Content -> {
                last = result.content
                val content = result.content
                ToolResult(
                    ok = true,
                    message = "Текст на экране: " + spoken(content.lines) + ".",
                    data = mapOf(
                        "app" to content.appLabel,
                        "lines" to content.lines.size.toString(),
                    ),
                )
            }
            is ScreenReadResult.NothingVisible -> ToolResult(
                ok = false,
                message = "На экране нет текста: защищённое окно или пустой экран. Содержимое не выдумываю.",
                failure = "nothing_visible",
            )
            is ScreenReadResult.ServiceUnavailable -> ToolResult(
                ok = false,
                message = "Служба доступности не включена. Включи её в настройках приложения.",
                failure = "service_unavailable",
            )
            is ScreenReadResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось прочитать текст с экрана: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean = last?.lines?.isNotEmpty() == true
}

/** «Заблокируй экран»: локальное действие, уровень 1. */
class ScreenLockTool(private val locker: ScreenLocker) : Tool {

    override val spec = ToolSpec(
        id = "screen.lock",
        title = "заблокировать экран",
        category = ToolCategory.SCREEN,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "заблокировать экран"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        return when (val result = locker.lock()) {
            is LockResult.Locked -> ToolResult(ok = true, message = "Экран заблокирован.")
            is LockResult.ServiceUnavailable -> ToolResult(
                ok = false,
                message = "Служба доступности не включена. Включи её в настройках приложения.",
                failure = "service_unavailable",
            )
            is LockResult.Unsupported -> ToolResult(
                ok = false,
                message = "Не могу заблокировать экран: " + result.reason + ".",
                failure = "unsupported",
            )
            is LockResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось заблокировать экран: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Проверяем по состоянию экрана, а не по факту вызова. */
    override suspend fun verify(args: Args): Boolean = locker.isLocked() == true
}

/**
 * «Сделай скриншот переписки с Х». Правило ADR-019: при непрочитанных
 * сообщениях — уровень 3, иначе уровень 0. Если непрочитанные узнать нельзя,
 * агент тоже спрашивает. Чат агент сам не открывает: открытие отметило бы
 * сообщения прочитанными.
 */
class ChatScreenshotTool(
    private val capture: ScreenCapture,
    private val reader: ScreenReader,
    private val unread: UnreadSource,
    private val normalizer: NameNormalizer = LowercaseNameNormalizer,
) : Tool {

    private var lastPath: String? = null

    override val spec = ToolSpec(
        id = "screen.chat_screenshot",
        title = "скриншот переписки",
        category = ToolCategory.SCREEN,
        args = ArgsSchema.of(ArgField("contact", ArgType.TEXT)),
        level = { args, _ -> if (unreadCount(args) == 0) 0 else 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "скриншот переписки с " + (args.text("contact") ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val contact = args.text("contact")?.trim()
        if (contact.isNullOrEmpty()) {
            return ToolResult(ok = false, message = "Не понял, чью переписку снять.", failure = "no_contact")
        }
        val screen = when (val result = reader.read()) {
            is ScreenReadResult.Content -> result.content
            is ScreenReadResult.NothingVisible -> return ToolResult(
                ok = false,
                message = "На экране нет текста, и я не могу убедиться, что открыта переписка с " + contact + ".",
                failure = "chat_not_open",
            )
            is ScreenReadResult.ServiceUnavailable -> return ToolResult(
                ok = false,
                message = "Служба доступности не включена. Включи её в настройках приложения.",
                failure = "service_unavailable",
            )
            is ScreenReadResult.Failed -> return ToolResult(
                ok = false,
                message = "Не получилось прочитать экран: " + result.reason + ".",
                failure = "failed",
            )
        }
        if (!screen.mentions(normalizer.canonical(contact))) {
            return ToolResult(
                ok = false,
                message = "На экране не открыта переписка с " + contact + ". Открой чат и скажи снова — " +
                    "сам я его не открываю, чтобы не отметить сообщения прочитанными.",
                failure = "chat_not_open",
            )
        }
        return when (val result = capture.capture()) {
            is CaptureResult.Frame -> {
                lastPath = result.path
                ToolResult(
                    ok = true,
                    message = "Скриншот переписки с " + contact + " сделан.",
                    data = mapOf(
                        "path" to result.path,
                        "width" to result.width.toString(),
                        "height" to result.height.toString(),
                        "bytes" to result.bytes.toString(),
                    ),
                )
            }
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
        val path = lastPath ?: return false
        val file = File(path)
        return file.exists() && file.length() > 0L
    }

    private fun unreadCount(args: Args): Int? {
        val contact = args.text("contact")?.trim()
        if (contact.isNullOrEmpty()) return null
        return unread.unreadCount(normalizer.canonical(contact))
    }
}
