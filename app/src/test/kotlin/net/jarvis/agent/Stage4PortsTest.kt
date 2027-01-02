package net.jarvis.agent

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.bridge.AppNoteSource
import net.jarvis.agent.bridge.AppReminderPort
import net.jarvis.agent.bridge.AppServerSettings
import net.jarvis.agent.bridge.ScreenHub
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.core.InMemoryJournal
import net.jarvis.agent.core.JournalEntry
import net.jarvis.agent.di.Stage4Ports
import net.jarvis.agent.di.registerStage4
import net.jarvis.agent.settings.InMemorySettingsStore
import net.jarvis.agent.settings.InMemoryTokenStore
import net.jarvis.agent.settings.SettingsController
import net.jarvis.agent.tools.local.InMemoryLocalStore
import net.jarvis.agent.tools.local.Note
import net.jarvis.agent.tools.server.ScreenOpener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Порты этапа 4 на телефоне: напоминания, заметки, настройки сервера, экраны. */
class Stage4PortsTest {

    @Test
    fun noteSourceCollectsNotesAndJournal() = runBlocking {
        val store = InMemoryLocalStore()
        val journal = InMemoryJournal()
        val now = 1_767_225_600_000L
        store.addNote(Note(text = "купить хлеб", createdAtMillis = now))
        journal.record(
            JournalEntry(
                timestampMillis = now,
                utteranceId = "u1",
                phrase = "Сколько шагов сегодня",
                parse = "health.steps",
                confidence = 1.0,
                level = 0,
                decision = "выполнено",
                result = "8 421 шаг.",
            ),
        )

        val items = AppNoteSource(store, journal).items()

        assertEquals(2, items.size)
        val note = items.first { it.kind == "note" }
        assertEquals("note-1", note.clientId)
        assertEquals("купить хлеб", note.text)
        assertTrue(note.createdAt.startsWith("2026-01-01"))
        val entry = items.first { it.kind == "journal" }
        assertEquals("journal-1", entry.clientId)
        // Блок 21 (H1): текста фразы и результата в журнальной записи нет.
        assertFalse(entry.text.contains("Сколько шагов сегодня"))
        assertFalse(entry.text.contains("8 421"))
        assertTrue(entry.text.contains("health.steps"))
    }

    @Test
    fun reminderPortStoresAndSchedules() = runBlocking {
        val store = InMemoryLocalStore()
        val scheduler = RecordingScheduler()

        val created = AppReminderPort(store, scheduler, FixedClock(1_000L)).create(2_000L, "оплатить интернет")

        assertTrue(created)
        val reminders = store.reminders()
        assertEquals(1, reminders.size)
        assertEquals(2_000L, reminders.first().triggerAtMillis)
        assertEquals("оплатить интернет", reminders.first().text)
        assertEquals(1_000L, reminders.first().createdAtMillis)
        assertEquals(1, scheduler.reminders.size)
    }

    @Test
    fun serverSettingsNeedAddressAndToken() {
        val store = InMemorySettingsStore()
        val tokens = InMemoryTokenStore()
        val settings = AppServerSettings(store, tokens)

        assertNull(settings.endpoint())

        store.save(store.load().copy(serverBaseUrl = "https://jarvis.example.com"))
        assertNull(settings.endpoint())

        tokens.save("secret")
        val endpoint = settings.endpoint()
        assertNotNull(endpoint)
        assertEquals("https://jarvis.example.com", endpoint!!.baseUrl)
        assertEquals("secret", endpoint.token)

        // Блок 20: приватный IP по http:// платформа не пропускает — адрес не используется.
        store.save(store.load().copy(serverBaseUrl = "http://192.168.1.10:8150"))
        assertNull(settings.endpoint())
    }

    @Test
    fun screenHubOpensAndCloses() {
        val hub = ScreenHub()

        assertNull(hub.screen.value)
        hub.open(ScreenOpener.HEALTH)
        assertEquals(ScreenOpener.HEALTH, hub.screen.value)
        hub.close()
        assertNull(hub.screen.value)
    }

    @Test
    fun settingsControllerStoresServerAndStatement() {
        val harness = Harness()
        val store = InMemorySettingsStore()
        val serverTokens = InMemoryTokenStore()
        val controller = SettingsController(store, FakeVoiceSettings(), harness.gateConfig, harness.registry, null, serverTokens)

        assertFalse(controller.state().serverConfigured)

        controller.saveServer("  https://jarvis.example.com  ", "  token-1  ")
        controller.setStatementUri("content://statement")

        val state = controller.state()
        assertEquals("https://jarvis.example.com", state.serverBaseUrl)
        assertTrue(state.serverTokenSaved)
        assertTrue(state.serverConfigured)
        assertEquals("content://statement", state.statementUri)
        assertEquals("token-1", serverTokens.token())
        assertEquals("content://statement", controller.statementUri())
    }

    @Test
    fun emptyTokenKeepsSavedOne() {
        val harness = Harness()
        val store = InMemorySettingsStore()
        val serverTokens = InMemoryTokenStore()
        val controller = SettingsController(store, FakeVoiceSettings(), harness.gateConfig, harness.registry, null, serverTokens)

        controller.saveServer("https://a.example.com", "token-1")
        controller.saveServer("https://b.example.com", "")

        assertEquals("token-1", serverTokens.token())
        assertEquals("https://b.example.com", controller.state().serverBaseUrl)
    }

    @Test
    fun registerStage4AddsCommandsWithLevels() {
        val harness = Harness()
        registerStage4(
            harness.registry,
            Stage4Ports(
                client = fakeServerClient(FakeServerTransport()),
                reminders = AppReminderPort(harness.store, harness.scheduler, harness.clock),
                statements = FakeStatementSource(),
                notes = AppNoteSource(harness.store, harness.journal),
                attachments = FakeAttachmentSink(),
                screens = ScreenHub(),
                clock = harness.clock,
            ),
        )

        val ids = harness.registry.all().map { it.spec.id }
        assertTrue(
            ids.containsAll(
                listOf(
                    "finance.show",
                    "finance.spent",
                    "health.steps",
                    "health.add_entry",
                    "mail.send",
                    "docs.send_telegram",
                    "travel.flights",
                    "travel.book_hotel",
                    "backup.export",
                    "sync.notes",
                ),
            ),
        )
        val device = DeviceState()
        val read = harness.registry.byId("finance.show")!!
        assertFalse(read.spec.offline)
        assertEquals(0, read.spec.level(Args.EMPTY, device))
        assertEquals(1, harness.registry.byId("finance.add_expense")!!.spec.level(Args.EMPTY, device))
        assertEquals(3, harness.registry.byId("mail.send")!!.spec.level(Args.EMPTY, device))
    }
}
