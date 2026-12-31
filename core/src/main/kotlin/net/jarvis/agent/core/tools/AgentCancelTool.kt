package net.jarvis.agent.core.tools

import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec

/** Что останавливает отмена: синтез, микрофон, экраны. */
interface CancelHandler {
    fun cancel(): String
    fun isIdle(): Boolean
}

/** Сценарий 14: «Отмена». */
class AgentCancelTool(private val handler: CancelHandler) : Tool {

    override val spec = ToolSpec(
        id = "agent.cancel",
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = true,
        inverse = null,
        title = "отмена",
        category = ToolCategory.AGENT,
        exemptFromStrict = true,
    )

    override fun describe(args: Args): String = "отмена"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        return ToolResult(ok = true, message = handler.cancel())
    }

    override suspend fun verify(args: Args): Boolean = handler.isIdle()
}
