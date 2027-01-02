package net.jarvis.agent

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.AgentReply
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ConfirmationAnswer
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.Gate
import net.jarvis.agent.core.GateDecision
import net.jarvis.agent.core.Intent
import net.jarvis.agent.core.JarvisLog
import net.jarvis.agent.core.LogLevel
import net.jarvis.agent.log.LogcatSink
import net.jarvis.agent.settings.InMemorySettingsStore
import net.jarvis.agent.settings.SettingsController
import net.jarvis.agent.tools.local.ExportBuilder
import net.jarvis.agent.tools.local.FileExportSink
import net.jarvis.agent.tools.system.NotificationItem
import net.jarvis.agent.tools.system.SystemToggle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Сквозные сценарии этапа 1б в приложении: фраза → разбор → гейт → инструмент →
 * проверка → журнал. Системные порты — двойники, ядро и разбор настоящие.
 */
class Stage1bAppTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val stage1bIds = listOf(
        "task.add", "task.done", "task.list", "task.reschedule", "task.delete",
        "list.add", "list.show", "list.clear", "list.create", "list.remove",
        "note.list", "note.append", "note.restore", "note.search",
        "reminder.snooze", "data.export",
        "bluetooth.set", "airplane.set", "hotspot.set", "nfc.set", "location.set",
        "battery_saver.set", "dark_theme.set", "dnd.set",
        "memory.status", "device.version", "permissions.show",
        "settings.open", "app.open",
        "contact.show", "contact.add", "contact.delete", "notification.read",
        "media.play", "media.pause", "media.next", "media.previous", "media.now_playing",
        "camera.photo", "photos.last",
        "location.where", "nav.route_home", "weather.current", "time.city",
        "calendar.query", "calendar.add", "calendar.move", "calendar.cancel",
        "screen.describe", "screen.read_text", "screen.lock", "screen.chat_screenshot",
        "screen.record_start", "screen.record_stop", "app.close", "app.previous",
        "calc.eval",
        "agent.plan", "agent.why", "agent.repeat", "agent.tts_volume",
        "agent.stop_listening", "agent.capabilities",
    )

    @Test
    fun registryHasEveryStage1bTool() {
        val harness = Harness()
        val ids = harness.registry.ids()

        val missing = stage1bIds.filter { !ids.contains(it) }

        assertEquals("нет инструментов: " + missing, emptyList<String>(), missing)
        assertTrue(harness.registry.size() >= stage1bIds.size + 20)
    }

    @Test
    fun capabilitiesCountRealTools() {
        val harness = Harness()

        val reply = harness.say("Что ты умеешь")

        assertTrue(reply is AgentReply.Done)
        val announced = harness.registry.all().count { it.spec.announced }
        assertTrue((reply as AgentReply.Done).message.contains("Умею " + announced + " команд"))
        assertTrue(announced < harness.registry.size())
    }

    @Test
    fun capabilitiesByCategory() {
        val harness = Harness()

        val reply = harness.say("Что ты умеешь в разделе устройство")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("Раздел «устройство»"))
    }

    @Test
    fun removeAlarmAsksYesThenDeletes() {
        val harness = Harness()
        harness.say("Поставь будильник на 8:25")

        val ask = harness.say("Удали будильник на 8:25")
        assertTrue(ask is AgentReply.AskConfirmation)
        assertEquals(3, (ask as AgentReply.AskConfirmation).level)

        val done = harness.answer(ConfirmationAnswer.YES)
        assertTrue(done is AgentReply.Done)
        assertTrue(runBlocking { harness.store.alarms() }.isEmpty())
    }

    @Test
    fun exportAsksConfirmationThenWritesFile() {
        val dir = folder.newFolder("export")
        val harness = Harness(exportSink = FileExportSink(dir))

        val ask = harness.say("Экспортируй мои данные")
        assertTrue(ask is AgentReply.AskConfirmation)
        assertEquals(3, (ask as AgentReply.AskConfirmation).level)

        val done = harness.answer(ConfirmationAnswer.YES)

        assertTrue(done is AgentReply.Done)
        assertTrue((done as AgentReply.Done).message.startsWith("Экспорт готов"))
        val files = dir.listFiles()?.toList().orEmpty()
        assertEquals(1, files.size)
        val counts = ExportBuilder.counts(files.single().readBytes())
        assertNotNull(counts)
        assertTrue(ExportBuilder.total(counts!!) > 0L)
    }

    @Test
    fun exportCancelledByNoWritesNothing() {
        val dir = folder.newFolder("export-cancel")
        val harness = Harness(exportSink = FileExportSink(dir))

        harness.say("Экспортируй мои данные")
        val reply = harness.answer(ConfirmationAnswer.NO)

        assertTrue(reply is AgentReply.Cancelled)
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test
    fun chatScreenshotWithUnreadAsksConfirmation() {
        val harness = Harness()
        harness.unread.count = 1

        val reply = harness.say("Сделай скриншот переписки с мамой")

        assertTrue(reply is AgentReply.AskConfirmation)
        assertEquals(3, (reply as AgentReply.AskConfirmation).level)
        assertEquals("мама", harness.unread.asked)
    }

    @Test
    fun chatScreenshotWithoutUnreadDoesNotAsk() {
        val harness = Harness()
        harness.unread.count = 0

        val reply = harness.say("Сделай скриншот переписки с мамой")

        assertFalse(reply is AgentReply.AskConfirmation)
    }

    @Test
    fun calculatorAnswersThroughVoice() {
        val reply = Harness().say("Посчитай 15 процентов от 4200")

        assertTrue(reply is AgentReply.Done)
        assertEquals("Получается 630.", (reply as AgentReply.Done).message)
    }

    @Test
    fun bluetoothToggleGoesThroughPort() {
        val harness = Harness()

        val reply = harness.say("Включи Bluetooth")

        assertTrue(reply is AgentReply.Done)
        assertEquals(listOf(SystemToggle.BLUETOOTH to true), harness.toggles.applied)
    }

    @Test
    fun taskAddThenList() {
        val harness = Harness()
        assertTrue(harness.say("Добавь задачу купить хлеб") is AgentReply.Done)

        val list = harness.say("Покажи задачи")

        assertTrue(list is AgentReply.Done)
        assertTrue((list as AgentReply.Done).message.contains("купить хлеб"))
    }

    @Test
    fun listAddThenShow() {
        val harness = Harness()
        assertTrue(harness.say("Добавь в список покупок молоко") is AgentReply.Done)

        val show = harness.say("Покажи список покупок")

        assertTrue(show is AgentReply.Done)
        assertTrue((show as AgentReply.Done).message.contains("молоко"))
    }

    @Test
    fun screenLockIsVerifiedByState() {
        val harness = Harness()

        val reply = harness.say("Заблокируй экран")

        assertTrue(reply is AgentReply.Done)
        assertEquals(1, harness.screenLocker.locks)
        assertEquals(true, harness.screenLocker.locked)
    }

    @Test
    fun screenDescribeReadsContent() {
        val harness = Harness()

        val reply = harness.say("Что сейчас на экране")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("Telegram"))
        assertEquals(1, harness.screenReader.reads)
    }

    @Test
    fun closeAppRemovesItFromScreen() {
        val harness = Harness()

        val reply = harness.say("Закрой приложение Телеграм")

        assertTrue(reply is AgentReply.Done)
        assertEquals(1, harness.screenApps.closes)
        assertEquals("Домой", harness.screenApps.current)
    }

    @Test
    fun previousAppSwitches() {
        val harness = Harness()

        val reply = harness.say("Переключись на предыдущее приложение")

        assertTrue(reply is AgentReply.Done)
        assertEquals(1, harness.screenApps.previouses)
        assertEquals("Почта", harness.screenApps.current)
    }

    @Test
    fun notificationsAreReadFromMemory() {
        val harness = Harness()
        harness.notifications.items = listOf(
            NotificationItem("k1", "org.telegram.messenger", "Мама", "Привет!", harness.clock.nowMillis()),
        )

        val reply = harness.say("Прочитай последние сообщения")

        assertTrue(reply is AgentReply.Done)
        assertTrue((reply as AgentReply.Done).message.contains("Мама"))
    }

    @Test
    fun weatherAndWorldClockAnswer() {
        val harness = Harness()

        val weather = harness.say("Какая погода")
        val time = harness.say("Сколько сейчас времени в Лондоне")

        assertTrue(weather is AgentReply.Done)
        assertTrue(time is AgentReply.Done)
    }

    @Test
    fun voiceCommandsUseHub() {
        val harness = Harness()

        val louder = harness.say("Громче")
        val repeat = harness.say("Повтори")
        val idle = harness.say("Перестань слушать")

        assertTrue(louder is AgentReply.Done)
        assertEquals(60, harness.ttsVolume)
        assertTrue(repeat is AgentReply.Done)
        assertEquals("Фонарик включён.", (repeat as AgentReply.Done).message)
        assertTrue(idle is AgentReply.Done)
        assertEquals("Я и так не слушаю.", (idle as AgentReply.Done).message)
        assertEquals(0, harness.stopCalls)

        harness.listening = true
        val stop = harness.say("Перестань слушать")

        assertTrue(stop is AgentReply.Done)
        assertEquals("Больше не слушаю.", (stop as AgentReply.Done).message)
        assertEquals(1, harness.stopCalls)
        assertFalse(harness.listening)
    }

    @Test
    fun agentExplainsLastDecision() {
        val harness = Harness()
        harness.say("Включи фонарик")

        val why = harness.say("Почему ты так решил")

        assertTrue(why is AgentReply.Done)
        assertTrue((why as AgentReply.Done).message.contains("Включи фонарик"))
    }

    @Test
    fun pendingPlanIsVisibleToTool() = runBlocking {
        val harness = Harness()
        harness.say("Экспортируй мои данные")

        val result = harness.registry.byId("agent.plan")!!.execute(Args.EMPTY, "u-plan")

        assertTrue(result.ok)
        assertTrue(result.message.contains("выгрузить"))
    }

    @Test
    fun strictModeFromSettingsChangesGate() = runBlocking {
        val harness = Harness()
        val settings = SettingsController(
            InMemorySettingsStore(),
            FakeVoiceSettings(),
            harness.gateConfig,
            harness.registry,
        )
        val gate = Gate(harness.registry, harness.gateConfig)
        val intent = Intent("screen.lock", Args.EMPTY, 1.0, "u1")

        assertTrue(gate.decide(intent, DeviceState()) is GateDecision.Act)

        settings.setStrict(true)

        assertTrue(gate.decide(intent, DeviceState()) is GateDecision.Confirm)
        assertTrue(harness.say("Заблокируй экран") is AgentReply.AskConfirmation)
    }

    @Test
    fun logcatSinkFormatsRecords() {
        assertEquals(android.util.Log.DEBUG, LogcatSink.priorityOf(LogLevel.DEBUG))
        assertEquals(android.util.Log.INFO, LogcatSink.priorityOf(LogLevel.INFO))
        assertEquals(android.util.Log.WARN, LogcatSink.priorityOf(LogLevel.WARN))
        assertEquals(android.util.Log.ERROR, LogcatSink.priorityOf(LogLevel.ERROR))
        assertEquals("запись", LogcatSink.format("запись", null))
        // Блок 21 (H1): текст исключения в logcat не уходит, остаётся только класс.
        assertEquals(
            "ошибка (IllegalStateException)",
            LogcatSink.format("ошибка", IllegalStateException("сбой")),
        )
    }

    @Test
    fun jarvisLogWritesThroughSink() {
        val previous = JarvisLog.sink
        try {
            JarvisLog.sink = LogcatSink()
            JarvisLog.d("тест", "отладка")
            JarvisLog.i("тест", "запись")
            JarvisLog.w("тест", "предупреждение")
            JarvisLog.e("тест", "ошибка", IllegalStateException("сбой"))
        } finally {
            JarvisLog.sink = previous
        }
    }
}
