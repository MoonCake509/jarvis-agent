package net.jarvis.agent.core.tools

import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec

/** Снимок последнего решения гейта: из журнала, без доступа к агенту. */
data class DecisionSnapshot(
    val phrase: String,
    val parse: String,
    val confidence: Double,
    val level: Int,
    val decision: String,
    val result: String,
)

/** Что агент может рассказать о своих намерениях и решениях. */
interface AgentInsight {
    /** Описание ожидающего подтверждения или null, если его нет. */
    fun pendingPlan(): String?

    /** Последняя запись журнала или null. */
    fun lastDecision(): DecisionSnapshot?
}

/** «Покажи, что ты собираешься сделать». */
class AgentPlanTool(private val insight: AgentInsight) : Tool {

    override val spec = ToolSpec(
        id = "agent.plan",
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = true,
        inverse = null,
        title = "показать, что собираюсь сделать",
        category = ToolCategory.AGENT,
    )

    override fun describe(args: Args): String = "текущие намерения агента"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val pending = insight.pendingPlan()
        if (pending != null) {
            return ToolResult(ok = true, message = "Собираюсь: " + pending, data = mapOf("pending" to "yes"))
        }
        val last = insight.lastDecision()
            ?: return ToolResult(ok = true, message = "Пока ничего не собираюсь делать.")
        return ToolResult(
            ok = true,
            message = "Ничего не жду подтверждения. Последнее действие: «" + last.phrase + "» — " + last.decision + ".",
            data = mapOf("pending" to "no"),
        )
    }

    override suspend fun verify(args: Args): Boolean = true
}

/** «Почему ты так решил»: разбор, уверенность, уровень и решение из журнала. */
class AgentWhyTool(private val insight: AgentInsight) : Tool {

    override val spec = ToolSpec(
        id = "agent.why",
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = true,
        inverse = null,
        title = "объяснить последнее решение",
        category = ToolCategory.AGENT,
    )

    override fun describe(args: Args): String = "причина последнего решения"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val last = insight.lastDecision()
            ?: return ToolResult(ok = true, message = "Решений ещё не было: журнал пуст.")
        val percent = Math.round(last.confidence * 100).toInt()
        val message = "Фраза «" + last.phrase + "» разобрана как " + last.parse +
            ", уверенность " + percent + " процентов. " +
            "Уровень " + last.level + ": " + levelTitle(last.level) + ". Решение: " + last.decision + "."
        return ToolResult(
            ok = true,
            message = message,
            data = mapOf("level" to last.level.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean = true

    private fun levelTitle(level: Int): String = when (level) {
        0 -> "чтение, выполняется сразу"
        1 -> "обратимое действие, выполняется сразу"
        2 -> "внешнее действие, отсчёт три секунды на отмену"
        3 -> "необратимое или внешнее действие, нужно «да»"
        else -> "команда не дошла до инструмента"
    }
}
