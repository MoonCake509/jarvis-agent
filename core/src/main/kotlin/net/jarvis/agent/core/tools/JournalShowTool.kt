package net.jarvis.agent.core.tools

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Journal
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec

/** Сценарий 15: показать журнал действий агента. */
class JournalShowTool(private val journal: Journal) : Tool {

    override val spec = ToolSpec(
        id = "journal.show",
        args = ArgsSchema.of(ArgField("limit", ArgType.NUMBER, required = false)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
        title = "журнал действий",
        category = ToolCategory.SECURITY,
    )

    override fun describe(args: Args): String = "журнал действий"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val limit = (args.number("limit") ?: DEFAULT_LIMIT).toInt().coerceIn(1, 50)
        val entries = journal.recent(limit)
        if (entries.isEmpty()) return ToolResult(ok = true, message = "Журнал пуст.")
        val text = entries.joinToString("; ") { it.decision + " — «" + it.phrase + "»" }
        return ToolResult(
            ok = true,
            message = "Последние действия: " + text,
            data = mapOf("count" to entries.size.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean = try {
        journal.recent(1)
        true
    } catch (e: Exception) {
        false
    }

    companion object {
        const val DEFAULT_LIMIT = 5L
    }
}
