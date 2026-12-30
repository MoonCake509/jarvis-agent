package net.jarvis.agent.sync

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.server.ServerFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class SyncModelTest {

    // --- типы ---

    @Test
    fun entityTypeWireNamesMatchContract() = runBlocking {
        assertEquals("note", SyncEntityType.NOTE.wire)
        assertEquals("journal", SyncEntityType.JOURNAL.wire)
        assertEquals("reminder", SyncEntityType.REMINDER.wire)
        assertEquals("alarm", SyncEntityType.ALARM.wire)
        assertEquals("task", SyncEntityType.TASK.wire)
        assertEquals("list", SyncEntityType.LIST.wire)
        assertEquals(6, SyncEntityType.values().size)
        assertEquals(SyncEntityType.values().toSet(), SyncEntityType.SYNCED)
    }

    @Test
    fun entityTypeFromWireIsCaseInsensitiveAndRejectsForeignTypes() = runBlocking {
        assertEquals(SyncEntityType.NOTE, SyncEntityType.fromWire(" Note "))
        assertEquals(SyncEntityType.LIST, SyncEntityType.fromWire("LIST"))
        assertNull(SyncEntityType.fromWire("setting"))
        assertNull(SyncEntityType.fromWire("event"))
        assertNull(SyncEntityType.fromWire(""))
        assertNull(SyncEntityType.fromWire(null))
    }

    @Test
    fun pushStatusFromWire() = runBlocking {
        assertEquals(PushStatus.APPLIED, PushStatus.fromWire("applied"))
        assertEquals(PushStatus.UNCHANGED, PushStatus.fromWire("unchanged"))
        assertEquals(PushStatus.STALE, PushStatus.fromWire("stale"))
        assertNull(PushStatus.fromWire("done"))
    }

    // --- время ---

    @Test
    fun syncTimeFormatIsNaiveLocalSeconds() = runBlocking {
        val millis = LocalDateTime.of(2026, 12, 30, 10, 15, 42).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals("2026-12-30T10:15:42", SyncTime.format(millis))
        assertFalse(SyncTime.format(millis).contains("Z"))
    }

    @Test
    fun syncTimeRoundTripDropsMilliseconds() = runBlocking {
        val millis = LocalDateTime.of(2026, 12, 30, 10, 15, 42, 500_000_000)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val formatted = SyncTime.format(millis)
        val parsed = SyncTime.parse(formatted)
        assertEquals("2026-12-30T10:15:42", formatted)
        assertEquals(millis - 500, parsed)
    }

    @Test
    fun syncTimeParsesZuluWithFraction() = runBlocking {
        assertEquals(Instant.parse("2026-12-30T10:00:00.250Z").toEpochMilli(), SyncTime.parse("2026-12-30T10:00:00.250Z"))
        assertEquals(Instant.parse("2026-12-30T10:00:00Z").toEpochMilli(), SyncTime.parse("2026-12-30T10:00:00z"))
    }

    @Test
    fun syncTimeParsesOffset() = runBlocking {
        assertEquals(Instant.parse("2026-12-30T07:00:00Z").toEpochMilli(), SyncTime.parse("2026-12-30T10:00:00+03:00"))
    }

    @Test
    fun syncTimeParsesDateOnlyAsLocalMidnight() = runBlocking {
        val expected = LocalDate.of(2026, 12, 30).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(expected, SyncTime.parse("2026-12-30"))
    }

    @Test
    fun syncTimeParsesNaiveAndShortMinutes() = runBlocking {
        val expected = LocalDateTime.of(2026, 12, 30, 10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(expected, SyncTime.parse("2026-12-30T10:00:00"))
        assertEquals(expected, SyncTime.parse("2026-12-30T10:00"))
    }

    @Test
    fun syncTimeRejectsGarbage() = runBlocking {
        assertNull(SyncTime.parseOrNull(null))
        assertNull(SyncTime.parseOrNull("  "))
        assertNull(SyncTime.parseOrNull("not-a-date"))
        assertNull(SyncTime.parseOrNull("2026-13-40T99:00:00"))
        var thrown = false
        try {
            SyncTime.parse("мусор")
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue(thrown)
    }

    // --- LWW ---

    @Test
    fun lwwNewerIncomingWins() = runBlocking {
        assertEquals(LwwDecision.APPLY_SERVER, SyncLww.decide(localMillis = 1000, localDirty = true, incomingMillis = 2000))
    }

    @Test
    fun lwwOlderIncomingLoses() = runBlocking {
        assertEquals(LwwDecision.KEEP_LOCAL, SyncLww.decide(localMillis = 2000, localDirty = false, incomingMillis = 1000))
    }

    @Test
    fun lwwEqualTimeDirtyLocalWins() = runBlocking {
        assertEquals(LwwDecision.KEEP_LOCAL, SyncLww.decide(localMillis = 1000, localDirty = true, incomingMillis = 1000))
    }

    @Test
    fun lwwEqualTimeCleanLocalAcceptsServer() = runBlocking {
        assertEquals(LwwDecision.APPLY_SERVER, SyncLww.decide(localMillis = 1000, localDirty = false, incomingMillis = 1000))
    }

    // --- состояние и результат ---

    @Test
    fun inMemoryStateStoreKeepsValues() = runBlocking {
        val store = InMemorySyncStateStore()
        assertTrue(store.enabled())
        assertNull(store.cursor())
        assertNull(store.lastPushMillis())
        assertNull(store.lastPullMillis())
        store.setEnabled(false)
        assertFalse(store.enabled())
        store.setCursor("12")
        assertEquals("12", store.cursor())
        store.setLastPushMillis(7L)
        store.setLastPullMillis(8L)
        assertEquals(7L, store.lastPushMillis())
        assertEquals(8L, store.lastPullMillis())
        store.setCursor(null)
        assertNull(store.cursor())
    }

    @Test
    fun remoteResultHelpers() = runBlocking {
        val ok: SyncRemoteResult<Int> = SyncRemoteResult.Ok(5)
        assertTrue(ok.ok)
        assertEquals(5, ok.valueOrNull())
        assertNull(ok.failureOrNull())
        val failed: SyncRemoteResult<Int> = SyncRemoteResult.Failed(ServerFailure.Timeout)
        assertFalse(failed.ok)
        assertNull(failed.valueOrNull())
        assertEquals(ServerFailure.Timeout, failed.failureOrNull())
    }

    @Test
    fun reportOkDependsOnDisabledAndFailure() = runBlocking {
        assertTrue(SyncReport().ok)
        assertFalse(SyncReport(disabled = true).ok)
        assertFalse(SyncReport(failure = ServerFailure.Timeout).ok)
        assertFalse(SyncReport(disabled = true, failure = ServerFailure.Timeout).ok)
    }

    @Test
    fun defaultDeviceIdIsNotBlank() = runBlocking {
        assertTrue(SyncDevice.DEFAULT_ID.isNotBlank())
        assertFalse(SyncDevice.DEFAULT_ID.contains(":"))
    }
}
