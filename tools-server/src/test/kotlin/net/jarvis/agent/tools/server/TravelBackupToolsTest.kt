package net.jarvis.agent.tools.server

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.core.ToolCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TravelBackupToolsTest {

    private val clock = FixedClock(1_767_225_600_000L)

    private val flights = """
        {"items":[{"id":1,"flight":"SU-1234","from":"Москва","to":"Сочи","departure":"2027-01-10T08:00","arrival":"2027-01-10T11:30","terminal":"B","status":"scheduled"}]}
    """.trimIndent()

    private fun args(vararg pairs: Pair<String, ArgValue>) = Args.of(*pairs)

    @Test
    fun flightsEmptyIsHonest() = runBlocking {
        val transport = FakeTransport().on("/api/v1/travel/flights", """{"items":[]}""")
        val result = TravelFlightsTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("Расписание не загружено"))
    }

    @Test
    fun flightsList() = runBlocking {
        val transport = FakeTransport().on("/api/v1/travel/flights", flights)
        val result = TravelFlightsTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("SU-1234"))
        assertTrue(result.message.contains("Сочи"))
    }

    @Test
    fun departureOfNearestFlight() = runBlocking {
        val transport = FakeTransport().on("/api/v1/travel/flights", flights)
        val result = TravelDepartureTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("2027-01-10T08:00"))
    }

    @Test
    fun departureWithoutFlights() = runBlocking {
        val transport = FakeTransport().on("/api/v1/travel/flights", """{"items":[]}""")
        val result = TravelDepartureTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.message.contains("Расписание не загружено"))
    }

    @Test
    fun bookHotelRefusesHonestly() = runBlocking {
        val result = TravelBookHotelTool().execute(args("city" to ArgValue.Text("Сочи")), "u1")
        assertFalse(result.ok)
        assertEquals("not_implemented", result.failure)
        assertTrue(result.message.contains("не подключено"))
    }

    @Test
    fun buyTicketRefusesHonestly() = runBlocking {
        val result = TravelBuyTicketTool().execute(Args.EMPTY, "u1")
        assertFalse(result.ok)
        assertEquals("not_implemented", result.failure)
        assertTrue(result.message.contains("оплату делает владелец"))
    }

    @Test
    fun bookingToolsAreLevelThree() {
        val device = DeviceState()
        assertEquals(3, TravelBookHotelTool().spec.level(Args.EMPTY, device))
        assertEquals(3, TravelBuyTicketTool().spec.level(Args.EMPTY, device))
        assertEquals(ToolCategory.TRAVEL, TravelBookHotelTool().spec.category)
    }

    @Test
    fun packingList() = runBlocking {
        val body = """{"destination":"Сочи","days":3,"items":[{"name":"паспорт","qty":1,"note":""},{"name":"футболки","qty":3,"note":""}]}"""
        val transport = FakeTransport().on("/api/v1/travel/packing", body)
        val result = TravelPackingTool(fakeClient(transport))
            .execute(args("destination" to ArgValue.Text("Сочи"), "days" to ArgValue.Number(3L)), "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("паспорт"))
        assertTrue(result.message.contains("футболки"))
    }

    @Test
    fun packingWithoutDestination() = runBlocking {
        val transport = FakeTransport().on("/api/v1/travel/packing", """{"items":[{"name":"паспорт","qty":1}]}""")
        val result = TravelPackingTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(transport.lastBody()!!.contains("поездка"))
    }

    @Test
    fun remindDepartureCreatesReminder() = runBlocking {
        val transport = FakeTransport().on("/api/v1/travel/flights", flights)
        val reminders = FakeReminderPort()
        val result = TravelRemindDepartureTool(fakeClient(transport), reminders, clock).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertEquals(1, reminders.created.size)
        assertTrue(reminders.created[0].second.contains("SU-1234"))
    }

    @Test
    fun remindDepartureWithoutFlights() = runBlocking {
        val transport = FakeTransport().on("/api/v1/travel/flights", """{"items":[]}""")
        val reminders = FakeReminderPort()
        val result = TravelRemindDepartureTool(fakeClient(transport), reminders, clock).execute(Args.EMPTY, "u1")
        assertFalse(result.ok)
        assertEquals("no_flights", result.failure)
        assertTrue(reminders.created.isEmpty())
    }

    @Test
    fun backupExportSpeaksSize() = runBlocking {
        val transport = FakeTransport()
            .on("/api/v1/backup/export", """{"id":1,"created_at":"2026-12-30T10:00","size":204800,"sha256":"abcdef0123456789abcdef","files":12}""")
        val result = BackupExportTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("12"))
        assertEquals("abcdef0123456789abcdef", result.data["sha256"])
    }

    @Test
    fun backupExportReportsServerError() = runBlocking {
        val transport = FakeTransport().on("/api/v1/backup/export", "{}", 500)
        val result = BackupExportTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertFalse(result.ok)
        assertTrue(result.failure!!.startsWith("server:"))
    }

    @Test
    fun syncStatusSpeaksCounts() = runBlocking {
        val transport = FakeTransport()
            .on("/api/v1/sync/status", """{"notes":12,"journal":40,"last_sync":"2026-12-30T09:00","server_time":"2026-12-30T10:00"}""")
        val result = SyncStatusTool(fakeClient(transport)).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("12"))
        assertTrue(result.message.contains("40"))
    }

    @Test
    fun syncNotesUploadsItems() = runBlocking {
        val transport = FakeTransport().on("/api/v1/sync/notes", """{"accepted":2,"updated":0,"ids":["1","2"]}""")
        val source = FakeNoteSource(
            listOf(
                SyncItem("1", "note", "Купить хлеб", "2026-12-29T10:00", "2026-12-29T10:00"),
                SyncItem("2", "journal", "Сколько шагов сегодня", "2026-12-30T09:00", "2026-12-30T09:00"),
            ),
        )
        val result = SyncNotesTool(fakeClient(transport), source).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(transport.lastBody()!!.contains("Купить хлеб"))
        assertTrue(result.message.contains("2"))
    }

    @Test
    fun syncNotesWithoutItems() = runBlocking {
        val transport = FakeTransport()
        val result = SyncNotesTool(fakeClient(transport), FakeNoteSource(emptyList())).execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        assertTrue(result.message.contains("нечего"))
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun backupAndSyncLevels() {
        val client = fakeClient(FakeTransport())
        val device = DeviceState()
        assertEquals(1, BackupExportTool(client).spec.level(Args.EMPTY, device))
        assertEquals(0, SyncStatusTool(client).spec.level(Args.EMPTY, device))
        assertEquals(1, SyncNotesTool(client, FakeNoteSource(emptyList())).spec.level(Args.EMPTY, device))
        assertEquals(ToolCategory.SECURITY, BackupExportTool(client).spec.category)
    }

    @Test
    fun travelDescribeMentionsCity() {
        val description = TravelBookHotelTool().describe(args("city" to ArgValue.Text("Сочи")))
        assertTrue(description.contains("Сочи"))
    }
}