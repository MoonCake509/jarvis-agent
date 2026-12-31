package net.jarvis.agent.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** Блок 17, пункт 8: короткие фразы громкости и яркости, списки таймеров и напоминаний. */
class NluAuditFixTest {

    private val nlu = Nlu { LocalDateTime.of(2026, 12, 30, 9, 0) }

    private fun command(phrase: String): ParsedCommand {
        val result = nlu.parse(phrase)
        assertTrue("ожидалась команда на «" + phrase + "», получено: " + result, result is ParseResult.Command)
        return (result as ParseResult.Command).command
    }

    private fun number(c: ParsedCommand, name: String): Long = (c.slots[name] as Slot.Number).value
    private fun text(c: ParsedCommand, name: String): String = (c.slots[name] as Slot.Text).value

    @Test
    fun shortVolumePhrasesFromCheatSheet() {
        val bare = command("Громкость 50")
        assertEquals("volume.set", bare.toolId)
        assertEquals(50L, number(bare, "percent"))
        assertEquals("ring", text(bare, "stream"))

        val withNa = command("Громкость на 50")
        assertEquals("volume.set", withNa.toolId)
        assertEquals(50L, number(withNa, "percent"))

        val percentWord = command("Громкость 50 процентов")
        assertEquals(50L, number(percentWord, "percent"))

        val music = command("Громкость музыки на 30")
        assertEquals("volume.set", music.toolId)
        assertEquals("music", text(music, "stream"))
        assertEquals(30L, number(music, "percent"))
    }

    @Test
    fun longVolumePhrasesStillWork() {
        val c = command("Установи громкость звонка на 50 процентов")
        assertEquals("volume.set", c.toolId)
        assertEquals(50L, number(c, "percent"))
        assertEquals("ring", text(c, "stream"))

        val up = command("Прибавь громкость")
        assertEquals("volume.set", up.toolId)
        assertEquals(10L, number(up, "delta"))
    }

    @Test
    fun shortBrightnessPhrasesFromCheatSheet() {
        val bare = command("Яркость 50")
        assertEquals("brightness.set", bare.toolId)
        assertEquals(50L, number(bare, "percent"))

        val on = command("Яркость на 40")
        assertEquals("brightness.set", on.toolId)
        assertEquals(40L, number(on, "percent"))

        val down = command("Уменьши яркость до 30 процентов")
        assertEquals("brightness.set", down.toolId)
        assertEquals(30L, number(down, "percent"))

        val up = command("Увеличь яркость")
        assertEquals("brightness.set", up.toolId)
        assertEquals(20L, number(up, "delta"))
    }

    @Test
    fun timersListPhrasesDoNotAskToCreate() {
        for (phrase in listOf(
            "Таймеры",
            "Покажи таймеры",
            "Мои таймеры",
            "Покажи мои таймеры",
            "Какие таймеры",
            "Список таймеров",
            "Покажи список таймеров",
        )) {
            assertEquals(phrase, "timer.list", command(phrase).toolId)
        }
        val bare = nlu.parse("Таймер")
        assertTrue("«Таймер» по-прежнему уточняет длительность: " + bare, bare is ParseResult.NeedsClarification)
        assertEquals("timer.create", command("Таймер на 15 минут").toolId)
        assertEquals("timer.cancel", command("Отмени таймер").toolId)
        assertEquals("timer.cancel", command("Отмени все таймеры").toolId)
    }

    @Test
    fun remindersListPhrases() {
        for (phrase in listOf(
            "Покажи напоминания",
            "Покажи мои напоминания",
            "Какие у меня напоминания",
            "Список напоминаний",
            "Покажи список напоминаний",
            "Мои напоминания",
            "Все напоминания",
            "Напоминания",
        )) {
            assertEquals(phrase, "reminder.list", command(phrase).toolId)
        }
        assertEquals("geofence.list", command("Покажи напоминания по геозонам").toolId)
        assertEquals("reminder.snooze", command("Отложи все напоминания на час").toolId)
        assertEquals("reminder.cancel", command("Отмени все напоминания").toolId)
        assertEquals("reminder.cancel", command("Удали все напоминания").toolId)
    }
}
