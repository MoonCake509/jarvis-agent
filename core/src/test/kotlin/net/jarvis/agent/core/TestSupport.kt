package net.jarvis.agent.core

import net.jarvis.agent.core.tools.CancelHandler

class FakeTool(
    override val spec: ToolSpec,
    private val describeText: String = "действие",
    private val result: ToolResult = ToolResult(ok = true, message = "сделано"),
    private val verifyResult: Boolean = true,
    private val clarifyResult: Clarification? = null,
) : Tool, Clarifiable {

    val executions = mutableListOf<Pair<Args, String>>()

    override fun describe(args: Args): String = describeText

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        executions += args to utteranceId
        return result
    }

    override suspend fun verify(args: Args): Boolean = verifyResult

    override suspend fun clarify(args: Args): Clarification? = clarifyResult
}

class FakeCancelHandler : CancelHandler {
    var cancelled = false
    override fun cancel(): String {
        cancelled = true
        return "Отменил. Ничего не делаю."
    }

    override fun isIdle(): Boolean = true
}

fun intent(
    toolId: String,
    args: Args = Args.EMPTY,
    confidence: Double = 1.0,
    utteranceId: String = "u1",
    phrase: String = toolId,
    proposedByAgent: Boolean = false,
    then: List<Intent> = emptyList(),
): Intent = Intent(
    toolId = toolId,
    args = args,
    confidence = confidence,
    utteranceId = utteranceId,
    phrase = phrase,
    proposedByAgent = proposedByAgent,
    then = then,
)

fun registryOf(vararg tools: Tool): ToolRegistry {
    val registry = ToolRegistry()
    tools.forEach { registry.register(it) }
    return registry
}

fun textArgs(name: String, value: String): Args = Args.of(name to ArgValue.Text(value))
