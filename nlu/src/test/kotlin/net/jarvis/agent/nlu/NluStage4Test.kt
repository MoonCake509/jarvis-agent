package net.jarvis.agent.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * Разбор команд этапа 4: финансы (§12), здоровье (§13), почта и документы (§10),
 * путешествия (§16), резервные копии и синхронизация (§18).
 *
 * Отдельно проверяется, что группа этапа 4 не забрала чужие фразы: общие
 * напоминания, заметки, заказы через навык и вопросы модели.
 */
class NluStage4Test {

    private val nlu = Nlu { LocalDateTime.of(2026, 12, 30, 9, 0) }

    private fun command(phrase: String): ParsedCommand {
        val result = nlu.parse(phrase)
        assertTrue("ожидалась команда, получено: " + result, result is ParseResult.Command)
        return (result as ParseResult.Command).command
    }

    private fun clarification(phrase: String, missing: String): ParseResult.NeedsClarification {
        val result = nlu.parse(phrase)
        assertTrue("ожидалось уточнение, получено: " + result, result is ParseResult.NeedsClarification)
        val clarification = result as ParseResult.NeedsClarification
        assertTrue(
            "ожидался слот «" + missing + "», получено: " + clarification.missing,
            clarification.missing.contains(missing),
        )
        return clarification
    }

    private fun text(c: ParsedCommand, name: String): String = (c.slots[name] as Slot.Text).value
    private fun number(c: ParsedCommand, name: String): Long = (c.slots[name] as Slot.Number).value
    private fun flag(c: ParsedCommand, name: String): Boolean = (c.slots[name] as Slot.Flag).value
    private fun noSlot(c: ParsedCommand, name: String) = assertFalse(c.slots.containsKey(name))

    // --- финансы (§12) ---

    @Test
    fun financeShowLastMonth() {
        val c = command("Покажи финансы за последний месяц")

        assertEquals("finance.show", c.toolId)
        assertEquals("month", text(c, "period"))
        noSlot(c, "previous")
    }

    @Test
    fun financeShowPreviousMonth() {
        val c = command("Покажи финансы за прошлый месяц")

        assertEquals("finance.show", c.toolId)
        assertEquals("month", text(c, "period"))
        assertTrue(flag(c, "previous"))
    }

    @Test
    fun financeShowBare() {
        val c = command("Покажи финансы")

        assertEquals("finance.show", c.toolId)
        noSlot(c, "period")
    }

    @Test
    fun financeShowWeek() {
        val c = command("Открой финансы за неделю")

        assertEquals("finance.show", c.toolId)
        assertEquals("week", text(c, "period"))
    }

    @Test
    fun spentOnCategoryForWeek() {
        val c = command("Сколько я потратил на кафе за неделю")

        assertEquals("finance.spent", c.toolId)
        assertEquals("кафе", text(c, "category"))
        assertEquals("week", text(c, "period"))
    }

    @Test
    fun spentOnCategoryForPreviousMonth() {
        val c = command("Сколько я потратил на такси за прошлый месяц")

        assertEquals("finance.spent", c.toolId)
        assertEquals("такси", text(c, "category"))
        assertTrue(flag(c, "previous"))
    }

    @Test
    fun spentYesterday() {
        val c = command("Сколько я потратил вчера")

        assertEquals("finance.spent", c.toolId)
        assertEquals("yesterday", text(c, "period"))
        noSlot(c, "category")
    }

    @Test
    fun spentToday() {
        val c = command("Сколько потрачено сегодня")

        assertEquals("finance.spent", c.toolId)
        assertEquals("today", text(c, "period"))
    }

    @Test
    fun expensesByCategories() {
        val c = command("Покажи расходы по категориям")

        assertEquals("finance.categories", c.toolId)
        assertEquals("month", text(c, "period"))
    }

    @Test
    fun compareWithPreviousMonth() {
        assertEquals("finance.compare", command("Сравни расходы с прошлым месяцем").toolId)
    }

    @Test
    fun compareWithPreviousWeek() {
        assertEquals("finance.compare", command("Сравни расходы с прошлой неделей").toolId)
    }

    @Test
    fun activeSubscriptions() {
        assertEquals("finance.subscriptions", command("Какие подписки у меня активны").toolId)
    }

    @Test
    fun untilSalary() {
        assertEquals("finance.until_salary", command("Сколько осталось до зарплаты").toolId)
    }

    @Test
    fun billDue() {
        val c = command("Когда платить за интернет")

        assertEquals("finance.bill_due", c.toolId)
        assertEquals("интернет", text(c, "name"))
    }

    @Test
    fun budgetCheck() {
        val c = command("Превысил ли я бюджет на еду")

        assertEquals("finance.budget_check", c.toolId)
        assertEquals("еду", text(c, "category"))
    }

    @Test
    fun savingsForYear() {
        assertEquals("finance.savings", command("Сколько я отложил за год").toolId)
    }

    @Test
    fun remindBillBare() {
        val c = command("Напомни оплатить счёт")

        assertEquals("finance.remind_bill", c.toolId)
        noSlot(c, "name")
    }

    @Test
    fun remindBillNamed() {
        val c = command("Напомни оплатить счёт за интернет")

        assertEquals("finance.remind_bill", c.toolId)
        assertEquals("интернет", text(c, "name"))
    }

    @Test
    fun addExpenseManually() {
        val c = command("Добавь расход вручную: 500 рублей, такси")

        assertEquals("finance.add_expense", c.toolId)
        assertEquals(500L, number(c, "amount"))
        assertEquals("такси", text(c, "category"))
    }

    @Test
    fun addExpenseWithoutCategory() {
        val c = command("Добавь расход 300 рублей")

        assertEquals("finance.add_expense", c.toolId)
        assertEquals(300L, number(c, "amount"))
        noSlot(c, "category")
    }

    @Test
    fun importStatement() {
        assertEquals("finance.import", command("Импортируй выписку").toolId)
    }

    // --- здоровье (§13) ---

    @Test
    fun stepsToday() {
        val c = command("Сколько шагов сегодня")

        assertEquals("health.steps", c.toolId)
        assertEquals("today", text(c, "period"))
    }

    @Test
    fun stepsForPreviousMonth() {
        val c = command("Сколько шагов за прошлый месяц")

        assertEquals("health.steps", c.toolId)
        assertEquals("month", text(c, "period"))
        assertTrue(flag(c, "previous"))
    }

    @Test
    fun stepsForWeek() {
        val c = command("Сколько шагов за неделю")

        assertEquals("health.steps", c.toolId)
        assertEquals("week", text(c, "period"))
        noSlot(c, "previous")
    }

    @Test
    fun sleepBare() {
        val c = command("Сколько я спал")

        assertEquals("health.sleep", c.toolId)
        noSlot(c, "period")
    }

    @Test
    fun sleepForWeek() {
        val c = command("Сколько я спал за неделю")

        assertEquals("health.sleep", c.toolId)
        assertEquals("week", text(c, "period"))
    }

    @Test
    fun pulseForWeek() {
        val c = command("Покажи пульс за неделю")

        assertEquals("health.pulse", c.toolId)
        assertEquals("week", text(c, "period"))
    }

    @Test
    fun caloriesBurned() {
        val c = command("Сколько калорий я сжёг")

        assertEquals("health.calories", c.toolId)
        assertEquals("today", text(c, "period"))
    }

    @Test
    fun waterIntake() {
        val c = command("Запиши приём воды")

        assertEquals("health.add_entry", c.toolId)
        assertEquals("water", text(c, "kind"))
        assertEquals(250L, number(c, "value"))
        assertEquals("мл", text(c, "unit"))
    }

    @Test
    fun remindWater() {
        val c = command("Напомни выпить воды")

        assertEquals("health.reminder", c.toolId)
        assertEquals("water", text(c, "kind"))
    }

    @Test
    fun remindMedicine() {
        val c = command("Напомни принять лекарство")

        assertEquals("health.reminder", c.toolId)
        assertEquals("medicine", text(c, "kind"))
    }

    @Test
    fun workoutDistance() {
        val c = command("Запиши тренировку: бег 5 км")

        assertEquals("health.add_entry", c.toolId)
        assertEquals("workout", text(c, "kind"))
        assertEquals(5L, number(c, "value"))
        assertEquals("км", text(c, "unit"))
        assertEquals("бег", text(c, "note"))
    }

    @Test
    fun workoutMinutes() {
        val c = command("Запиши тренировку: плавание 30 минут")

        assertEquals("health.add_entry", c.toolId)
        assertEquals(30L, number(c, "value"))
        assertEquals("мин", text(c, "unit"))
        assertEquals("плавание", text(c, "note"))
    }

    @Test
    fun workoutBareAsks() {
        clarification("Запиши тренировку", "тренировка")
    }

    @Test
    fun weightRecord() {
        val c = command("Запиши вес 78 кг")

        assertEquals("health.add_entry", c.toolId)
        assertEquals("weight", text(c, "kind"))
        assertEquals(78L, number(c, "value"))
        assertEquals("кг", text(c, "unit"))
    }

    @Test
    fun weightProgress() {
        val c = command("Покажи прогресс по весу")

        assertEquals("health.weight", c.toolId)
        assertEquals("month", text(c, "period"))
    }

    @Test
    fun nextAppointment() {
        assertEquals("health.appointment", command("Когда следующий приём у врача").toolId)
    }

    @Test
    fun caloriesInMyBreakfast() {
        val c = command("Сколько калорий в моём завтраке")

        assertEquals("health.meals", c.toolId)
        assertEquals("breakfast", text(c, "meal_type"))
    }

    @Test
    fun caloriesInMyLunch() {
        val c = command("Сколько калорий в моём обеде")

        assertEquals("health.meals", c.toolId)
        assertEquals("lunch", text(c, "meal_type"))
    }

    @Test
    fun addCalories() {
        val c = command("Добавь калории: овсянка 300 ккал")

        assertEquals("health.add_meal", c.toolId)
        assertEquals("овсянка", text(c, "name"))
        assertEquals(300L, number(c, "kcal"))
    }

    @Test
    fun estimateCalories() {
        val c = command("Посчитай калории в овсянке")

        assertEquals("health.food_estimate", c.toolId)
        assertEquals("овсянке", text(c, "name"))
    }

    @Test
    fun healthShow() {
        assertEquals("health.show", command("Покажи здоровье").toolId)
    }

    // --- почта и документы (§10) ---

    @Test
    fun readLastLetters() {
        val c = command("Прочитай последние письма")

        assertEquals("mail.list", c.toolId)
        assertEquals(5L, number(c, "limit"))
    }

    @Test
    fun unreadCount() {
        assertEquals("mail.unread", command("Сколько непрочитанных писем").toolId)
    }

    @Test
    fun searchLetterBySenderAndMonth() {
        val c = command("Найди письмо от банка за ноябрь")

        assertEquals("mail.search", c.toolId)
        assertEquals("банка", text(c, "query"))
        assertEquals("ноябрь", text(c, "month"))
    }

    @Test
    fun searchLetterBySender() {
        val c = command("Найди письмо от банка")

        assertEquals("mail.search", c.toolId)
        assertEquals("банка", text(c, "query"))
        noSlot(c, "month")
    }

    @Test
    fun summarizeLettersForWeek() {
        val c = command("Суммируй письма за неделю")

        assertEquals("mail.summary", c.toolId)
        assertEquals("week", text(c, "period"))
    }

    @Test
    fun showAttachments() {
        assertEquals("mail.attachments", command("Покажи вложения из письма").toolId)
    }

    @Test
    fun downloadAttachment() {
        assertEquals("mail.download_attachment", command("Скачай файл из письма").toolId)
    }

    @Test
    fun sendLetterWithSubjectAndText() {
        val c = command("Отправь письмо Елене: тема отчёт текст всё готово")

        assertEquals("mail.send", c.toolId)
        assertEquals("елене", text(c, "to"))
        assertEquals("отчет", text(c, "subject"))
        assertEquals("все готово", text(c, "text"))
    }

    @Test
    fun sendLetterWithoutTextAsks() {
        clarification("Отправь письмо Елене", "текст")
    }

    @Test
    fun replyToLastLetter() {
        val c = command("Ответь на последнее письмо: спасибо")

        assertEquals("mail.reply", c.toolId)
        assertEquals("спасибо", text(c, "text"))
    }

    @Test
    fun replyWithoutTextAsks() {
        clarification("Ответь на последнее письмо", "текст")
    }

    @Test
    fun showDocument() {
        val c = command("Покажи документ «Договор»")

        assertEquals("docs.show", c.toolId)
        assertEquals("договор", text(c, "title"))
    }

    @Test
    fun searchInDocuments() {
        val c = command("Найди в документах упоминание «отпуск»")

        assertEquals("docs.search", c.toolId)
        assertEquals("отпуск", text(c, "query"))
    }

    @Test
    fun createDocumentWithText() {
        val c = command("Создай документ с текстом: купить билеты")

        assertEquals("docs.create", c.toolId)
        assertEquals("купить билеты", text(c, "text"))
    }

    @Test
    fun sendDocumentToTelegram() {
        val c = command("Отправь документ в Telegram")

        assertEquals("docs.send_telegram", c.toolId)
        noSlot(c, "title")
    }

    @Test
    fun sendDocumentToTelegramInCyrillic() {
        val c = command("Отправь документ в телеграм")

        assertEquals("docs.send_telegram", c.toolId)
        noSlot(c, "title")
    }

    @Test
    fun sendNamedDocumentToTelegram() {
        val c = command("Отправь документ в телеграм договор")

        assertEquals("docs.send_telegram", c.toolId)
        assertEquals("договор", text(c, "title"))
    }

    @Test
    fun namedDocumentWithMessengerWordStaysOnFileTool() {
        val c = command("Отправь документ договор в Telegram")

        assertEquals("telegram.send_file", c.toolId)
        assertEquals("договор", text(c, "name"))
    }

    // --- путешествия (§16) ---

    @Test
    fun flightsSchedule() {
        assertEquals("travel.flights", command("Покажи расписание рейсов").toolId)
    }

    @Test
    fun departureTime() {
        assertEquals("travel.departure", command("Когда вылет").toolId)
    }

    @Test
    fun bookHotelBare() {
        val c = command("Забронируй отель")

        assertEquals("travel.book_hotel", c.toolId)
        noSlot(c, "city")
    }

    @Test
    fun bookHotelInCity() {
        val c = command("Забронируй отель в Сочи")

        assertEquals("travel.book_hotel", c.toolId)
        assertEquals("сочи", text(c, "city"))
    }

    @Test
    fun buyTicketBare() {
        val c = command("Купи билет")

        assertEquals("travel.buy_ticket", c.toolId)
        noSlot(c, "destination")
    }

    @Test
    fun buyTicketToCity() {
        val c = command("Купи билет в Сочи")

        assertEquals("travel.buy_ticket", c.toolId)
        assertEquals("сочи", text(c, "destination"))
    }

    @Test
    fun packingList() {
        val c = command("Собери список вещей в поездку")

        assertEquals("travel.packing", c.toolId)
        noSlot(c, "destination")
    }

    @Test
    fun packingListForCity() {
        val c = command("Собери список вещей в поездку в Сочи")

        assertEquals("travel.packing", c.toolId)
        assertEquals("сочи", text(c, "destination"))
    }

    @Test
    fun remindDayBeforeDeparture() {
        assertEquals("travel.remind_departure", command("Напомни за день до вылета").toolId)
    }

    // --- резервные копии и синхронизация (§18) ---

    @Test
    fun backupExport() {
        assertEquals("backup.export", command("Сделай резервную копию").toolId)
    }

    @Test
    fun syncStatus() {
        assertEquals("sync.status", command("Покажи, что синхронизировано").toolId)
    }

    @Test
    fun syncNotes() {
        assertEquals("sync.notes", command("Синхронизируй заметки").toolId)
    }

    @Test
    fun syncJournal() {
        assertEquals("sync.notes", command("Синхронизируй журнал").toolId)
    }

    // --- чужие фразы не должны уезжать на этап 4 ---

    @Test
    fun genericReminderIsNotCaptured() {
        val result = nlu.parse("Напомни позвонить маме завтра")
        val toolId = (result as? ParseResult.Command)?.command?.toolId

        assertNotEquals("health.reminder", toolId)
    }

    @Test
    fun notesAreNotCaptured() {
        assertEquals("note.create", command("Запиши заметку: купить хлеб").toolId)
    }

    @Test
    fun cinemaTicketsStayWithOrderSkill() {
        val c = command("Купи билеты в кино")

        assertEquals("skill.order", c.toolId)
        assertEquals("cinema", text(c, "kind"))
    }

    @Test
    fun tableBookingStaysWithOrderSkill() {
        val c = command("Забронируй столик на двоих на 19:00")

        assertEquals("skill.order", c.toolId)
        assertEquals("table", text(c, "kind"))
    }

    @Test
    fun batteryUsageStaysWithSkill() {
        assertEquals("skill.battery_usage", command("Покажи, какие приложения тратят батарею").toolId)
    }

    @Test
    fun caloriesInBananaStaysWithModel() {
        assertEquals("llm.ask", command("Сколько калорий в банане").toolId)
    }

    @Test
    fun languageWorkoutGoesToHonestRefusal() {
        // Блок 6: строка каталога разбирается в инструмент с честным отказом,
        // а не в запись тренировки и не в открытие приложения.
        val c = command("Запусти тренировку языка на 10 минут")

        assertEquals("learning.train", c.toolId)
        assertEquals(10L, number(c, "minutes"))
    }
}