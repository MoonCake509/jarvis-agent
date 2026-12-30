package net.jarvis.agent

import net.jarvis.agent.bridge.AppSyncStateStore
import net.jarvis.agent.bridge.InMemorySyncPrefs
import net.jarvis.agent.settings.AppSettings
import net.jarvis.agent.settings.InMemorySettingsStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Состояние синхронизации на устройстве: включение, курсор, время обмена, статус. */
class AppSyncStateStoreTest {

    private val settings = InMemorySettingsStore()
    private val prefs = InMemorySyncPrefs()
    private val store = AppSyncStateStore(settings, prefs)

    @Test
    fun disabledByDefault() {
        assertFalse(runBlocking { store.enabled() })
    }

    @Test
    fun enabledFollowsSettings() {
        settings.save(AppSettings(syncEnabled = true))

        assertTrue(runBlocking { store.enabled() })
    }

    @Test
    fun setEnabledWritesSettings() {
        runBlocking { store.setEnabled(true) }

        assertTrue(settings.load().syncEnabled)
        assertTrue(runBlocking { store.enabled() })
    }

    @Test
    fun cursorIsEmptyUntilFirstExchange() {
        assertNull(runBlocking { store.cursor() })
    }

    @Test
    fun cursorRoundTrip() {
        runBlocking { store.setCursor("42") }

        assertEquals("42", runBlocking { store.cursor() })
    }

    @Test
    fun lastExchangeIsEmptyUntilFirstExchange() {
        assertNull(runBlocking { store.lastPushMillis() })
        assertNull(runBlocking { store.lastPullMillis() })
    }

    @Test
    fun lastExchangeRoundTrip() {
        runBlocking {
            store.setLastPushMillis(1_700_000_000_000L)
            store.setLastPullMillis(1_700_000_060_000L)
        }

        assertEquals(1_700_000_000_000L, runBlocking { store.lastPushMillis() })
        assertEquals(1_700_000_060_000L, runBlocking { store.lastPullMillis() })
    }

    @Test
    fun appliedIntervalRoundTrip() {
        assertNull(store.appliedIntervalMinutes())

        store.setAppliedIntervalMinutes(45)
        assertEquals(45, store.appliedIntervalMinutes())

        store.setAppliedIntervalMinutes(null)
        assertNull(store.appliedIntervalMinutes())
    }

    @Test
    fun deviceIdIsStable() {
        val first = store.deviceId()

        assertNotNull(first)
        assertTrue(first.startsWith("android-"))
        assertEquals(first, store.deviceId())
    }

    @Test
    fun deviceIdSurvivesNewStoreOnSamePrefs() {
        val first = store.deviceId()
        val second = AppSyncStateStore(settings, prefs).deviceId()

        assertEquals(first, second)
    }

    @Test
    fun summaryWhenDisabled() {
        assertEquals("Синхронизация выключена.", store.summary())
    }

    @Test
    fun summaryWhenEnabledWithoutExchange() {
        settings.save(AppSettings(syncEnabled = true))

        assertEquals("Синхронизация включена. Обмена ещё не было.", store.summary())
    }

    @Test
    fun summaryAfterExchange() {
        settings.save(AppSettings(syncEnabled = true))
        runBlocking {
            store.setLastPushMillis(1_700_000_000_000L)
            store.setLastPullMillis(1_700_000_060_000L)
        }

        val summary = store.summary()

        assertTrue(summary.startsWith("Последний обмен: отправлено "))
        assertTrue(summary.contains("принято "))
    }

    @Test
    fun summaryAfterOnlyPush() {
        settings.save(AppSettings(syncEnabled = true))
        runBlocking { store.setLastPushMillis(1_700_000_000_000L) }

        assertTrue(store.summary().contains("принято ещё не было"))
    }
}
