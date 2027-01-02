package net.jarvis.agent

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.AgentReply
import net.jarvis.agent.core.AskReason
import net.jarvis.agent.core.ConfirmMode
import net.jarvis.agent.core.ConfirmationAnswer
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.RefuseReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Пятнадцать сценариев этапа 1а целиком: фраза → разбор → гейт →
 * исполнитель → проверка → журнал → ответ.
 */
class ScenariosTest {

    private val harness = Harness()

    @Test
    fun scenario01AlarmAt825() {
        runBlocking {
            val reply = harness.say("Поставь будильник на 8:25")

            assertTrue(reply is AgentReply.Done)
            assertEquals(1, (reply as AgentReply.Done).level)
            assertEquals(1, harness.store.alarms().size)
            val alarm = harness.store.alarms().single()
            assertEquals(8, alarm.hour)
            assertEquals(25, alarm.minute)
            assertTrue(alarm.enabled)
            assertEquals(1, harness.scheduler.alarms.size)
            assertEquals("выполнено", harness.journal.recent(1).single().decision)
        }
    }

    @Test
    fun scenario02ShowAlarms() {
        runBlocking {
            harness.say("Поставь будильник на 8:25")

            val reply = harness.say("Покажи мои будильники")

            assertTrue(reply is AgentReply.Done)
            assertEquals(0, (reply as AgentReply.Done).level)
            assertTrue(reply.message.contains("Будильники:"))
            assertTrue(reply.message.contains("8:25"))
        }
    }

    @Test
    fun scenario03DisableAlarmForTomorrow() {
        runBlocking {
            harness.say("Поставь будильник на 8:25 по будням")

            val reply = harness.say("Отключи будильник на завтра")

            assertTrue(reply is AgentReply.Done)
            assertEquals(1, (reply as AgentReply.Done).level)
            val alarm = harness.store.alarms().single()
            assertTrue(!alarm.enabled || alarm.skipEpochDay != null)
            assertEquals(1, harness.scheduler.cancelledAlarms.size)
        }
    }

    @Test
    fun scenario04TimerFor15Minutes() {
        runBlocking {
            val reply = harness.say("Таймер на 15 минут")

            assertTrue(reply is AgentReply.Done)
            val timer = harness.store.timers().single()
            assertEquals(15 * 60_000L, timer.durationMillis)
            assertTrue(timer.active)
            assertEquals(1, harness.scheduler.timers.size)
        }
    }

    @Test
    fun scenario05CancelTimer() {
        runBlocking {
            harness.say("Таймер на 15 минут")

            val reply = harness.say("Отмени таймер")

            assertTrue(reply is AgentReply.Done)
            assertTrue(harness.store.timers().none { it.active })
            assertEquals(1, harness.scheduler.cancelledTimers.size)
        }
    }

    @Test
    fun scenario06ReminderTomorrowAt10() {
        runBlocking {
            val reply = harness.say("Напомни завтра в 10 позвонить маме")

            assertTrue(reply is AgentReply.Done)
            val reminder = harness.store.reminders().single()
            assertEquals("позвонить маме", reminder.text)
            val expected = harness.now.toLocalDate().plusDays(1).atTime(10, 0)
            val expectedMillis = expected.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            assertEquals(expectedMillis, reminder.triggerAtMillis)
            assertEquals(1, harness.scheduler.reminders.size)
        }
    }

    @Test
    fun scenario07CreateNote() {
        runBlocking {
            val reply = harness.say("Запиши заметку: купить хлеб")

            assertTrue(reply is AgentReply.Done)
            assertEquals(1, (reply as AgentReply.Done).level)
            assertEquals("купить хлеб", harness.store.notes().single().text)
            assertTrue(reply.undoAvailable)
        }
    }

    @Test
    fun scenario07BareNoteAsksWhatToWrite() {
        val reply = harness.say("Запиши заметку")

        assertTrue(reply is AgentReply.AskAgain)
        assertEquals(AskReason.AMBIGUOUS, (reply as AgentReply.AskAgain).reason)
    }

    @Test
    fun scenario08DeleteNoteNeedsYes() {
        runBlocking {
            harness.say("Запиши заметку: купить хлеб")

            val ask = harness.say("Удали заметку")

            assertTrue(ask is AgentReply.AskConfirmation)
            assertEquals(3, (ask as AgentReply.AskConfirmation).level)
            assertEquals(ConfirmMode.YES, ask.mode)
            assertEquals(1, harness.store.notes().size)

            val done = harness.answer(ConfirmationAnswer.YES)

            assertTrue(done is AgentReply.Done)
            assertTrue(harness.store.notes().isEmpty())
            assertEquals("подтверждено: да", harness.journal.recent(2)[1].decision)
        }
    }

    @Test
    fun scenario09CallMomCountsDownThenDials() {
        runBlocking {
            val ask = harness.say("Позвони маме")

            assertTrue(ask is AgentReply.AskConfirmation)
            assertEquals(2, (ask as AgentReply.AskConfirmation).level)
            assertEquals(ConfirmMode.COUNTDOWN, ask.mode)
            assertTrue(harness.dialer.calls.isEmpty())

            harness.clock.advance(3_000L)
            val done = harness.silence()

            assertTrue(done is AgentReply.Done)
            assertEquals(listOf("+79990001122" to false), harness.dialer.calls)
            assertEquals("подтверждение: отсчёт прошёл", harness.journal.recent(2)[1].decision)
        }
    }

    @Test
    fun scenario09CallCancelledByWord() {
        runBlocking {
            harness.say("Позвони маме")

            val reply = harness.answer(ConfirmationAnswer.NO)

            assertTrue(reply is AgentReply.Cancelled)
            assertTrue(harness.dialer.calls.isEmpty())
            assertEquals("отменено: «нет»", harness.journal.recent(1).single().decision)
        }
    }

    @Test
    fun scenario10FlashlightOnAndOff() {
        val on = harness.say("Включи фонарик")

        assertTrue(on is AgentReply.Done)
        assertTrue(harness.flashlight.on)

        val off = harness.say("Выключи фонарик")

        assertTrue(off is AgentReply.Done)
        assertFalse(harness.flashlight.on)
    }

    @Test
    fun scenario11BatteryLevel() {
        val reply = harness.say("Сколько заряда осталось")

        assertTrue(reply is AgentReply.Done)
        assertEquals(0, (reply as AgentReply.Done).level)
        assertEquals("Заряд 64 процента.", reply.message)
    }

    @Test
    fun scenario12WifiOn() {
        val reply = harness.say("Включи Wi-Fi")

        assertTrue(reply is AgentReply.Done)
        assertTrue(harness.wifi.enabled)
    }

    @Test
    fun scenario12WifiWithoutShizukuSaysSoHonestly() {
        harness.wifi.result = net.jarvis.agent.tools.system.SystemResult.Manual("Shizuku не выдал права")

        val reply = harness.say("Включи Wi-Fi")

        assertTrue(reply is AgentReply.Failed)
        assertTrue((reply as AgentReply.Failed).message.contains("Shizuku не выдал права"))
        assertFalse(harness.wifi.enabled)
    }

    @Test
    fun scenario13Screenshot() {
        val file = File.createTempFile("jarvis-shot", ".png")
        file.writeBytes(ByteArray(4096))
        try {
            harness.capture.result = net.jarvis.agent.tools.a11y.CaptureResult.Frame(
                path = file.absolutePath,
                width = 1080,
                height = 2400,
                bytes = file.length(),
            )

            val reply = harness.say("Сделай скриншот того, что на экране")

            assertTrue(reply is AgentReply.Done)
            assertEquals(0, (reply as AgentReply.Done).level)
            assertEquals(1, harness.capture.calls)
            assertEquals(file.absolutePath, reply.data["path"])
        } finally {
            file.delete()
        }
    }

    @Test
    fun scenario13ProtectedWindowIsNotInvented() {
        harness.capture.result = net.jarvis.agent.tools.a11y.CaptureResult.Blank

        val reply = harness.say("Сделай скриншот того, что на экране")

        assertTrue(reply is AgentReply.Failed)
        assertTrue((reply as AgentReply.Failed).message.contains("не выдумываю"))
    }

    @Test
    fun scenario14CancelStopsPendingConfirmation() {
        runBlocking {
            harness.say("Позвони маме")

            val reply = harness.say("Отмена")

            assertTrue(reply is AgentReply.Done)
            assertEquals("Отменил. Ничего не делаю.", (reply as AgentReply.Done).message)
            assertEquals(1, harness.cancel.cancels)
            assertTrue(harness.dialer.calls.isEmpty())
            assertEquals("отменено: пришла новая команда", harness.journal.recent(2)[1].decision)
        }
    }

    @Test
    fun scenario15ShowJournal() {
        harness.say("Включи фонарик")

        val reply = harness.say("Покажи журнал действий агента")

        assertTrue(reply is AgentReply.Done)
        assertEquals(0, (reply as AgentReply.Done).level)
        assertTrue(reply.message.contains("Последние действия"))
        assertTrue(reply.message.contains("Включи фонарик"))
    }

    @Test
    fun journalKeepsPhraseParseConfidenceLevelAndResult() {
        runBlocking {
            harness.say("Поставь будильник на 8:25")

            val entry = harness.journal.recent(1).single()

            assertEquals("Поставь будильник на 8:25", entry.phrase)
            assertTrue(entry.parse.contains("alarm.create"))
            assertEquals(1.0, entry.confidence, 0.001)
            assertEquals(1, entry.level)
            assertEquals("выполнено", entry.decision)
            assertTrue(entry.result.contains("8:25"))
        }
    }

    @Test
    fun repeatedPhraseDoesNotRepeatAction() {
        runBlocking {
            harness.say("Поставь будильник на 8:25", utteranceId = "same")

            val second = harness.say("Поставь будильник на 8:25", utteranceId = "same")

            assertTrue(second is AgentReply.Repeated)
            assertEquals(1, harness.store.alarms().size)
            assertEquals(1, harness.scheduler.alarms.size)
        }
    }

    @Test
    fun doNotRecordThisSkipsNextPhrase() {
        runBlocking {
            harness.say("Не записывай это")
            val before = harness.journal.size()

            harness.say("Включи фонарик")

            assertEquals(before, harness.journal.size())
            assertTrue(harness.flashlight.on)
        }
    }

    @Test
    fun undoLastActionReversesFlashlight() {
        harness.say("Включи фонарик")

        val reply = harness.say("Отмени последнее действие")

        assertTrue(reply is AgentReply.Done)
        assertFalse(harness.flashlight.on)
    }

    @Test
    fun undoRemovesCreatedNoteAfterYes() {
        runBlocking {
            harness.say("Запиши заметку: купить хлеб")

            val undo = harness.say("Отмени последнее действие")

            assertTrue(undo is AgentReply.AskConfirmation)
            assertEquals(3, (undo as AgentReply.AskConfirmation).level)
            assertEquals(ConfirmMode.YES, undo.mode)
            assertEquals(1, harness.store.notes().size)

            val done = harness.answer(ConfirmationAnswer.YES)

            assertTrue(done is AgentReply.Done)
            assertTrue(harness.store.notes().isEmpty())
        }
    }

    @Test
    fun undoKeepsNoteWhenOwnerSaysNo() {
        runBlocking {
            harness.say("Запиши заметку: купить хлеб")
            harness.say("Отмени последнее действие")

            val reply = harness.answer(ConfirmationAnswer.NO)

            assertTrue(reply is AgentReply.Cancelled)
            assertEquals(1, harness.store.notes().size)
        }
    }

    @Test
    fun undoOnLockedScreenDoesNotRemoveNote() {
        runBlocking {
            harness.say("Запиши заметку: купить хлеб")

            val reply = harness.say("Отмени последнее действие", DeviceState(locked = true))

            assertTrue(reply is AgentReply.Refused)
            assertEquals(RefuseReason.LOCKED_SCREEN, (reply as AgentReply.Refused).reason)
            assertEquals(1, harness.store.notes().size)
        }
    }

    @Test
    fun undoAfterDeleteReportsHonestly() {
        runBlocking {
            harness.say("Запиши заметку: купить хлеб")
            harness.say("Удали заметку")
            harness.answer(ConfirmationAnswer.YES)

            val ask = harness.say("Отмени последнее действие")
            assertTrue(ask is AgentReply.AskConfirmation)
            val undo = harness.answer(ConfirmationAnswer.YES)

            assertTrue(undo is AgentReply.Failed)
            assertTrue((undo as AgentReply.Failed).message.contains("Не получилось отменить"))
            assertTrue(harness.store.notes().isEmpty())
        }
    }

    @Test
    fun lockedScreenAllowsFlashlightAndRefusesWifi() {
        val allowed = harness.say("Включи фонарик", DeviceState(locked = true))
        val refused = harness.say("Включи Wi-Fi", DeviceState(locked = true))

        assertTrue(allowed is AgentReply.Done)
        assertTrue(refused is AgentReply.Refused)
        assertEquals(RefuseReason.LOCKED_SCREEN, (refused as AgentReply.Refused).reason)
    }

    @Test
    fun lowConfidenceAsksAgain() {
        val reply = harness.say("Поставь будильник на 8:25", confidence = 0.5)

        assertTrue(reply is AgentReply.AskAgain)
        assertEquals(AskReason.LOW_CONFIDENCE, (reply as AgentReply.AskAgain).reason)
    }

    @Test
    fun distortedPhraseStillWorks() {
        runBlocking {
            val reply = harness.say("паставь будильник на 8:25")

            assertTrue(reply is AgentReply.Done)
            assertEquals(1, harness.store.alarms().size)
            val entry = harness.journal.recent(1).single()
            assertTrue(entry.confidence < 1.0)
        }
    }

    @Test
    fun unknownPhraseAsksAgain() {
        val reply = harness.say("свари борщ")

        assertTrue(reply is AgentReply.AskAgain)
        assertEquals(AskReason.NOT_UNDERSTOOD, (reply as AgentReply.AskAgain).reason)
    }

    @Test
    fun answerIncomingCallWithoutConfirmation() {
        harness.callControl.state = net.jarvis.agent.tools.system.CallState.RINGING

        val reply = harness.say("Ответь на звонок", DeviceState(incomingCall = true))

        assertTrue(reply is AgentReply.Done)
        assertEquals(0, (reply as AgentReply.Done).level)
        assertEquals(1, harness.callControl.answers)
    }

    @Test
    fun volumeBrightnessAndRotationAreWired() {
        val volume = harness.say("Установи громкость звонка на 50 процентов")
        val mute = harness.say("Выключи звук")
        val brightness = harness.say("Уменьши яркость до 30 процентов")
        val rotation = harness.say("Включи автоповорот")

        assertTrue(volume is AgentReply.Done)
        assertTrue(mute is AgentReply.Done)
        assertTrue(brightness is AgentReply.Done)
        assertTrue(rotation is AgentReply.Done)
        assertEquals(0, harness.volume.percent(net.jarvis.agent.tools.system.VolumeStreams.RING))
        assertEquals(30, harness.brightness.level)
        assertTrue(harness.rotation.enabled)
    }

    @Test
    fun allFifteenScenariosAreRegistered() {
        val ids = harness.registry.ids()

        listOf(
            "alarm.create", "alarm.list", "alarm.disable", "timer.create", "timer.cancel",
            "reminder.create", "note.create", "note.delete", "call.dial", "flashlight.set",
            "battery.status", "wifi.set", "screen.screenshot", "agent.cancel", "journal.show",
        ).forEach { id -> assertTrue(id, ids.contains(id)) }
        assertNull(harness.registry.byId("нет.такого"))
    }
}
