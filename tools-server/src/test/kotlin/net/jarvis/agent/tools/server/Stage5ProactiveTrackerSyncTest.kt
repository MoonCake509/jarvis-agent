package net.jarvis.agent.tools.server

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.server.TransportResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

private class FakeTrackerSource(var reading: TrackerReading = TrackerReading.NotConnected) : TrackerSource {
    val dates = mutableListOf<String>()

    override suspend fun read(date: String): TrackerReading {
        dates += date
        return reading
    }
}

class Stage5ProactiveTrackerSyncTest {

    private fun assertFailure(result: ToolResult, expected: String) {
        assertFalse(result.ok)
        assertEquals("server:" + expected, result.failure)
    }

    private fun dateArgs(date: String) = Args.of("date" to ArgValue.Text(date))

    private fun clockAt(year: Int, month: Int, day: Int): FixedClock {
        val millis = LocalDateTime.of(year, month, day, 10, 0)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        return FixedClock(millis)
    }

    // --- Честные отказы ------------------------------------------------

    @Test
    fun trafficMeetingRefusesHonestly() = runBlocking {
        val tool = ProactiveTrafficMeetingTool()
        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("not_implemented", result.failure)
        assertEquals(
            "Не могу предложить перенос встречи: нужны календарь и данные о пробках, а их у меня нет.",
            result.message,
        )
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun trafficMeetingSpecIsLevelZeroOffline() {
        val tool = ProactiveTrafficMeetingTool()
        assertEquals("proactive.traffic_meeting", tool.spec.id)
        assertEquals(0, tool.spec.level(Args.EMPTY, DeviceState(offline = true)))
        assertTrue(tool.spec.offline)
        assertTrue(tool.spec.announced)
        assertEquals("предложить перенос встречи из-за пробок", tool.describe(Args.EMPTY))
    }

    @Test
    fun telegramAutoreplyRefusesHonestly() = runBlocking {
        val tool = ProactiveTelegramAutoreplyTool()
        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("not_implemented", result.failure)
        assertEquals("Автоответ в Telegram не работает: Telegram не подключён (ADR-036).", result.message)
        assertTrue(tool.verify(Args.EMPTY))
    }

    @Test
    fun telegramAutoreplySpecIsLevelZeroOffline() {
        val tool = ProactiveTelegramAutoreplyTool()
        assertEquals("proactive.telegram_autoreply", tool.spec.id)
        assertEquals(0, tool.spec.level(Args.EMPTY, DeviceState(offline = true)))
        assertTrue(tool.spec.offline)
        assertTrue(tool.spec.announced)
        assertEquals(ToolCategory.CONNECT, tool.spec.category)
        assertEquals("включить автоответ в Telegram", tool.describe(Args.EMPTY))
    }

    // --- Регулярная задача отчёта ---------------------------------------

    private val taskResponse = """
        {"id":7,"kind":"report","title":"Отчёт по финансам за неделю","schedule":"cron 0 9 * * 1","next_run":"2027-01-04T09:00:00","enabled":true,"last_run":null,"payload":{"period":"week"}}
    """.trimIndent()

    @Test
    fun reportTaskCreatesMondayReport() = runBlocking {
        val transport = FakeTransport().on("/api/v1/tasks", taskResponse)
        val result = ProactiveReportTaskTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals("Задача создана: каждый понедельник отчёт по финансам.", result.message)
        assertEquals("7", result.data["id"])
        assertEquals("report", result.data["kind"])
        assertEquals("cron 0 9 * * 1", result.data["schedule"])
        assertEquals("2027-01-04T09:00:00", result.data["next_run"])
        assertEquals("POST", transport.lastMethod())
        assertEquals(1, transport.callsTo("/api/v1/tasks"))
    }

    @Test
    fun reportTaskSendsExpectedBody() = runBlocking {
        val transport = FakeTransport().on("/api/v1/tasks", taskResponse)
        ProactiveReportTaskTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        val body = Json.parse(transport.lastBody()!!)
        assertEquals("report", body.getString("kind"))
        assertEquals("cron 0 9 * * 1", body.getString("schedule"))
        assertTrue(body.getString("title")!!.contains("финанс"))
        assertEquals("week", body.get("payload")?.getString("period"))
    }

    @Test
    fun reportTaskUnauthorized() = runBlocking {
        val transport = FakeTransport().on("/api/v1/tasks", "{}", 401)
        val result = ProactiveReportTaskTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "unauthorized")
    }

    @Test
    fun reportTaskTimeout() = runBlocking {
        val transport = FakeTransport().onResult("/api/v1/tasks", TransportResult.Timeout)
        val result = ProactiveReportTaskTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "timeout")
    }

    @Test
    fun reportTaskNetworkError() = runBlocking {
        val transport = FakeTransport().onResult("/api/v1/tasks", TransportResult.Network("refused"))
        val result = ProactiveReportTaskTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "network")
    }

    @Test
    fun reportTaskBadResponse() = runBlocking {
        val transport = FakeTransport().on("/api/v1/tasks", "не json")
        val result = ProactiveReportTaskTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "bad_response")
    }

    @Test
    fun reportTaskValidationError() = runBlocking {
        val transport = FakeTransport().on(
            "/api/v1/tasks",
            """{"error":{"code":"validation_error","message":"расписание: ошибка"}}""",
            422,
        )
        val result = ProactiveReportTaskTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "validation_error")
        assertTrue(result.message.contains("расписание: ошибка"))
    }

    @Test
    fun reportTaskSpecIsLevelOneOnline() {
        val tool = ProactiveReportTaskTool(fakeClient(FakeTransport()))
        assertEquals("proactive.report_task", tool.spec.id)
        assertEquals(1, tool.spec.level(Args.EMPTY, DeviceState()))
        assertFalse(tool.spec.offline)
        assertTrue(tool.spec.announced)
        assertTrue(tool.describe(Args.EMPTY).contains("понедельник"))
    }

    // --- Трекер: инструмент ---------------------------------------------

    @Test
    fun trackerWithoutSourceRefusesHonestly() = runBlocking {
        val transport = FakeTransport()
        val tool = TrackerReportTool(fakeClient(transport))
        val result = tool.execute(Args.EMPTY, "u1")

        assertFalse(result.ok)
        assertEquals("Носимое устройство не подключено.", result.message)
        assertEquals("not_connected", result.failure)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun trackerSpecIsLevelOneWithoutVoice() {
        val tool = TrackerReportTool(fakeClient(FakeTransport()))
        assertEquals("tracker.report", tool.spec.id)
        assertEquals(1, tool.spec.level(Args.EMPTY, DeviceState()))
        assertFalse(tool.spec.offline)
        assertFalse(tool.spec.announced)
        assertEquals(ToolCategory.HEALTH, tool.spec.category)
        assertTrue(tool.spec.args.validate(Args.EMPTY).isEmpty())
        assertTrue(tool.spec.args.validate(dateArgs("2026-12-30")).isEmpty())
    }

    @Test
    fun trackerSendsAllMetrics() = runBlocking {
        val transport = FakeTransport().on("/api/v1/tracker/metrics", """{"id":1,"kind":"steps"}""")
        val source = FakeTrackerSource(
            TrackerReading.Data(
                TrackerMetrics(
                    date = "2026-12-30",
                    steps = 8421,
                    sleepHours = 7.5,
                    weightKg = 70.2,
                    pulse = 62,
                    calories = 2100.0,
                    device = "band-1",
                ),
            ),
        )
        val tool = TrackerReportTool(fakeClient(transport), source)
        val result = tool.execute(dateArgs("2026-12-30"), "u1")

        assertTrue(result.ok)
        assertTrue(result.message.startsWith("Показатели трекера отправлены:"))
        assertTrue(result.message.contains("шаги 8421"))
        assertTrue(result.message.contains("сон 7,5 ч"))
        assertTrue(result.message.contains("вес 70,2 кг"))
        assertTrue(result.message.contains("пульс 62"))
        assertTrue(result.message.contains("калории"))
        assertEquals("5", result.data["count"])
        assertEquals("steps,sleep,weight,pulse,calories", result.data["kinds"])
        assertEquals(listOf("2026-12-30"), source.dates)

        val posts = transport.requests.filter { it.method == "POST" }
        assertEquals(5, posts.size)
        val bodies = posts.map { Json.parse(it.body!!) }
        assertEquals(
            listOf("steps", "sleep", "weight", "pulse", "calories"),
            bodies.map { it.getString("kind") },
        )
        assertEquals(listOf("steps", "h", "kg", "bpm", "kcal"), bodies.map { it.getString("unit") })
        assertEquals(listOf(8421.0, 7.5, 70.2, 62.0, 2100.0), bodies.map { it.get("value")?.asNum() })
        assertTrue(bodies.all { it.getString("at") == "2026-12-30" })
        assertTrue(bodies.all { it.getString("source") == "tracker" })
        assertTrue(bodies.all { it.getString("device") == "band-1" })
        assertTrue(tool.verify(dateArgs("2026-12-30")))
    }

    @Test
    fun trackerDefaultDateComesFromClock() = runBlocking {
        val transport = FakeTransport().on("/api/v1/tracker/metrics", """{"id":1}""")
        val source = FakeTrackerSource(TrackerReading.Data(TrackerMetrics(date = "", steps = 100)))
        val tool = TrackerReportTool(fakeClient(transport), source, clockAt(2026, 12, 30))

        val result = tool.execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals(listOf("2026-12-30"), source.dates)
        assertEquals("2026-12-30", Json.parse(transport.lastBody()!!).getString("at"))
    }

    @Test
    fun trackerSendsOnlyPresentMetrics() = runBlocking {
        val transport = FakeTransport().on("/api/v1/tracker/metrics", """{"id":1}""")
        val source = FakeTrackerSource(
            TrackerReading.Data(TrackerMetrics(date = "2026-12-30", steps = 100, sleepHours = 7.0)),
        )
        val result = TrackerReportTool(fakeClient(transport), source).execute(dateArgs("2026-12-30"), "u1")

        assertTrue(result.ok)
        assertEquals("2", result.data["count"])
        assertEquals("steps,sleep", result.data["kinds"])
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun trackerEmptyReadingIsHonest() = runBlocking {
        val transport = FakeTransport()
        val source = FakeTrackerSource(TrackerReading.Empty)
        val result = TrackerReportTool(fakeClient(transport), source).execute(dateArgs("2026-12-30"), "u1")

        assertTrue(result.ok)
        assertEquals("Нет показателей трекера за 2026-12-30.", result.message)
        assertEquals("0", result.data["count"])
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun trackerDataWithOnlyNullsIsHonest() = runBlocking {
        val transport = FakeTransport()
        val source = FakeTrackerSource(TrackerReading.Data(TrackerMetrics(date = "2026-12-30")))
        val result = TrackerReportTool(fakeClient(transport), source).execute(dateArgs("2026-12-30"), "u1")

        assertTrue(result.ok)
        assertEquals("Нет показателей трекера за 2026-12-30.", result.message)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun trackerSourceFailureRefuses() = runBlocking {
        val transport = FakeTransport()
        val source = FakeTrackerSource(TrackerReading.Failed("нет доступа к датчику"))
        val result = TrackerReportTool(fakeClient(transport), source).execute(dateArgs("2026-12-30"), "u1")

        assertFalse(result.ok)
        assertEquals("failed", result.failure)
        assertTrue(result.message.contains("нет доступа к датчику"))
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun trackerPostUnauthorized() = runBlocking {
        val transport = FakeTransport().on("/api/v1/tracker/metrics", "{}", 401)
        val source = FakeTrackerSource(TrackerReading.Data(TrackerMetrics(date = "2026-12-30", steps = 1)))
        val result = TrackerReportTool(fakeClient(transport), source).execute(dateArgs("2026-12-30"), "u1")

        assertFailure(result, "unauthorized")
    }

    @Test
    fun trackerPostTimeout() = runBlocking {
        val transport = FakeTransport().onResult("/api/v1/tracker/metrics", TransportResult.Timeout)
        val source = FakeTrackerSource(TrackerReading.Data(TrackerMetrics(date = "2026-12-30", steps = 1)))
        val result = TrackerReportTool(fakeClient(transport), source).execute(dateArgs("2026-12-30"), "u1")

        assertFailure(result, "timeout")
    }

    @Test
    fun trackerPostNetworkError() = runBlocking {
        val transport = FakeTransport().onResult("/api/v1/tracker/metrics", TransportResult.Network("down"))
        val source = FakeTrackerSource(TrackerReading.Data(TrackerMetrics(date = "2026-12-30", steps = 1)))
        val result = TrackerReportTool(fakeClient(transport), source).execute(dateArgs("2026-12-30"), "u1")

        assertFailure(result, "network")
    }

    @Test
    fun trackerPostBadResponse() = runBlocking {
        val transport = FakeTransport().on("/api/v1/tracker/metrics", "oops")
        val source = FakeTrackerSource(TrackerReading.Data(TrackerMetrics(date = "2026-12-30", steps = 1)))
        val result = TrackerReportTool(fakeClient(transport), source).execute(dateArgs("2026-12-30"), "u1")

        assertFailure(result, "bad_response")
    }

    // --- Трекер: HTTP-порт ----------------------------------------------

    private val metricsBody = """
        {"items":[
          {"id":1,"device":"band-1","kind":"pulse","value":62,"unit":"bpm","at":"2026-12-30T12:00:00","source":"tracker"},
          {"id":2,"device":"band-1","kind":"steps","value":8421,"unit":"steps","at":"2026-12-30T09:00:00","source":"tracker"},
          {"id":3,"device":"band-1","kind":"steps","value":5000,"unit":"steps","at":"2026-12-30T12:00:00","source":"tracker"},
          {"id":4,"device":"band-1","kind":"sleep","value":7.5,"unit":"h","at":"2026-12-30T07:00:00","source":"tracker"},
          {"id":5,"device":"band-1","kind":"weight","value":70.2,"unit":"kg","at":"2026-12-30T08:00:00","source":"tracker"},
          {"id":6,"device":"band-1","kind":"calories","value":1800,"unit":"kcal","at":"2026-12-30T10:00:00","source":"tracker"},
          {"id":7,"device":"band-1","kind":"calories","value":2100,"unit":"kcal","at":"2026-12-30T13:00:00","source":"tracker"}
        ],"total":7}
    """.trimIndent()

    @Test
    fun httpTrackerPortParsesMetrics() = runBlocking {
        val transport = FakeTransport().on("/api/v1/tracker/metrics", metricsBody)
        val reading = HttpTrackerPort(fakeClient(transport)).read("2026-12-30")

        assertTrue(reading is TrackerReading.Data)
        val m = (reading as TrackerReading.Data).metrics
        assertEquals("2026-12-30", m.date)
        assertEquals(8421, m.steps)
        assertEquals(7.5, m.sleepHours!!, 0.0001)
        assertEquals(70.2, m.weightKg!!, 0.0001)
        assertEquals(62, m.pulse)
        assertEquals(2100.0, m.calories!!, 0.0001)
        assertEquals("band-1", m.device)
    }

    @Test
    fun httpTrackerPortSendsDateRangeQuery() = runBlocking {
        val transport = FakeTransport().on("/api/v1/tracker/metrics", metricsBody)
        HttpTrackerPort(fakeClient(transport)).read("2026-12-30")

        assertEquals("GET", transport.lastMethod())
        assertEquals(
            "from=2026-12-30&limit=1000&to=2026-12-30",
            transport.queryOf("/api/v1/tracker/metrics"),
        )
    }

    @Test
    fun httpTrackerPortEmptyIsEmpty() = runBlocking {
        val transport = FakeTransport().on("/api/v1/tracker/metrics", """{"items":[],"total":0}""")
        val reading = HttpTrackerPort(fakeClient(transport)).read("2026-12-30")

        assertEquals(TrackerReading.Empty, reading)
    }

    @Test
    fun httpTrackerPortUnknownKindsAreEmpty() = runBlocking {
        val transport = FakeTransport().on(
            "/api/v1/tracker/metrics",
            """{"items":[{"kind":"water","value":300,"at":"2026-12-30T10:00:00"}]}""",
        )
        val reading = HttpTrackerPort(fakeClient(transport)).read("2026-12-30")

        assertEquals(TrackerReading.Empty, reading)
    }

    @Test
    fun httpTrackerPortUnauthorizedIsFailed() = runBlocking {
        val transport = FakeTransport().on("/api/v1/tracker/metrics", "{}", 401)
        val reading = HttpTrackerPort(fakeClient(transport)).read("2026-12-30")

        assertTrue(reading is TrackerReading.Failed)
        assertTrue((reading as TrackerReading.Failed).reason.contains("токен"))
    }

    @Test
    fun httpTrackerPortBadResponseIsFailed() = runBlocking {
        val transport = FakeTransport().on("/api/v1/tracker/metrics", "not json")
        val reading = HttpTrackerPort(fakeClient(transport)).read("2026-12-30")

        assertTrue(reading is TrackerReading.Failed)
    }

    @Test
    fun httpTrackerPortTimeoutIsFailed() = runBlocking {
        val transport = FakeTransport().onResult("/api/v1/tracker/metrics", TransportResult.Timeout)
        val reading = HttpTrackerPort(fakeClient(transport)).read("2026-12-30")

        assertTrue(reading is TrackerReading.Failed)
        assertTrue((reading as TrackerReading.Failed).reason.contains("вовремя"))
    }

    // --- Статус синхронизации -------------------------------------------

    @Test
    fun syncOldFormatIsUnchanged() = runBlocking {
        val transport = FakeTransport().on(
            "/api/v1/sync/status",
            """{"notes":12,"journal":40,"last_sync":"2026-12-30T09:00","server_time":"2026-12-30T10:00"}""",
        )
        val result = SyncStatusTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertEquals(
            "Синхронизировано: заметок 12, записей журнала 40. Последняя синхронизация: 2026-12-30T09:00.",
            result.message,
        )
        assertFalse(result.message.contains("Курсор"))
        assertFalse(result.message.contains("По типам"))
    }

    @Test
    fun syncOldFormatWithoutLastSync() = runBlocking {
        val transport = FakeTransport().on("/api/v1/sync/status", """{"notes":0,"journal":0}""")
        val result = SyncStatusTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertEquals("Синхронизировано: заметок 0, записей журнала 0.", result.message)
    }

    @Test
    fun syncExtendedShowsEverything() = runBlocking {
        val body = """
            {"notes":3,"journal":5,"last_sync":"2026-12-30T09:00","server_time":"2026-12-30T10:00",
             "cursor":42,"entities":{"note":3,"journal":5,"reminder":1,"alarm":0,"task":2,"list":0,"setting":0,"event":4},
             "conflicts":2,"last_push":"2026-12-30T10:00:00","last_pull":"2026-12-30T10:05:00"}
        """.trimIndent()
        val transport = FakeTransport().on("/api/v1/sync/status", body)
        val result = SyncStatusTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.ok)
        assertTrue(result.message.startsWith("Синхронизировано: заметок 3, записей журнала 5. Последняя синхронизация: 2026-12-30T09:00."))
        assertTrue(result.message.contains("Курсор синхронизации: 42."))
        assertTrue(result.message.contains("По типам: заметок 3, записей журнала 5, напоминаний 1, задач 2, событий 4."))
        assertTrue(result.message.contains("Конфликтов: 2."))
        assertTrue(result.message.contains("Последняя отправка: 2026-12-30T10:00:00."))
        assertTrue(result.message.contains("Последнее получение: 2026-12-30T10:05:00."))
    }

    @Test
    fun syncEntitiesAllZeroShowsEmpty() = runBlocking {
        val body = """{"notes":0,"journal":0,"cursor":0,"entities":{"note":0,"task":0},"conflicts":0,"last_push":null,"last_pull":null}"""
        val transport = FakeTransport().on("/api/v1/sync/status", body)
        val result = SyncStatusTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.message.contains("Курсор синхронизации: 0."))
        assertTrue(result.message.contains("По типам сущностей: пока пусто."))
        assertTrue(result.message.contains("Конфликтов: 0."))
        assertTrue(result.message.contains("Последняя отправка: ещё не было."))
        assertTrue(result.message.contains("Последнее получение: ещё не было."))
    }

    @Test
    fun syncUnknownEntityTypeIsNotLost() = runBlocking {
        val body = """{"notes":1,"journal":0,"entities":{"note":1,"custom":7}}"""
        val transport = FakeTransport().on("/api/v1/sync/status", body)
        val result = SyncStatusTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertTrue(result.message.contains("По типам: заметок 1, custom 7."))
    }

    @Test
    fun syncCursorOnlyAddsCursor() = runBlocking {
        val body = """{"notes":1,"journal":1,"last_sync":"2026-12-30T09:00","cursor":5}"""
        val transport = FakeTransport().on("/api/v1/sync/status", body)
        val result = SyncStatusTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertEquals(
            "Синхронизировано: заметок 1, записей журнала 1. Последняя синхронизация: 2026-12-30T09:00. Курсор синхронизации: 5.",
            result.message,
        )
    }

    @Test
    fun syncUnauthorized() = runBlocking {
        val transport = FakeTransport().on("/api/v1/sync/status", "{}", 401)
        val result = SyncStatusTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "unauthorized")
    }

    @Test
    fun syncTimeout() = runBlocking {
        val transport = FakeTransport().onResult("/api/v1/sync/status", TransportResult.Timeout)
        val result = SyncStatusTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "timeout")
    }

    @Test
    fun syncNetworkError() = runBlocking {
        val transport = FakeTransport().onResult("/api/v1/sync/status", TransportResult.Network("down"))
        val result = SyncStatusTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "network")
    }

    @Test
    fun syncBadResponse() = runBlocking {
        val transport = FakeTransport().on("/api/v1/sync/status", "<html>")
        val result = SyncStatusTool(fakeClient(transport)).execute(Args.EMPTY, "u1")

        assertFailure(result, "bad_response")
    }

    @Test
    fun syncSpecIsLevelZeroOnline() {
        val tool = SyncStatusTool(fakeClient(FakeTransport()))
        assertEquals("sync.status", tool.spec.id)
        assertEquals(0, tool.spec.level(Args.EMPTY, DeviceState(locked = true)))
        assertFalse(tool.spec.offline)
    }
}
