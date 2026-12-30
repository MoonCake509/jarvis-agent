package net.jarvis.agent.core.tools

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Calc
import net.jarvis.agent.core.CalcOutcome
import net.jarvis.agent.core.Clarifiable
import net.jarvis.agent.core.Clarification
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec

/**
 * «Посчитай 15 процентов от 4200»: арифметика без сети и без обращения к телефону.
 * Уровень 0 — чтение, ничего не меняет. На заблокированном экране не работает:
 * там остаются только таймер, будильник, фонарик и громкость.
 */
class CalcTool : Tool, Clarifiable {

    override val spec = ToolSpec(
        id = "calc.eval",
        args = ArgsSchema.of(ArgField("expression", ArgType.TEXT, required = true)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
        title = "посчитать",
        category = ToolCategory.INFO,
    )

    override fun describe(args: Args): String {
        val expression = args.text("expression")?.trim().orEmpty()
        if (expression.isEmpty()) return "посчитать"
        return "посчитать «" + expression + "»"
    }

    override suspend fun clarify(args: Args): Clarification? {
        val expression = args.text("expression")?.trim().orEmpty()
        if (expression.isEmpty()) {
            return Clarification("Что посчитать?", listOf("15 процентов от 4200", "7 умножить на 8"))
        }
        val outcome = Calc.evaluate(expression)
        if (outcome is CalcOutcome.Problem && outcome.code == Calc.PERCENT_NO_BASE) {
            return Clarification("От чего посчитать проценты?", listOf(expression + " от 1000"))
        }
        return null
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val expression = args.text("expression")?.trim().orEmpty()
        return when (val outcome = Calc.evaluate(expression)) {
            is CalcOutcome.Value -> {
                val answer = Calc.format(outcome.value)
                ToolResult(
                    ok = true,
                    message = "Получается " + answer + ".",
                    data = mapOf("result" to answer, "expression" to expression),
                )
            }
            is CalcOutcome.Problem -> ToolResult(
                ok = false,
                message = outcome.message,
                failure = outcome.code,
            )
        }
    }

    /** Проверяю по данным: выражение должно считаться тем же путём, что и при ответе. */
    override suspend fun verify(args: Args): Boolean {
        val expression = args.text("expression")?.trim().orEmpty()
        return Calc.evaluate(expression) is CalcOutcome.Value
    }
}
