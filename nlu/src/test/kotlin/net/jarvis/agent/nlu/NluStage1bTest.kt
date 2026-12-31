package net.jarvis.agent.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Разбор команд блока 2: управление агентом, задачи, списки, заметки,
 * откладывание напоминаний, экспорт и правка подтверждения.
 */
class NluStage1bTest {

    private val now = LocalDateTime.of(2026, 12, 30, 9, 0)
    private val nlu = Nlu { now }

    private fun command(phrase: String, asr: Double = 1.0): ParsedCommand {
        val result = nlu.parse(phrase, asr)
        assertTrue("ожидалась команда, получено: " + result, result is ParseResult.Command)
        return (result as ParseResult.Command).command
    }

    private fun number(c: ParsedCommand, name: String): Long = (c.slots[name] as Slot.Number).value
    private fun text(c: ParsedCommand, name: String): String = (c.slots[name] as Slot.Text).value
    private fun flag(c: ParsedCommand, name: String): Boolean = (c.slots[name] as Slot.Flag).value

    private fun millis(moment: LocalDateTime): Long =
        moment.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    // --- управление агентом ---

    @Test
    fun capabilitiesReadsRegistryAndOptionalCategory() {
        val all = command("Что ты умеешь")
        assertEquals("agent.capabilities", all.toolId)
        assertTrue(all.slots.isEmpty())

        val category = command("Что ты умеешь в разделе устройство")
        assertEquals("agent.capabilities", category.toolId)
        assertEquals("устройство", text(category, "category"))
    }

    @Test
    fun repeatPhrasesMapToAgentRepeat() {
        listOf("Повтори", "Скажи ещё раз", "еще раз", "повтори последний ответ").forEach {
            assertEquals(it, "agent.repeat", command(it).toolId)
        }
    }

    @Test
    fun louderAndQuieterChangeSpeechVolumeNotPhoneVolume() {
        assertEquals(10L, number(command("Громче"), "delta"))
        assertEquals(-10L, number(command("Тише"), "delta"))
        assertEquals("agent.tts_volume", command("говори громче").toolId)
        assertEquals("volume.set", command("Прибавь громкость").toolId)
    }

    @Test
    fun stopListeningPlanAndWhy() {
        assertEquals("agent.stop_listening", command("Перестань слушать").toolId)
        assertEquals("agent.plan", command("Покажи, что ты собираешься сделать").toolId)
        assertEquals("agent.why", command("Почему ты так решил").toolId)
    }

    @Test
    fun correctionIsNotACommand() {
        val result = nlu.parse("Исправь: не Елена, а Ольга")

        assertTrue("ожидалась правка, получено: " + result, result is ParseResult.Correction)
        val correction = result as ParseResult.Correction
        assertEquals("елена", correction.from)
        assertEquals("ольга", correction.to)
    }

    @Test
    fun doItAndDoNotDoItAnswerPendingConfirmation() {
        val yes = nlu.parse("Делай")
        val no = nlu.parse("Не делай")

        assertTrue(yes is ParseResult.ConfirmationAnswer)
        assertEquals(AnswerKind.YES, (yes as ParseResult.ConfirmationAnswer).answer)
        assertTrue(no is ParseResult.ConfirmationAnswer)
        assertEquals(AnswerKind.NO, (no as ParseResult.ConfirmationAnswer).answer)
    }

    @Test
    fun exportDataIsLevelThreeCommand() {
        listOf("Экспортируй мои данные", "выгрузи мои данные", "сделай экспорт данных").forEach {
            assertEquals(it, "data.export", command(it).toolId)
        }
    }

    // --- задачи ---

    @Test
    fun taskAddReadsTextAndOptionalDate() {
        val plain = command("Добавь задачу купить хлеб")
        assertEquals("task.add", plain.toolId)
        assertEquals("купить хлеб", text(plain, "text"))
        assertFalse(plain.slots.containsKey("dueAtMillis"))

        val dated = command("Добавь задачу купить хлеб на завтра")
        assertEquals("купить хлеб", text(dated, "text"))
        assertEquals(millis(now.toLocalDate().plusDays(1).atTime(9, 0)), number(dated, "dueAtMillis"))
    }

    @Test
    fun taskAddWithoutTextAsksAgain() {
        val result = nlu.parse("Добавь задачу")

        assertTrue(result is ParseResult.NeedsClarification)
    }

    @Test
    fun taskDoneVariants() {
        val bare = command("Отметь задачу выполненной")
        assertEquals("task.done", bare.toolId)
        assertTrue(bare.slots.isEmpty())

        val named = command("Отметь задачу купить хлеб выполненной")
        assertEquals("купить хлеб", text(named, "selector"))

        val phrase = command("Задача купить хлеб готова")
        assertEquals("купить хлеб", text(phrase, "selector"))
    }

    @Test
    fun taskReopenPassesDoneFalse() {
        val c = command("Верни задачу купить хлеб")

        assertEquals("task.done", c.toolId)
        assertEquals("купить хлеб", text(c, "selector"))
        assertFalse(flag(c, "done"))
    }

    @Test
    fun taskListScopes() {
        assertEquals("pending", text(command("Покажи задачи"), "scope"))
        assertEquals("today", text(command("Покажи задачи на сегодня"), "scope"))
        assertEquals("tomorrow", text(command("задачи на завтра"), "scope"))
        assertEquals("all", text(command("Покажи все задачи"), "scope"))
    }

    @Test
    fun taskRescheduleReadsSelectorAndDate() {
        val all = command("Перенеси задачу на завтра")
        assertEquals("task.reschedule", all.toolId)
        assertEquals(millis(now.toLocalDate().plusDays(1).atTime(9, 0)), number(all, "dueAtMillis"))
        assertFalse(all.slots.containsKey("selector"))

        val one = command("Перенеси задачу купить хлеб на завтра в 10")
        assertEquals("купить хлеб", text(one, "selector"))
        assertEquals(millis(now.toLocalDate().plusDays(1).atTime(10, 0)), number(one, "dueAtMillis"))
    }

    @Test
    fun taskRescheduleWithoutDateAsksAgain() {
        val result = nlu.parse("Перенеси задачу на потом")

        assertTrue(result is ParseResult.NeedsClarification)
    }

    @Test
    fun taskDeleteReadsSelector() {
        val named = command("Удали задачу купить хлеб")
        assertEquals("task.delete", named.toolId)
        assertEquals("купить хлеб", text(named, "selector"))

        val bare = command("Удали задачу")
        assertEquals("task.delete", bare.toolId)
        assertTrue(bare.slots.isEmpty())
    }

    // --- списки ---

    @Test
    fun listAddUnderstandsBothWordOrders() {
        val first = command("Добавь в список покупок молоко")
        assertEquals("list.add", first.toolId)
        assertEquals("покупки", text(first, "listName"))
        assertEquals("молоко", text(first, "text"))

        val second = command("Добавь артишоки в список покупок")
        assertEquals("покупки", text(second, "listName"))
        assertEquals("артишоки", text(second, "text"))
    }

    @Test
    fun listShowClearAndCreate() {
        assertEquals("покупки", text(command("Покажи список покупок"), "listName"))
        assertEquals("list.clear", command("Очисти список покупок").toolId)
        assertEquals("отпуск", text(command("Создай список «Отпуск»"), "listName"))
    }

    @Test
    fun listNamesAreCanonical() {
        assertEquals("покупки", ListNames.canonical("покупок"))
        assertEquals("покупки", ListNames.canonical("Покупки"))
        assertEquals("отпуск", ListNames.canonical("Отпуск"))
    }

    // --- заметки ---

    @Test
    fun noteListPeriods() {
        assertEquals("all", text(command("Покажи заметки"), "period"))
        assertEquals("week", text(command("Покажи заметки за неделю"), "period"))
        assertEquals("today", text(command("заметки за сегодня"), "period"))
    }

    @Test
    fun noteAppendWithAndWithoutSelector() {
        val withSelector = command("Дополни заметку про ремонт: купить краску")
        assertEquals("note.append", withSelector.toolId)
        assertEquals("ремонт", text(withSelector, "selector"))
        assertEquals("купить краску", text(withSelector, "text"))

        val plain = command("Дополни заметку: купить краску")
        assertFalse(plain.slots.containsKey("selector"))
        assertEquals("купить краску", text(plain, "text"))

        val spoken = command("Дополни заметку про ремонт купить краску")
        assertEquals("ремонт", text(spoken, "selector"))
        assertEquals("купить краску", text(spoken, "text"))
    }

    @Test
    fun noteAppendWithoutTextAsksAgain() {
        assertTrue(nlu.parse("Дополни заметку") is ParseResult.NeedsClarification)
    }

    @Test
    fun noteSearchReadsQuery() {
        val c = command("Найди заметку про ремонт")

        assertEquals("note.search", c.toolId)
        assertEquals("ремонт", text(c, "query"))
    }

    // --- напоминания ---

    @Test
    fun reminderSnoozeReadsDurationAndScope() {
        val all = command("Отложи все напоминания на час")
        assertEquals("reminder.snooze", all.toolId)
        assertEquals(60L, number(all, "minutes"))
        assertTrue(flag(all, "all"))

        val one = command("Отложи напоминание на 30 минут")
        assertEquals(30L, number(one, "minutes"))
        assertFalse(one.slots.containsKey("all"))
    }

    @Test
    fun reminderSnoozeWithoutDurationAsksAgain() {
        assertTrue(nlu.parse("Отложи напоминания") is ParseResult.NeedsClarification)
    }

    @Test
    fun reminderCancelReadsAllFlag() {
        for (phrase in listOf(
            "Отмени все напоминания",
            "Убери все напоминания",
            "Удали все напоминания",
            "Сотри все напоминания",
            "Удали все напоминание",
            "Отменить все напоминания",
            "Удалить все напоминания",
        )) {
            val c = command(phrase)
            assertEquals("reminder.cancel", c.toolId)
            assertTrue("ожидался флаг all: " + phrase, flag(c, "all"))
        }

        for (phrase in listOf(
            "Отмени напоминание",
            "Убери напоминания",
            "Удали напоминание",
            "Сотри напоминания",
            "Отменить напоминание",
        )) {
            val c = command(phrase)
            assertEquals("reminder.cancel", c.toolId)
            assertFalse("без «все» флага быть не должно: " + phrase, c.slots.containsKey("all"))
        }
    }

    // --- регрессия блока 1 ---

    @Test
    fun blockOneCommandsStillParse() {
        assertEquals("alarm.create", command("Поставь будильник на 8:25").toolId)
        assertEquals("note.create", command("Запиши заметку: купить хлеб").toolId)
        assertEquals("note.delete", command("Удали заметку").toolId)
        assertEquals("reminder.create", command("Напомни завтра в 10 позвонить маме").toolId)
        assertEquals("timer.create", command("Таймер на 15 минут").toolId)
        assertEquals("agent.cancel", command("отмена").toolId)
        assertEquals("agent.cancel", command("не надо").toolId)
        assertEquals("journal.show", command("Покажи журнал действий агента").toolId)
    }
}
