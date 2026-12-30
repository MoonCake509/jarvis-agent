package net.jarvis.agent.tools.server

import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import net.jarvis.agent.server.JarvisServerClient

/**
 * «Каждый понедельник отчёт по финансам»: регулярная задача типа report.
 * Расписание cron 0 9 * * 1 сервер понимает как «по понедельникам в 9:00»;
 * payload.period = week закрепляет недельный отчёт, чтобы он не зависел
 * от того, как сервер угадывает период по расписанию.
 */
class ProactiveReportTaskTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.write("proactive.report_task", "отчёт по финансам по понедельникам", ToolCategory.FINANCE),
    client,
) {

    override fun describe(args: Args): String = "создать задачу: каждый понедельник отчёт по финансам"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val body = Json.obj(
            "kind" to Json.str("report"),
            "title" to Json.str("Отчёт по финансам за неделю"),
            "schedule" to Json.str(SCHEDULE),
            "payload" to Json.obj("period" to Json.str("week")),
        )
        return speak(client.post("/api/v1/tasks", body)) { json ->
            ok(
                "Задача создана: каждый понедельник отчёт по финансам.",
                mapOf(
                    "id" to (json.getLong("id")?.toString() ?: ""),
                    "kind" to (json.getString("kind") ?: "report"),
                    "schedule" to (json.getString("schedule") ?: SCHEDULE),
                    "next_run" to json.getString("next_run").orEmpty(),
                ),
            )
        }
    }

    private companion object {
        const val SCHEDULE = "cron 0 9 * * 1"
    }
}

/**
 * «Перенеси встречу из-за пробок»: честный отказ. Ни календаря встреч,
 * ни данных о пробках у агента нет — обещать перенос было бы выдумкой.
 */
class ProactiveTrafficMeetingTool : Tool {

    override val spec = ToolSpec(
        id = "proactive.traffic_meeting",
        title = "перенести встречу из-за пробок",
        category = ToolCategory.TIME,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
    )

    override fun describe(args: Args): String = "предложить перенос встречи из-за пробок"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult = ToolResult(
        ok = false,
        message = "Не могу предложить перенос встречи: нужны календарь и данные о пробках, а их у меня нет.",
        failure = "not_implemented",
    )

    override suspend fun verify(args: Args): Boolean = true
}

/**
 * «Автоответ в Telegram, когда за рулём»: честный отказ, Telegram не подключён
 * (ADR-036), а без него автоответ невозможен.
 */
class ProactiveTelegramAutoreplyTool : Tool {

    override val spec = ToolSpec(
        id = "proactive.telegram_autoreply",
        title = "автоответ в Telegram",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
    )

    override fun describe(args: Args): String = "включить автоответ в Telegram"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult = ToolResult(
        ok = false,
        message = "Автоответ в Telegram не работает: Telegram не подключён (ADR-036).",
        failure = "not_implemented",
    )

    override suspend fun verify(args: Args): Boolean = true
}
