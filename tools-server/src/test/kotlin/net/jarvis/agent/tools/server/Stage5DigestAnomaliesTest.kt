package net.jarvis.agent.tools.server

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.server.TransportResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage5DigestAnomaliesTest {

    private val digestBody = """
        {"kind":"morning","date":"2026-12-30","generated_at":"2026-12-30T08:00:00","sections":{"weather":null},"text":"Утренняя сводка на 30 декабря 2026\nПогода: погода не обновлялась."}
    """.trimIndent()

    private fun dateArgs(date: String) = Args.of("date" to ArgValue.Text(date))

    private fun assertFailure(result: ToolResult, expected: String) {
        assertFalse(result.ok)
        assertEquals("server:" + expected, result.failure)
    }

    // --- Сводки ---------------------------------------------------------

    @Test
    fun morningSpeaksServerTextAndData() = runBlocking {
        val transport = FakeTransport().on("/api/v1/digest/morning", digestBody)
        val result = DigestMorningTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.startsWith("Утренняя сводка на 30 декабря 2026"))
        assertTrue(result.message.contains("Погода: погода не обновлялась."))
        assertEquals("morning", result.data["kind"])
        assertEquals("2026-12-30", result.data["date"])
        assertEquals("2026-12-30T08:00:00", result.data["generated_at"])
        assertEquals("GET", transport.lastMethod())
        assertEquals(1, transport.callsTo("/api/v1/digest/morning"))
    }

    @Test
    fun eveningUsesEveningPath() = runBlocking {
        val transport = FakeTransport().on(
            "/api/v1/digest/evening",
            """{"kind":"evening","date":"2026-12-30","generated_at":"2026-12-30T21:00:00","text":"Вечерняя сводка."}""",
        )
        val result = DigestEveningTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals("Вечерняя сводка.", result.message)
        assertEquals("evening", result.data["kind"])
        assertEquals(1, transport.callsTo("/api/v1/digest/evening"))
    }

    @Test
    fun weekUsesWeekPath() = runBlocking {
        val transport = FakeTransport().on(
            "/api/v1/digest/week",
            """{"kind":"week","date":"2026-12-30","generated_at":"2026-12-30T09:00:00","text":"Сводка за неделю."}""",
        )
        val result = DigestWeekTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals("Сводка за неделю.", result.message)
        assertEquals("week", result.data["kind"])
        assertEquals(1, transport.callsTo("/api/v1/digest/week"))
    }

    @Test
    fun dateArgBecomesQuery() = runBlocking {
        val transport = FakeTransport().on("/api/v1/digest/morning", digestBody)
        DigestMorningTool(fakeClient(transport)).execute(dateArgs("2026-12-29"), "u1")

        assertEquals("date=2026-12-29", transport.queryOf("/api/v1/digest/morning"))
    }

    @Test
    fun noDateSendsNoQuery() = runBlocking {
        val transport = FakeTransport().on("/api/v1/digest/morning", digestBody)
        DigestMorningTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertEquals("", transport.queryOf("/api/v1/digest/morning"))
    }

    @Test
    fun blankDateSendsNoQuery() = runBlocking {
        val transport = FakeTransport().on("/api/v1/digest/morning", digestBody)
        DigestMorningTool(fakeClient(transport)).execute(dateArgs("   "), "u1")

        assertEquals("", transport.queryOf("/api/v1/digest/morning"))
    }

    @Test
    fun emptyDigestTextIsHonest() = runBlocking {
        val transport = FakeTransport().on(
            "/api/v1/digest/week",
            """{"kind":"week","date":"2026-12-30","generated_at":"2026-12-30T09:00:00","text":""}""",
        )
        val result = DigestWeekTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals("Сводка пока пустая.", result.message)
        assertEquals("week", result.data["kind"])
        assertEquals("2026-12-30", result.data["date"])
    }

    @Test
    fun whitespaceDigestTextIsHonest() = runBlocking {
        val transport = FakeTransport().on(
            "/api/v1/digest/evening",
            """{"kind":"evening","date":"2026-12-30","generated_at":"x","text":"   "}""",
        )
        val result = DigestEveningTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals("Сводка пока пустая.", result.message)
    }

    @Test
    fun missingTextFieldIsHonest() = runBlocking {
        val transport = FakeTransport().on("/api/v1/digest/week", """{"kind":"week"}""")
        val result = DigestWeekTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals("Сводка пока пустая.", result.message)
        assertEquals("week", result.data["kind"])
        assertEquals("", result.data["date"])
        assertEquals("", result.data["generated_at"])
    }

    @Test
    fun digestUnauthorized() = runBlocking {
        val transport = FakeTransport().on("/api/v1/digest/morning", "{}", 401)
        val result = DigestMorningTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "unauthorized")
        assertTrue(result.message.contains("токен"))
    }

    @Test
    fun digestTimeout() = runBlocking {
        val transport = FakeTransport().onResult("/api/v1/digest/morning", TransportResult.Timeout)
        val result = DigestMorningTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "timeout")
        assertTrue(result.message.contains("не ответил вовремя"))
    }

    @Test
    fun digestNetworkError() = runBlocking {
        val transport = FakeTransport().onResult("/api/v1/digest/evening", TransportResult.Network("refused"))
        val result = DigestEveningTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "network")
        assertTrue(result.message.contains("нет связи"))
    }

    @Test
    fun digestBadResponse() = runBlocking {
        val transport = FakeTransport().on("/api/v1/digest/week", "не json")
        val result = DigestWeekTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "bad_response")
        assertTrue(result.message.contains("не так, как я ждал"))
    }

    @Test
    fun digestHttpErrorSpeaksServerMessage() = runBlocking {
        val transport = FakeTransport().on(
            "/api/v1/digest/morning",
            """{"error":{"code":"internal","message":"Сбой сборки сводки"}}""",
            500,
        )
        val result = DigestMorningTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "internal")
        assertTrue(result.message.contains("Сбой сборки сводки"))
    }

    @Test
    fun digestSpecsAreLevelZeroAndOnline() {
        val client = fakeClient(FakeTransport())
        val device = DeviceState()
        for (tool in listOf(DigestMorningTool(client), DigestEveningTool(client), DigestWeekTool(client))) {
            assertEquals(0, tool.spec.level(Args.EMPTY, device))
            assertFalse(tool.spec.offline)
            assertTrue(tool.spec.announced)
        }
        assertEquals("digest.morning", DigestMorningTool(client).spec.id)
        assertEquals("digest.evening", DigestEveningTool(client).spec.id)
        assertEquals("digest.week", DigestWeekTool(client).spec.id)
    }

    @Test
    fun digestDescribeMatchesKind() {
        val client = fakeClient(FakeTransport())
        assertEquals("показать утреннюю сводку", DigestMorningTool(client).describe(Args.EMPTY))
        assertEquals("показать вечернюю сводку", DigestEveningTool(client).describe(Args.EMPTY))
        assertEquals("показать сводку за неделю", DigestWeekTool(client).describe(Args.EMPTY))
    }

    // --- Сигналы об аномалиях -------------------------------------------

    private fun item(kind: String, title: String = "Заголовок") =
        """{"kind":"$kind","severity":"warning","title":"$title","detail":"детали","data":{}}"""

    private fun anomalies(vararg items: String): String =
        """{"generated_at":"2026-12-30T10:00:00","items":[${items.joinToString(",")}]}"""

    @Test
    fun anomaliesEmptyIsHonest() = runBlocking {
        val transport = FakeTransport().on("/api/v1/anomalies", anomalies())
        val result = AnomaliesListTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals("Новых сигналов нет.", result.message)
        assertEquals("0", result.data["count"])
        assertEquals("", result.data["kinds"])
    }

    @Test
    fun spendingSignalPhrase() = runBlocking {
        val transport = FakeTransport().on("/api/v1/anomalies", anomalies(item("spending_above_usual")))
        val result = AnomaliesListTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals("Сигналы: расходы выше обычного.", result.message)
        assertEquals("1", result.data["count"])
        assertEquals("spending_above_usual", result.data["kinds"])
    }

    @Test
    fun lowActivitySignalPhrase() = runBlocking {
        val transport = FakeTransport().on("/api/v1/anomalies", anomalies(item("low_activity")))
        val result = AnomaliesListTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.message.contains("мало двигался"))
        assertEquals("low_activity", result.data["kinds"])
    }

    @Test
    fun subscriptionSignalPhrase() = runBlocking {
        val transport = FakeTransport().on("/api/v1/anomalies", anomalies(item("subscription_renewal")))
        val result = AnomaliesListTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.message.contains("пора продлить подписку"))
        assertEquals("subscription_renewal", result.data["kinds"])
    }

    @Test
    fun weeklySummarySignalPhrase() = runBlocking {
        val transport = FakeTransport().on("/api/v1/anomalies", anomalies(item("weekly_summary")))
        val result = AnomaliesListTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.message.contains("сводка за неделю"))
        assertEquals("weekly_summary", result.data["kinds"])
    }

    @Test
    fun allFourSignalsAreListed() = runBlocking {
        val transport = FakeTransport().on(
            "/api/v1/anomalies",
            anomalies(
                item("spending_above_usual"),
                item("low_activity"),
                item("subscription_renewal"),
                item("weekly_summary"),
            ),
        )
        val result = AnomaliesListTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals(
            "Сигналы: расходы выше обычного; мало двигался; пора продлить подписку; сводка за неделю.",
            result.message,
        )
        assertEquals("4", result.data["count"])
        assertEquals(
            "spending_above_usual,low_activity,subscription_renewal,weekly_summary",
            result.data["kinds"],
        )
    }

    @Test
    fun duplicateKindsCountedButKindsAreUnique() = runBlocking {
        val transport = FakeTransport().on(
            "/api/v1/anomalies",
            anomalies(item("subscription_renewal"), item("low_activity"), item("subscription_renewal")),
        )
        val result = AnomaliesListTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertEquals("3", result.data["count"])
        assertEquals("subscription_renewal,low_activity", result.data["kinds"])
        assertEquals(
            "Сигналы: пора продлить подписку; мало двигался; пора продлить подписку.",
            result.message,
        )
    }

    @Test
    fun unknownKindFallsBackToTitleThenKind() = runBlocking {
        val transport = FakeTransport().on(
            "/api/v1/anomalies",
            anomalies(item("weather_alert", title = "Гроза"), item("other_unknown", title = "")),
        )
        val result = AnomaliesListTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertEquals("Сигналы: Гроза; other_unknown.", result.message)
        assertEquals("weather_alert,other_unknown", result.data["kinds"])
    }

    @Test
    fun anomaliesUnauthorized() = runBlocking {
        val transport = FakeTransport().on("/api/v1/anomalies", "{}", 401)
        val result = AnomaliesListTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "unauthorized")
    }

    @Test
    fun anomaliesTimeout() = runBlocking {
        val transport = FakeTransport().onResult("/api/v1/anomalies", TransportResult.Timeout)
        val result = AnomaliesListTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "timeout")
    }

    @Test
    fun anomaliesNetworkError() = runBlocking {
        val transport = FakeTransport().onResult("/api/v1/anomalies", TransportResult.Network("down"))
        val result = AnomaliesListTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "network")
    }

    @Test
    fun anomaliesBadResponse() = runBlocking {
        val transport = FakeTransport().on("/api/v1/anomalies", "<html>")
        val result = AnomaliesListTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "bad_response")
    }

    @Test
    fun anomaliesHttpError() = runBlocking {
        val transport = FakeTransport().on(
            "/api/v1/anomalies",
            """{"error":{"code":"validation_error","message":"now: некорректная дата"}}""",
            422,
        )
        val result = AnomaliesListTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "validation_error")
        assertTrue(result.message.contains("некорректная дата"))
    }

    @Test
    fun anomaliesSpecIsLevelZeroAndOnline() {
        val tool = AnomaliesListTool(fakeClient(FakeTransport()))
        assertEquals(0, tool.spec.level(Args.EMPTY, DeviceState(locked = true)))
        assertFalse(tool.spec.offline)
        assertEquals("anomalies.list", tool.spec.id)
        assertEquals("проверить сигналы об аномалиях", tool.describe(Args.EMPTY))
    }

    @Test
    fun anomaliesCallUsesGetOnAnomalies() = runBlocking {
        val transport = FakeTransport().on("/api/v1/anomalies", anomalies())
        AnomaliesListTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertEquals(1, transport.callsTo("/api/v1/anomalies"))
        assertEquals("GET", transport.lastMethod())
    }
}
