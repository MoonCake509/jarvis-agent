package net.jarvis.agent.core

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.tools.CalcTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val DELTA = 1e-9

private fun expr(expression: String): Args = textArgs("expression", expression)

private fun number(expression: String): Double {
    val outcome = Calc.evaluate(expression)
    assertTrue("ожидалось число: " + expression + ", получено " + outcome, outcome is CalcOutcome.Value)
    return (outcome as CalcOutcome.Value).value
}

private fun problem(expression: String): String {
    val outcome = Calc.evaluate(expression)
    assertTrue("ожидалась проблема: " + expression + ", получено " + outcome, outcome is CalcOutcome.Problem)
    return (outcome as CalcOutcome.Problem).code
}

class CalcTest {

    @Test
    fun percentOfNumber() {
        assertEquals(630.0, number("15 процентов от 4200"), DELTA)
        assertEquals(630.0, number("15% от 4200"), DELTA)
        assertEquals(0.0, number("0 процентов от 4200"), DELTA)
        assertEquals(4200.0, number("100 процентов от 4200"), DELTA)
        assertEquals(3150.0, number("75 процентов от 4200"), DELTA)
    }

    @Test
    fun percentAppliesToBase() {
        assertEquals(30.0, number("10 процентов от 250 плюс 5"), DELTA)
        assertEquals(50.0, number("20 процентов от (100 + 150)"), DELTA)
        assertEquals(105.0, number("100 плюс 5 процентов от 100"), DELTA)
    }

    @Test
    fun wordsAndSymbolsAreEqual() {
        assertEquals(56.0, number("7 умножить на 8"), DELTA)
        assertEquals(56.0, number("7 * 8"), DELTA)
        assertEquals(2.5, number("10 разделить на 4"), DELTA)
        assertEquals(2.5, number("10 / 4"), DELTA)
        assertEquals(4.0, number("2 плюс 2"), DELTA)
        assertEquals(5.0, number("9 минус 4"), DELTA)
        assertEquals(12.0, number("7 прибавить 5"), DELTA)
        assertEquals(2.0, number("7 отнять 5"), DELTA)
    }

    @Test
    fun precedenceAndParentheses() {
        assertEquals(6.0, number("2 + 2 * 2"), DELTA)
        assertEquals(6.0, number("2 плюс 2 умножить на 2"), DELTA)
        assertEquals(20.0, number("(2 + 3) * 4"), DELTA)
        assertEquals(8.0, number("(2 + 3) * 4 / 2,5"), DELTA)
        assertEquals(-1.0, number("2 - 3 * 1"), DELTA)
    }

    @Test
    fun decimalsWithComma() {
        assertEquals(9.0, number("4,5 умножить на 2"), DELTA)
        assertEquals(0.3, number("0,1 + 0,2"), DELTA)
        assertEquals(1.5, number("3 / 2"), DELTA)
    }

    @Test
    fun thousands() {
        assertEquals(4500.0, number("4 тысячи 200 плюс 300"), DELTA)
        assertEquals(4000.0, number("4 тыс"), DELTA)
        assertEquals(2000.0, number("2 тысячи"), DELTA)
        assertEquals(12000.0, number("12 тысяч"), DELTA)
    }

    @Test
    fun rootAndPower() {
        assertEquals(12.0, number("корень из 144"), DELTA)
        assertEquals(4.0, number("квадратный корень из 16"), DELTA)
        assertEquals(1024.0, number("2 в степени 10"), DELTA)
        assertEquals(512.0, number("2 ^ 3 ^ 2"), DELTA)
    }

    @Test
    fun unaryMinus() {
        assertEquals(2.0, number("минус 5 плюс 7"), DELTA)
        assertEquals(-6.0, number("-(2 + 4)"), DELTA)
        assertEquals(0.5, number("2 в степени минус 1"), DELTA)
        assertEquals(-0.5, number("-1 / 2"), DELTA)
    }

    @Test
    fun divisionByZeroIsProblem() {
        assertEquals(Calc.DIVIDE_BY_ZERO, problem("10 разделить на 0"))
        assertEquals(Calc.DIVIDE_BY_ZERO, problem("10 / (5 - 5)"))
    }

    @Test
    fun negativeRootIsProblem() {
        assertEquals(Calc.NEGATIVE_SQRT, problem("корень из минус 4"))
    }

    @Test
    fun percentWithoutBaseAsks() {
        assertEquals(Calc.PERCENT_NO_BASE, problem("15 процентов"))
        assertEquals(Calc.PERCENT_NO_BASE, problem("15 процентов от"))
        assertEquals(Calc.PERCENT_NO_BASE, problem("15 %"))
    }

    @Test
    fun emptyExpressionIsProblem() {
        assertEquals(Calc.EMPTY, problem(""))
        assertEquals(Calc.EMPTY, problem("   "))
    }

    @Test
    fun garbageIsProblem() {
        assertEquals(Calc.BAD, problem("сколько будет настроение"))
        assertEquals(Calc.BAD, problem("2 плюс 2 плюс"))
        assertEquals(Calc.BAD, problem("4200 ₽"))
        assertEquals(Calc.BAD, problem("(2 + 3"))
        assertEquals(Calc.BAD, problem("1.2.3"))
        assertEquals(Calc.BAD, problem("2 2"))
    }

    @Test
    fun tooBigIsProblem() {
        assertEquals(Calc.NOT_FINITE, problem("2 в степени 10000"))
        assertEquals(Calc.NOT_FINITE, problem("10 в степени 20"))
    }

    @Test
    fun formatIsHumanReadable() {
        assertEquals("630", Calc.format(630.0))
        assertEquals("0", Calc.format(-0.0))
        assertEquals("2.5", Calc.format(2.5))
        assertEquals("0.3", Calc.format(0.1 + 0.2))
        assertEquals("-12", Calc.format(-12.0))
        assertEquals("1.666667", Calc.format(5.0 / 3.0))
    }

    @Test
    fun toolSpecIsReadOnly() {
        val tool = CalcTool()
        assertEquals("calc.eval", tool.spec.id)
        assertEquals(0, tool.spec.level(Args.EMPTY, DeviceState()))
        assertEquals(ToolCategory.INFO, tool.spec.category)
        assertEquals("посчитать", tool.spec.title)
        assertFalse(tool.spec.allowedWhenLocked)
        assertTrue(tool.spec.offline)
        assertNull(tool.spec.inverse)
        assertEquals(listOf("нет expression"), tool.spec.args.validate(Args.EMPTY))
    }

    @Test
    fun toolExecuteAnswersWithNumber() = runBlocking {
        val result = CalcTool().execute(expr("15 процентов от 4200"), "u1")
        assertTrue(result.ok)
        assertEquals("Получается 630.", result.message)
        assertEquals("630", result.data["result"])
        assertEquals("15 процентов от 4200", result.data["expression"])
        assertNull(result.failure)
    }

    @Test
    fun toolExecuteReportsProblem() = runBlocking {
        val result = CalcTool().execute(expr("10 разделить на 0"), "u2")
        assertFalse(result.ok)
        assertEquals(Calc.DIVIDE_BY_ZERO, result.failure)
        assertEquals("На ноль делить нельзя.", result.message)
    }

    @Test
    fun toolVerifyRecomputes() = runBlocking {
        val tool = CalcTool()
        assertTrue(tool.verify(expr("2 плюс 2")))
        assertFalse(tool.verify(expr("2 плюс")))
    }

    @Test
    fun toolClarifiesMissingData() = runBlocking {
        val tool = CalcTool()
        assertEquals("Что посчитать?", tool.clarify(expr(""))?.question)
        assertEquals("От чего посчитать проценты?", tool.clarify(expr("15 процентов"))?.question)
        assertNull(tool.clarify(expr("2 плюс 2")))
    }

    @Test
    fun toolDescribesExpression() {
        val tool = CalcTool()
        assertEquals("посчитать «2 плюс 2»", tool.describe(expr("2 плюс 2")))
        assertEquals("посчитать", tool.describe(Args.EMPTY))
    }

    @Test
    fun gateActsWithoutConfirmation() = runBlocking {
        val gate = Gate(registryOf(CalcTool()))
        val decision = gate.decide(intent("calc.eval", expr("15 процентов от 4200"), 0.9), DeviceState())
        assertTrue(decision is GateDecision.Act)
        assertEquals(0, (decision as GateDecision.Act).level)
    }

    @Test
    fun gateRefusesOnLockedScreen() = runBlocking {
        val gate = Gate(registryOf(CalcTool()))
        val decision = gate.decide(intent("calc.eval", expr("2 плюс 2"), 0.9), DeviceState(locked = true))
        assertTrue(decision is GateDecision.Refuse)
        assertEquals(RefuseReason.LOCKED_SCREEN, (decision as GateDecision.Refuse).reason)
    }

    @Test
    fun gateAsksWhenExpressionMissing() = runBlocking {
        val gate = Gate(registryOf(CalcTool()))
        val decision = gate.decide(intent("calc.eval", Args.EMPTY, 0.9), DeviceState())
        assertTrue(decision is GateDecision.AskAgain)
        assertEquals(AskReason.MISSING_ARGUMENT, (decision as GateDecision.AskAgain).reason)
    }

    @Test
    fun gateAsksWhenPercentHasNoBase() = runBlocking {
        val gate = Gate(registryOf(CalcTool()))
        val decision = gate.decide(intent("calc.eval", expr("15 процентов"), 0.9), DeviceState())
        assertTrue(decision is GateDecision.AskAgain)
        assertEquals(AskReason.AMBIGUOUS, (decision as GateDecision.AskAgain).reason)
    }
}
