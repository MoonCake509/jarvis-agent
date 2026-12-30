package net.jarvis.agent.tools.server

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import net.jarvis.agent.core.JsonValue
import net.jarvis.agent.server.JarvisServerClient
import net.jarvis.agent.server.ServerFailure
import net.jarvis.agent.server.ServerResult
import java.util.Locale

/**
 * Общая основа инструментов сервера: уровень по spec (чтение — 0, запись — 1,
 * внешнее действие — 3), сеть обязательна, при отказе — честное сообщение.
 *
 * verify() у серверных инструментов возвращает true: результат проверяется по
 * данным ответа сервера (он возвращает созданную запись), а не по факту вызова.
 */
abstract class ServerTool(
    final override val spec: ToolSpec,
    protected val client: JarvisServerClient,
) : Tool {

    protected fun ok(message: String, data: Map<String, String> = emptyMap()): ToolResult =
        ToolResult(ok = true, message = message, data = data)

    protected fun refuse(message: String, failure: String): ToolResult =
        ToolResult(ok = false, message = message, failure = failure)

    protected fun <T> failed(result: ServerResult<T>): ToolResult {
        val failure = result.failureOrNull() ?: ServerFailure.BadResponse("нет ответа")
        return ToolResult(ok = false, message = failure.message(), failure = "server:" + failure.code())
    }

    /**
     * Блок ответа выполняется в suspend-лямбде: инструменту нужно не только
     * показать данные сервера, но и записать напоминание в телефоне.
     */
    protected suspend fun <T> speak(result: ServerResult<T>, block: suspend (T) -> ToolResult): ToolResult =
        when (result) {
            is ServerResult.Ok -> block(result.value)
            is ServerResult.Failed -> failed(result)
        }

    protected suspend fun readJson(
        path: String,
        query: Map<String, String> = emptyMap(),
        block: suspend (JsonValue) -> ToolResult,
    ): ToolResult = speak(client.get(path, query), block)

    override suspend fun verify(args: Args): Boolean = true
}

/** Схемы инструментов сервера: уровень и обязательность сети. */
object ServerSpecs {

    fun read(id: String, title: String, category: String, vararg fields: ArgField): ToolSpec = ToolSpec(
        id = id,
        title = title,
        category = category,
        args = ArgsSchema.of(*fields),
        level = { _, _ -> 0 },
        offline = false,
    )

    fun write(id: String, title: String, category: String, vararg fields: ArgField): ToolSpec = ToolSpec(
        id = id,
        title = title,
        category = category,
        args = ArgsSchema.of(*fields),
        level = { _, _ -> 1 },
        offline = false,
    )

    fun external(id: String, title: String, category: String, vararg fields: ArgField): ToolSpec = ToolSpec(
        id = id,
        title = title,
        category = category,
        args = ArgsSchema.of(*fields),
        level = { _, _ -> 3 },
        offline = false,
    )
}

/** Как говорить о числах и периодах: по-русски, без машинных единиц. */
object Say {

    private val RU = Locale("ru")

    fun money(value: Double): String {
        val rounded = Math.round(value * 100.0) / 100.0
        val text = if (rounded == Math.floor(rounded)) {
            String.format(RU, "%,d", rounded.toLong())
        } else {
            String.format(RU, "%,.2f", rounded)
        }
        return text.replace('\u00A0', ' ').replace('\u202F', ' ') + " рублей"
    }

    fun number(value: Double): String {
        val rounded = Math.round(value * 10.0) / 10.0
        val text = if (rounded == Math.floor(rounded)) rounded.toLong().toString() else String.format(RU, "%.1f", rounded)
        return text.replace('\u00A0', ' ').replace('\u202F', ' ')
    }

    fun hours(value: Double): String = number(value) + " ч"

    fun percent(value: Double): String = number(value) + "%"

    fun period(raw: String?): String = when (raw) {
        "today" -> "сегодня"
        "yesterday" -> "вчера"
        "week" -> "неделю"
        "month" -> "месяц"
        "year" -> "год"
        "all" -> "всё время"
        else -> raw ?: "месяц"
    }

    fun list(items: List<String>): String = items.joinToString(", ")

    fun cut(text: String, limit: Int = 160): String =
        if (text.length <= limit) text else text.take(limit).trimEnd() + "…"
}