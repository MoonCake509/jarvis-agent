package net.jarvis.agent

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolRegistry
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import net.jarvis.agent.proactive.InMemoryProactiveShownStore
import net.jarvis.agent.proactive.ProactiveKind
import net.jarvis.agent.proactive.ProactiveNotifier
import net.jarvis.agent.proactive.ProactiveRunner
import net.jarvis.agent.settings.AppSettings
import net.jarvis.agent.settings.InMemorySettingsStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** Проактивный прогон: что показываем, что молча пропускаем и что не повторяем. */
class ProactiveRunnerTest {

    private class StubTool(
        override val spec: ToolSpec,
        private val result: ToolResult,
        private val throws: Boolean = false,
    ) : Tool {

        var calls = 0
        var lastArgs: Args? = null
        var lastUtterance: String? = null

        override fun describe(args: Args): String = spec.title

        override suspend fun execute(args: Args, utteranceId: String): ToolResult {
            calls++
            lastArgs = args
            lastUtterance = utteranceId
            if (throws) throw IllegalStateException("инструмент упал")
            return result
        }

        override suspend fun verify(args: Args): Boolean = true
    }

    private class RecordingNotifier : ProactiveNotifier {

        val posted = mutableListOf<Pair<ProactiveKind, String>>()

        override fun notify(kind: ProactiveKind, text: String) {
            posted += kind to text
        }
    }

    private class Rig(
        settings: AppSettings = AppSettings(quietEnabled = false),
        morning: ToolResult = ToolResult(ok = true, message = "Утро: задач 2."),
        evening: ToolResult = ToolResult(ok = true, message = "Вечер: расходы 500 ₽."),
        week: ToolResult = ToolResult(ok = true, message = "Неделя: расходы 3 500 ₽."),
        anomalies: ToolResult = ToolResult(ok = true, message = "Новых сигналов нет.", data = mapOf("count" to "0")),
        morningThrows: Boolean = false,
    ) {

        val registry = ToolRegistry()
        val shown = InMemoryProactiveShownStore()
        val notifier = RecordingNotifier()
        val store = InMemorySettingsStore(settings)
        val runner = ProactiveRunner(registry, store, shown, notifier, FixedClock(0L))

        private fun digestSpec(id: String) = ToolSpec(
            id = id,
            args = ArgsSchema.of(ArgField("date", ArgType.TEXT, required = false)),
            level = { _, _ -> 0 },
        )

        val morningTool = StubTool(digestSpec("digest.morning"), morning, morningThrows)
        val eveningTool = StubTool(digestSpec("digest.evening"), evening)
        val weekTool = StubTool(digestSpec("digest.week"), week)
        val anomaliesTool = StubTool(
            ToolSpec(id = "anomalies.list", args = ArgsSchema.EMPTY, level = { _, _ -> 0 }),
            anomalies,
        )

        init {
            registry.register(morningTool)
            registry.register(eveningTool)
            registry.register(weekTool)
            registry.register(anomaliesTool)
        }

        fun run(millis: Long): List<ProactiveKind> = runBlocking { runner.runOnce(millis) }

        fun postedKinds(): List<ProactiveKind> = notifier.posted.map { it.first }
    }

    /** 5 января 2026 — понедельник, 11 января — воскресенье. */
    private fun at(month: Int, day: Int, hour: Int): Long =
        LocalDateTime.of(2026, month, day, hour, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test
    fun morningDigestIsPosted() {
        val rig = Rig()

        val posted = rig.run(at(1, 5, 7))

        assertEquals(listOf(ProactiveKind.MORNING), posted)
        assertEquals("Утро: задач 2.", rig.notifier.posted.first().second)
        assertEquals(1, rig.morningTool.calls)
    }

    @Test
    fun digestGetsDateAndUtteranceId() {
        val rig = Rig()

        rig.run(at(1, 5, 7))

        assertEquals("2026-01-05", rig.morningTool.lastArgs?.text("date"))
        assertEquals("proactive-morning_digest-2026-01-05", rig.morningTool.lastUtterance)
    }

    @Test
    fun anomaliesToolGetsNoArgs() {
        val rig = Rig()

        rig.run(at(1, 5, 12))

        assertEquals(1, rig.anomaliesTool.calls)
        assertTrue(rig.anomaliesTool.lastArgs?.values.orEmpty().isEmpty())
    }

    @Test
    fun secondRunSameDayDoesNotRepeat() {
        val rig = Rig()

        rig.run(at(1, 5, 7))
        val second = rig.run(at(1, 5, 8))

        assertTrue(second.isEmpty())
        assertEquals(1, rig.morningTool.calls)
        assertEquals(1, rig.notifier.posted.size)
    }

    @Test
    fun nextDayShowsAgain() {
        val rig = Rig()

        rig.run(at(1, 5, 7))
        rig.run(at(1, 6, 7))

        assertEquals(2, rig.morningTool.calls)
    }

    @Test
    fun quietHoursSuppressEverything() {
        val rig = Rig(settings = AppSettings(quietEnabled = true, quietFromHour = 22, quietToHour = 8))

        assertTrue(rig.run(at(1, 5, 7)).isEmpty())
        assertTrue(rig.run(at(1, 5, 23)).isEmpty())
        assertTrue(rig.notifier.posted.isEmpty())
        assertEquals(0, rig.morningTool.calls)
    }

    @Test
    fun quietHoursDoNotSuppressDaytime() {
        val rig = Rig(settings = AppSettings(quietEnabled = true, quietFromHour = 22, quietToHour = 8))

        rig.run(at(1, 5, 12))

        assertEquals(1, rig.anomaliesTool.calls)
    }

    @Test
    fun emptyDigestIsNotPostedAndNotMarked() {
        val rig = Rig(morning = ToolResult(ok = true, message = "Сводка пока пустая."))

        assertTrue(rig.run(at(1, 5, 7)).isEmpty())
        assertTrue(rig.notifier.posted.isEmpty())
        assertTrue(rig.shown.shown("2026-01-05").isEmpty())

        rig.run(at(1, 5, 8))
        assertEquals(2, rig.morningTool.calls)
    }

    @Test
    fun anomaliesWithoutSignalsAreNotPosted() {
        val rig = Rig()

        val posted = rig.run(at(1, 5, 12))

        assertTrue(posted.isEmpty())
        assertEquals(1, rig.anomaliesTool.calls)
    }

    @Test
    fun anomaliesWithSignalsArePosted() {
        val rig = Rig(
            anomalies = ToolResult(
                ok = true,
                message = "Сигналы: расходы выше обычного.",
                data = mapOf("count" to "1", "kinds" to "spending_above_usual"),
            ),
        )

        val posted = rig.run(at(1, 5, 12))

        assertEquals(listOf(ProactiveKind.ANOMALIES), posted)
    }

    @Test
    fun failureIsNotPosted() {
        val rig = Rig(morning = ToolResult(ok = false, message = "Сервер недоступен: нет связи.", failure = "network"))

        assertTrue(rig.run(at(1, 5, 7)).isEmpty())
        assertTrue(rig.notifier.posted.isEmpty())
    }

    @Test
    fun exceptionIsNotPosted() {
        val rig = Rig(morningThrows = true)

        assertTrue(rig.run(at(1, 5, 7)).isEmpty())
        assertEquals(1, rig.morningTool.calls)
    }

    @Test
    fun missingToolIsSkipped() {
        val rig = Rig()
        val empty = ProactiveRunner(
            ToolRegistry(),
            rig.store,
            rig.shown,
            rig.notifier,
            FixedClock(0L),
        )

        val posted = runBlocking { empty.runOnce(at(1, 5, 7)) }

        assertTrue(posted.isEmpty())
    }

    @Test
    fun eveningDigestInWindow() {
        val rig = Rig()

        val posted = rig.run(at(1, 5, 21))

        assertEquals(listOf(ProactiveKind.EVENING), posted)
    }

    @Test
    fun weeklyDigestOnSundayEvening() {
        val rig = Rig()

        val posted = rig.run(at(1, 11, 19))

        assertTrue(ProactiveKind.WEEK in posted)
        assertEquals(1, rig.weekTool.calls)
    }

    @Test
    fun weeklyDigestNotOnMonday() {
        val rig = Rig()

        rig.run(at(1, 5, 19))

        assertEquals(0, rig.weekTool.calls)
        assertFalse(ProactiveKind.WEEK in rig.postedKinds())
    }

    @Test
    fun outsideWindowsNothingIsCalled() {
        val rig = Rig()

        val posted = rig.run(at(1, 5, 3))

        assertTrue(posted.isEmpty())
        assertEquals(0, rig.morningTool.calls)
        assertEquals(0, rig.eveningTool.calls)
        assertEquals(0, rig.weekTool.calls)
        assertEquals(0, rig.anomaliesTool.calls)
    }
}
