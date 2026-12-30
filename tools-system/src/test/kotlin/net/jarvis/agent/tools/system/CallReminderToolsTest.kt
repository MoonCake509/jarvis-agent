package net.jarvis.agent.tools.system

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.ToolCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

private class FakeCallHistoryReader(var result: CallLookup = CallLookup.NoCalls) : CallHistoryReader {
    val keys = mutableListOf<String>()

    override suspend fun lastCallTo(nameKey: String): CallLookup {
        keys += nameKey
        return result
    }
}

class CallReminderToolsTest {

    private fun millisAt(year: Int, month: Int, day: Int): Long =
        LocalDateTime.of(year, month, day, 12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val callAt = millisAt(2026, 12, 18)

    private fun mamaArgs(name: String = "маме", key: String = "мама"): Args = Args.of(
        "name" to ArgValue.Text(name),
        "nameKey" to ArgValue.Text(key),
    )

    private fun found(daysAgo: Long, name: String = "Мама"): CallLookup =
        CallLookup.Found(name, callAt, daysAgo)

    // --- Найдено и порог -------------------------------------------------

    @Test
    fun foundWithinThresholdSpeaksDaysAndDate() = runBlocking {
        val reader = FakeCallHistoryReader(found(2))
        val result = ProactiveCallReminderTool(reader).execute(mamaArgs(), "u1")

        assertTrue(result.ok)
        assertEquals("Последний раз звонил маме 2 дня назад (18.12.2026).", result.message)
        assertEquals(null, result.failure)
        assertEquals("2", result.data["days_ago"])
        assertEquals("нет", result.data["overdue"])
        assertEquals("Мама", result.data["name"])
        assertEquals(listOf("мама"), reader.keys)
    }

    @Test
    fun foundOverThresholdAddsReminder() = runBlocking {
        val reader = FakeCallHistoryReader(found(12))
        val result = ProactiveCallReminderTool(reader).execute(mamaArgs(), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.startsWith("Последний раз звонил маме 12 дней назад (18.12.2026)."))
        assertTrue(result.message.endsWith(" Давно не звонил — позвони."))
        assertEquals("да", result.data["overdue"])
        assertEquals("7", result.data["threshold_days"])
    }

    @Test
    fun thresholdIsStrictlyGreater() = runBlocking {
        val reader = FakeCallHistoryReader(found(7))
        val result = ProactiveCallReminderTool(reader).execute(mamaArgs(), "u1")

        assertTrue(result.ok)
        assertFalse(result.message.contains("Давно не звонил"))
        assertEquals("нет", result.data["overdue"])
    }

    @Test
    fun customThresholdTriggersReminder() = runBlocking {
        val reader = FakeCallHistoryReader(found(4))
        val result = ProactiveCallReminderTool(reader, thresholdDays = 3).execute(mamaArgs(), "u1")

        assertTrue(result.message.contains("Давно не звонил — позвони."))
        assertEquals("3", result.data["threshold_days"])
    }

    @Test
    fun customThresholdAllowsRecentCall() = runBlocking {
        val reader = FakeCallHistoryReader(found(8))
        val result = ProactiveCallReminderTool(reader, thresholdDays = 10).execute(mamaArgs(), "u1")

        assertFalse(result.message.contains("Давно не звонил"))
        assertEquals("10", result.data["threshold_days"])
    }

    @Test
    fun todayCallSaysToday() = runBlocking {
        val reader = FakeCallHistoryReader(found(0))
        val result = ProactiveCallReminderTool(reader).execute(mamaArgs(), "u1")

        assertEquals("Последний раз звонил маме сегодня (18.12.2026).", result.message)
    }

    @Test
    fun yesterdayCallSaysYesterday() = runBlocking {
        val reader = FakeCallHistoryReader(found(1))
        val result = ProactiveCallReminderTool(reader).execute(mamaArgs(), "u1")

        assertEquals("Последний раз звонил маме вчера (18.12.2026).", result.message)
    }

    @Test
    fun pluralDayForTwentyOne() = runBlocking {
        val reader = FakeCallHistoryReader(found(21))
        val result = ProactiveCallReminderTool(reader).execute(mamaArgs(), "u1")

        assertTrue(result.message.contains("21 день назад"))
    }

    @Test
    fun pluralDaysForTwentyTwo() = runBlocking {
        val reader = FakeCallHistoryReader(found(22))
        val result = ProactiveCallReminderTool(reader).execute(mamaArgs(), "u1")

        assertTrue(result.message.contains("22 дня назад"))
    }

    // --- Нет звонков, нет разрешения, сбой ------------------------------

    @Test
    fun noCallsIsHonestAnswer() = runBlocking {
        val reader = FakeCallHistoryReader(CallLookup.NoCalls)
        val tool = ProactiveCallReminderTool(reader)
        val result = tool.execute(mamaArgs(), "u1")

        assertTrue(result.ok)
        assertEquals("В журнале звонков нет исходящих звонков маме.", result.message)
        assertEquals("0", result.data["count"])
        assertTrue(tool.verify(mamaArgs()))
    }

    @Test
    fun noPermissionRefusesWithHint() = runBlocking {
        val reader = FakeCallHistoryReader(CallLookup.NoPermission)
        val tool = ProactiveCallReminderTool(reader)
        val result = tool.execute(mamaArgs(), "u1")

        assertFalse(result.ok)
        assertEquals("permission:call_log", result.failure)
        assertTrue(result.message.contains("Нет разрешения"))
        assertTrue(result.message.contains("Настройки"))
        assertTrue(result.message.contains("Телефон и звонки"))
        assertFalse(tool.verify(mamaArgs()))
    }

    @Test
    fun failedLookupSpeaksReason() = runBlocking {
        val reader = FakeCallHistoryReader(CallLookup.Failed("журнал занят"))
        val tool = ProactiveCallReminderTool(reader)
        val result = tool.execute(mamaArgs(), "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("журнал занят"))
        assertFalse(tool.verify(mamaArgs()))
    }

    // --- verify и аргументы ---------------------------------------------

    @Test
    fun verifyIsFalseBeforeExecute() {
        val tool = ProactiveCallReminderTool(FakeCallHistoryReader(found(1)))
        runBlocking { assertFalse(tool.verify(mamaArgs())) }
    }

    @Test
    fun verifyBecomesFalseAfterRefusal() = runBlocking {
        val reader = FakeCallHistoryReader(found(1))
        val tool = ProactiveCallReminderTool(reader)
        assertTrue(runBlocking { tool.execute(mamaArgs(), "u1") }.ok)
        assertTrue(tool.verify(mamaArgs()))

        reader.result = CallLookup.NoPermission
        val refused = tool.execute(mamaArgs(), "u2")
        assertFalse(refused.ok)
        assertFalse(tool.verify(mamaArgs()))
    }

    @Test
    fun passesNameKeyToReaderAndUsesNameInSpeech() = runBlocking {
        val reader = FakeCallHistoryReader(found(3, name = "Мама Любимая"))
        val tool = ProactiveCallReminderTool(reader)
        val result = tool.execute(mamaArgs(name = "маме", key = "мама"), "u1")

        assertEquals(listOf("мама"), reader.keys)
        assertTrue(result.message.contains("звонил маме"))
        assertEquals("Мама Любимая", result.data["name"])
        assertEquals("2026-12-18", result.data["last_call"])
    }

    @Test
    fun displayNameFallsBackToKey() = runBlocking {
        val reader = FakeCallHistoryReader(found(2))
        val result = ProactiveCallReminderTool(reader).execute(mamaArgs(name = "  ", key = "мама"), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.contains("звонил мама"))
        assertEquals(listOf("мама"), reader.keys)
    }

    @Test
    fun blankKeyRefusesHonestly() = runBlocking {
        val reader = FakeCallHistoryReader(found(2))
        val result = ProactiveCallReminderTool(reader).execute(mamaArgs(name = "", key = "  "), "u1")

        assertFalse(result.ok)
        assertEquals("no_name", result.failure)
        assertTrue(reader.keys.isEmpty())
    }

    // --- Спецификация ---------------------------------------------------

    @Test
    fun specIsLevelZeroAndOffline() {
        val tool = ProactiveCallReminderTool(FakeCallHistoryReader())
        val device = DeviceState(locked = true, offline = true)

        assertEquals("proactive.call_reminder", tool.spec.id)
        assertEquals(0, tool.spec.level(mamaArgs(), device))
        assertEquals(0, tool.spec.level(mamaArgs(), DeviceState()))
        assertTrue(tool.spec.offline)
        assertFalse(tool.spec.allowedWhenLocked)
        assertEquals(ToolCategory.CONNECT, tool.spec.category)
        assertTrue(tool.spec.announced)
    }

    @Test
    fun specRequiresNameAndNameKeyText() {
        val tool = ProactiveCallReminderTool(FakeCallHistoryReader())

        assertTrue(tool.spec.args.validate(mamaArgs()).isEmpty())
        assertEquals(2, tool.spec.args.validate(Args.EMPTY).size)
        assertEquals(ArgType.TEXT, tool.spec.args.fields.first { it.name == "name" }.type)
        assertEquals(ArgType.TEXT, tool.spec.args.fields.first { it.name == "nameKey" }.type)
        assertTrue(tool.spec.args.fields.all { it.required })
    }

    @Test
    fun describeMentionsName() {
        val tool = ProactiveCallReminderTool(FakeCallHistoryReader())
        assertEquals("давно ли звонил маме", tool.describe(mamaArgs()))
        assertEquals("давно ли звонил контакт", tool.describe(Args.EMPTY))
    }
}
