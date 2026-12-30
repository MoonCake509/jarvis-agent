package net.jarvis.agent.nlu

/** Калькулятор: «посчитай 15 процентов от 4200», «сколько будет 7 умножить на 8». */
internal object CalcCommands {

    private val calc = Regex(
        "^(?:посчитай|посчитать|вычисли|вычислить|сколько\\s+будет|сколько\\s+получится)\\s+(.+)$",
    )

    fun match(c: Ctx): ParseResult? {
        val match = calc.find(c.text) ?: return null
        val expression = Numbers.wordsToDigits(match.groupValues[1].trim())
        if (expression.isEmpty()) return c.clarify("Что посчитать?", "выражение")
        return c.command("calc.eval", mapOf("expression" to Slot.Text(expression)))
    }
}
