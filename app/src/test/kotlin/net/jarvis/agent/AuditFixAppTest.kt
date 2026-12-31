package net.jarvis.agent

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.AgentReply
import net.jarvis.agent.core.ConfirmationAnswer
import net.jarvis.agent.tools.system.VolumeStreams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Блок 17, пункт 8: списки напоминаний и таймеров, повтор таймера без дубля,
 * подтверждение «Удали все заметки» во множественном числе, короткие «Громкость 50»
 * и «Яркость 50».
 */
class AuditFixAppTest {

    @Test
    fun showRemindersListsActiveOnes() {
        val harness = Harness()
        val empty = harness.say("Покажи напоминания")
        assertTrue("ожидался ответ, получено: " + empty, empty is AgentReply.Done)
        assertEquals(0, (empty as AgentReply.Done).level)
        assertTrue(empty.message.contains("Напоминаний нет"))

        harness.say("Напомни завтра в 10 позвонить маме")
        harness.say("Напомни через минуту купить хлеб")

        val reply = harness.say("Покажи напоминания")
        assertTrue("ожидался ответ, получено: " + reply, reply is AgentReply.Done)
        val message = (reply as AgentReply.Done).message
        assertTrue(message.startsWith("Напоминания:"))
        assertTrue(message.contains("позвонить маме"))
        assertTrue(message.contains("завтра в 10:00"))
        assertTrue(message.contains("купить хлеб"))
    }

    @Test
    fun showTimersListsRunningOnes() {
        val harness = Harness()
        val empty = harness.say("Покажи таймеры")
        assertTrue("ожидался ответ, получено: " + empty, empty is AgentReply.Done)
        assertTrue((empty as AgentReply.Done).message.contains("Таймеров нет"))

        harness.say("Таймер на 15 минут")
        harness.say("Таймер на одну минуту")

        val reply = harness.say("Таймеры")
        assertTrue("ожидался список, получено: " + reply, reply is AgentReply.Done)
        assertEquals(0, (reply as AgentReply.Done).level)
        val message = (reply as AgentReply.Done).message
        assertTrue(message.startsWith("Таймеры:"))
        assertTrue(message.contains("15 минут"))
        assertTrue(message.contains("1 минуту"))
    }

    @Test
    fun repeatedTimerReportsAlreadyDoneWithoutDuplicate() {
        val harness = Harness()
        val first = harness.say("Таймер на 15 минут")
        assertTrue(first is AgentReply.Done)

        val second = harness.say("Таймер на 15 минут")

        assertTrue("ожидался повтор, получено: " + second, second is AgentReply.Repeated)
        assertTrue((second as AgentReply.Repeated).message.startsWith("Уже сделал:"))
        assertTrue(second.message.contains("15 минут"))
        runBlocking {
            assertEquals(1, harness.store.timers().count { it.active && it.durationMillis == 15L * 60_000L })
            assertEquals("повтор: действие не повторялось", harness.journal.recent(1).single().decision)
        }
    }

    @Test
    fun deleteAllNotesConfirmationIsPlural() {
        val harness = Harness()
        harness.say("Запиши заметку: купить хлеб")
        harness.say("Запиши заметку: купить молоко")

        val ask = harness.say("Удали все заметки")

        assertTrue("ожидалось подтверждение, получено: " + ask, ask is AgentReply.AskConfirmation)
        val prompt = (ask as AgentReply.AskConfirmation).prompt
        assertTrue("во множественном числе: " + prompt, prompt.contains("удалить все заметки"))
        val done = harness.answer(ConfirmationAnswer.YES)
        assertTrue(done is AgentReply.Done)
        runBlocking { assertTrue(harness.store.notes().isEmpty()) }
    }

    @Test
    fun shortVolumeAndBrightnessPhrasesApply() {
        val harness = Harness()

        val volume = harness.say("Громкость 40")
        assertTrue("громкость: " + volume, volume is AgentReply.Done)
        assertEquals(40, harness.volume.percent(VolumeStreams.RING))

        val brightness = harness.say("Яркость 40")
        assertTrue("яркость: " + brightness, brightness is AgentReply.Done)
        assertEquals(40, harness.brightness.level)

        // Фразы из шпаргалки с 50 тоже разбираются, а не уходят в «Не понял».
        val fromCheatSheet = harness.say("Громкость 50")
        assertTrue("громкость 50: " + fromCheatSheet, fromCheatSheet is AgentReply.Done)
        assertEquals(50, harness.volume.percent(VolumeStreams.RING))
        val brightnessSheet = harness.say("Яркость 50")
        assertTrue("яркость 50: " + brightnessSheet, brightnessSheet is AgentReply.Done)
        assertEquals(50, harness.brightness.level)
    }
}
