package net.jarvis.agent.core

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt

/** Что получилось из выражения: число или понятная человеку проблема. */
sealed class CalcOutcome {
    data class Value(val value: Double) : CalcOutcome()
    data class Problem(val code: String, val message: String) : CalcOutcome()
}

/**
 * Арифметика без сети и без обращения к телефону: «15 процентов от 4200»,
 * «7 умножить на 8», «(2 + 3) * 4». Слова и знаки равнозначны.
 */
object Calc {

    /** Больше этого числа точность не обещаю: отвечаю «слишком большое». */
    const val LIMIT = 1e15

    const val EMPTY = "empty_expression"
    const val BAD = "bad_expression"
    const val PERCENT_NO_BASE = "percent_without_base"
    const val DIVIDE_BY_ZERO = "divide_by_zero"
    const val NEGATIVE_SQRT = "negative_sqrt"
    const val NOT_FINITE = "not_finite"

    private const val TOO_BIG = "Слишком большое число, точно не посчитаю."
    private const val UNPARSEABLE = "Не понял выражение. Скажи, например: посчитай 15 процентов от 4200."
    private const val EMPTY_TEXT = "Скажи, что посчитать."

    fun evaluate(raw: String): CalcOutcome {
        val text = raw.trim()
        if (text.isEmpty()) return CalcOutcome.Problem(EMPTY, EMPTY_TEXT)
        val tokens = tokenize(normalize(text)) ?: return CalcOutcome.Problem(BAD, UNPARSEABLE)
        if (tokens.isEmpty()) return CalcOutcome.Problem(EMPTY, EMPTY_TEXT)
        return try {
            val parser = CalcParser(tokens)
            val value = parser.expression()
            parser.expectEnd()
            if (!value.isFinite() || abs(value) >= LIMIT) {
                CalcOutcome.Problem(NOT_FINITE, TOO_BIG)
            } else {
                CalcOutcome.Value(value)
            }
        } catch (problem: CalcProblem) {
            CalcOutcome.Problem(problem.code, problem.message ?: UNPARSEABLE)
        }
    }

    /** Ответ для человека: целое без точки, дробное — до шести знаков без хвостовых нулей. */
    fun format(value: Double): String {
        if (value == floor(value) && abs(value) < LIMIT) return value.toLong().toString()
        return BigDecimal.valueOf(value).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }

    private fun normalize(raw: String): String {
        var text = raw.lowercase().replace('ё', 'е')
        text = text.replace('×', '*').replace('÷', '/').replace('−', '-').replace('—', '-')
        text = text.replace(',', '.')
        text = swap(text, "квадратный корень из|корень из|корень", "sqrt")
        text = swap(text, "умножить на|умножить|помножить на|помножить|умножь на|умножь", "*")
        text = swap(text, "разделить на|разделить|поделить на|поделить|делить на|делить|раздели на|раздели", "/")
        text = swap(text, "в степени|в степень", "^")
        text = swap(text, "прибавить|прибавь|плюс", "+")
        text = swap(text, "отнять|отними|вычти|минус", "-")
        text = swap(text, "процентов|процента|процент|проц", "%")
        text = swap(text, "тысяча|тысячи|тысяч|тысячу|тыс", THOUSANDS)
        return text
    }

    /** Меняет слово или словосочетание целиком: «от» не должен задевать «остаток». */
    private fun swap(text: String, words: String, to: String): String =
        Regex("(?<![а-яa-z0-9])(?:" + words + ")(?![а-яa-z0-9])").replace(text, " " + to + " ")

    private fun tokenize(text: String): List<String>? {
        val tokens = mutableListOf<String>()
        var index = 0
        while (index < text.length) {
            val char = text[index]
            when {
                char.isWhitespace() -> index++
                char.isDigit() || char == '.' -> {
                    val start = index
                    while (index < text.length && (text[index].isDigit() || text[index] == '.')) index++
                    tokens += text.substring(start, index)
                }
                char in "+-*/^()%" -> {
                    tokens += char.toString()
                    index++
                }
                char.isLetter() -> {
                    val start = index
                    while (index < text.length && text[index].isLetter()) index++
                    tokens += text.substring(start, index)
                }
                else -> return null
            }
        }
        return tokens
    }
}

private const val THOUSANDS = "тыс"

/** Понятная человеку причина, почему выражение не посчиталось. */
private class CalcProblem(val code: String, message: String) : RuntimeException(message)

/**
 * Разбор выражения: сложение и вычитание → умножение и деление → степень → унарный минус.
 * Проценты читаются как «N процентов от X» и применяются к X, а не к соседнему слагаемому.
 */
private class CalcParser(private val tokens: List<String>) {

    private var position = 0

    fun expression(): Double {
        var value = term()
        while (true) {
            when (peek()) {
                "+" -> {
                    position++
                    value += term()
                }
                "-" -> {
                    position++
                    value -= term()
                }
                else -> return value
            }
        }
    }

    fun expectEnd() {
        val token = peek() ?: return
        throw CalcProblem(Calc.BAD, "Не понял «" + token + "». Скажи проще: например, 7 умножить на 8.")
    }

    private fun term(): Double {
        var value = unary()
        while (true) {
            when (peek()) {
                "*" -> {
                    position++
                    value *= unary()
                }
                "/" -> {
                    position++
                    val divisor = unary()
                    if (divisor == 0.0) throw CalcProblem(Calc.DIVIDE_BY_ZERO, "На ноль делить нельзя.")
                    value /= divisor
                }
                else -> return value
            }
        }
    }

    private fun unary(): Double = when (peek()) {
        "-" -> {
            position++
            -unary()
        }
        "+" -> {
            position++
            unary()
        }
        else -> power()
    }

    private fun power(): Double {
        val base = postfix()
        if (peek() != "^") return base
        position++
        return base.pow(unary())
    }

    private fun postfix(): Double {
        var value = primary()
        while (peek() == THOUSANDS) {
            position++
            value *= 1000.0
            val tail = peek()?.toDoubleOrNull()
            if (tail != null && tail >= 0.0 && tail < 1000.0 && tail == floor(tail)) {
                position++
                value += tail
            }
        }
        if (peek() != "%") return value
        position++
        if (peek() != "от" || tokens.getOrNull(position + 1) == null) {
            throw CalcProblem(Calc.PERCENT_NO_BASE, "Скажи, от чего посчитать проценты.")
        }
        position++
        val base = unary()
        return base * value / 100.0
    }

    private fun primary(): Double {
        val token = peek() ?: throw CalcProblem(Calc.BAD, "Не хватает числа в конце выражения.")
        position++
        return when (token) {
            "(" -> {
                val value = expression()
                if (peek() != ")") throw CalcProblem(Calc.BAD, "Не хватает закрывающей скобки.")
                position++
                value
            }
            "sqrt" -> {
                val value = unary()
                if (value < 0.0) throw CalcProblem(Calc.NEGATIVE_SQRT, "Корень из отрицательного числа не считаю.")
                sqrt(value)
            }
            else -> token.toDoubleOrNull() ?: throw CalcProblem(Calc.BAD, "Не понял «" + token + "».")
        }
    }

    private fun peek(): String? = tokens.getOrNull(position)
}
