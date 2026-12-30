package net.jarvis.agent.tools.system

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.InverseAction
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.forLanguageTag("ru"))

private fun timeOf(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(TIME)

private const val HOUR = 3_600_000L

/** «Что у меня в календаре на пятницу», «что у меня сегодня», «свободен ли я завтра с 14 до 16». */
class CalendarQueryTool(private val calendar: CalendarProvider) : Tool {

    override val spec = ToolSpec(
        id = "calendar.query",
        title = "календарь",
        category = ToolCategory.TIME,
        args = ArgsSchema.of(
            ArgField("fromMillis", ArgType.NUMBER),
            ArgField("toMillis", ArgType.NUMBER),
            ArgField("free", ArgType.FLAG, required = false),
        ),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "события календаря"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val from = args.number("fromMillis")
        val to = args.number("toMillis")
        if (from == null || to == null) {
            return ToolResult(ok = false, message = "Не понял, на какой период смотреть календарь.", failure = "no_range")
        }
        return when (val result = calendar.events(from, to)) {
            is CalendarResult.Events -> {
                val events = result.events.sortedBy { it.startMillis }
                if (args.flag("free") == true) {
                    if (events.isEmpty()) {
                        ToolResult(ok = true, message = "Свободен: на это время встреч нет.", data = mapOf("count" to "0"))
                    } else {
                        val text = events.take(5).joinToString("; ") { timeOf(it.startMillis) + " " + it.title }
                        ToolResult(
                            ok = true,
                            message = "Нет, на это время встреч " + events.size + ": " + text + ".",
                            data = mapOf("count" to events.size.toString()),
                        )
                    }
                } else if (events.isEmpty()) {
                    ToolResult(ok = true, message = "На это время встреч нет.", data = mapOf("count" to "0"))
                } else {
                    val text = events.take(8).joinToString("; ") { timeOf(it.startMillis) + " " + it.title }
                    ToolResult(
                        ok = true,
                        message = "Встреч " + events.size + ": " + text + ".",
                        data = mapOf("count" to events.size.toString()),
                    )
                }
            }
            is CalendarResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет доступа к календарю. Выдай разрешение в настройках приложения.",
                failure = "permission:calendar",
            )
            is CalendarResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось прочитать календарь: " + result.reason + ".",
                failure = "failed",
            )
            else -> ToolResult(ok = false, message = "Не получилось прочитать календарь.", failure = "unexpected")
        }
    }

    override suspend fun verify(args: Args): Boolean = true
}

/** «Добавь в календарь встречу в четверг в 15:00». */
class CalendarAddTool(private val calendar: CalendarProvider) : Tool {

    private var created: CalendarEvent? = null

    override val spec = ToolSpec(
        id = "calendar.add",
        title = "добавить встречу",
        category = ToolCategory.TIME,
        args = ArgsSchema.of(
            ArgField("title", ArgType.TEXT),
            ArgField("startMillis", ArgType.NUMBER),
            ArgField("endMillis", ArgType.NUMBER, required = false),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = "calendar.cancel",
    )

    override fun describe(args: Args): String =
        "добавить встречу «" + (args.text("title") ?: "") + "» на " + (args.number("startMillis")?.let { timeOf(it) } ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val title = args.text("title")?.trim()
        val start = args.number("startMillis")
        if (title.isNullOrEmpty() || start == null) {
            return ToolResult(ok = false, message = "Не понял название или время встречи.", failure = "no_args")
        }
        val end = args.number("endMillis") ?: (start + HOUR)
        return when (val result = calendar.create(title, start, end)) {
            is CalendarResult.Created -> {
                created = result.event
                ToolResult(
                    ok = true,
                    message = "Встреча добавлена: " + result.event.title + ", " + timeOf(result.event.startMillis) + ".",
                    inverse = InverseAction("calendar.cancel", Args.of("selector" to ArgValue.Text(result.event.title))),
                    data = mapOf("id" to result.event.id.toString()),
                )
            }
            is CalendarResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет доступа к календарю. Выдай разрешение в настройках приложения.",
                failure = "permission:calendar",
            )
            is CalendarResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось добавить встречу: " + result.reason + ".",
                failure = "failed",
            )
            else -> ToolResult(ok = false, message = "Не получилось добавить встречу.", failure = "unexpected")
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val event = created ?: return false
        val result = calendar.events(event.startMillis, event.endMillis)
        return result is CalendarResult.Events && result.events.any { it.id == event.id }
    }
}

/**
 * «Перенеси встречу с Гордоном на 9:30». Уровень 3: перенос уходит уведомлением
 * участникам, а участников агент не видит — поэтому всегда ждёт «да».
 */
class CalendarMoveTool(private val calendar: CalendarProvider) : Tool {

    private var moved: CalendarEvent? = null

    override val spec = ToolSpec(
        id = "calendar.move",
        title = "перенести встречу",
        category = ToolCategory.TIME,
        args = ArgsSchema.of(
            ArgField("selector", ArgType.TEXT),
            ArgField("startMillis", ArgType.NUMBER),
            ArgField("endMillis", ArgType.NUMBER, required = false),
        ),
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String =
        "перенести встречу «" + (args.text("selector") ?: "") + "» на " +
            (args.number("startMillis")?.let { timeOf(it) } ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val selector = args.text("selector")?.trim()
        val start = args.number("startMillis")
        if (selector.isNullOrEmpty() || start == null) {
            return ToolResult(ok = false, message = "Не понял, какую встречу и на когда перенести.", failure = "no_args")
        }
        val end = args.number("endMillis") ?: (start + HOUR)
        return when (val result = calendar.move(selector, start, end)) {
            is CalendarResult.Updated -> {
                moved = result.event
                ToolResult(
                    ok = true,
                    message = "Встреча перенесена: " + result.event.title + " на " + timeOf(result.event.startMillis) + ".",
                    data = mapOf("id" to result.event.id.toString()),
                )
            }
            is CalendarResult.NotFound -> ToolResult(
                ok = false,
                message = "Не нашёл встречу «" + selector + "».",
                failure = "not_found",
            )
            is CalendarResult.Ambiguous -> ToolResult(
                ok = false,
                message = "Подходит несколько встреч: " + result.titles.joinToString(", ") + ". Скажи точнее.",
                failure = "ambiguous",
            )
            is CalendarResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет доступа к календарю. Выдай разрешение в настройках приложения.",
                failure = "permission:calendar",
            )
            is CalendarResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось перенести встречу: " + result.reason + ".",
                failure = "failed",
            )
            else -> ToolResult(ok = false, message = "Не получилось перенести встречу.", failure = "unexpected")
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val event = moved ?: return false
        val result = calendar.events(event.startMillis, event.endMillis)
        return result is CalendarResult.Events && result.events.any { it.id == event.id && it.startMillis == event.startMillis }
    }
}

/** «Отмени встречу» — уровень 3. */
class CalendarCancelTool(private val calendar: CalendarProvider) : Tool {

    private var removed: CalendarResult.Deleted? = null

    override val spec = ToolSpec(
        id = "calendar.cancel",
        title = "отменить встречу",
        category = ToolCategory.TIME,
        args = ArgsSchema.of(ArgField("selector", ArgType.TEXT)),
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "отменить встречу «" + (args.text("selector") ?: "") + "»"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val selector = args.text("selector")?.trim()
        if (selector.isNullOrEmpty()) {
            return ToolResult(ok = false, message = "Не понял, какую встречу отменить.", failure = "no_selector")
        }
        return when (val result = calendar.cancel(selector)) {
            is CalendarResult.Deleted -> {
                removed = result
                ToolResult(ok = true, message = "Встреча отменена: " + result.title + ".")
            }
            is CalendarResult.NotFound -> ToolResult(
                ok = false,
                message = "Не нашёл встречу «" + selector + "».",
                failure = "not_found",
            )
            is CalendarResult.Ambiguous -> ToolResult(
                ok = false,
                message = "Подходит несколько встреч: " + result.titles.joinToString(", ") + ". Скажи точнее.",
                failure = "ambiguous",
            )
            is CalendarResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет доступа к календарю. Выдай разрешение в настройках приложения.",
                failure = "permission:calendar",
            )
            is CalendarResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось отменить встречу: " + result.reason + ".",
                failure = "failed",
            )
            else -> ToolResult(ok = false, message = "Не получилось отменить встречу.", failure = "unexpected")
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val deleted = removed ?: return false
        val result = calendar.events(deleted.startMillis - 24 * HOUR, deleted.startMillis + 24 * HOUR)
        return result is CalendarResult.Events && result.events.none { it.title == deleted.title }
    }
}
