package net.jarvis.agent.nlu

/**
 * Команды этапа 4: финансы, здоровье, почта и документы, путешествия, резервные
 * копии и синхронизация (spec-commands §10, §12, §13, §16, §18).
 *
 * Группа стоит сразу после команд отмены и агента: фразы этапа 4 очень
 * конкретны («сколько шагов сегодня», «отправь письмо …»), а общие правила
 * напоминаний, заметок и списков иначе перехватят «напомни выпить воды» и
 * «добавь расход …». Там, где механизма нет (бронирование отеля, покупка
 * билета), фраза всё равно разбирается в инструмент: он отвечает честным
 * отказом (ADR-032).
 */
internal object Stage4Commands {

    private val months = listOf(
        "январь", "февраль", "март", "апрель", "май", "июнь",
        "июль", "август", "сентябрь", "октябрь", "ноябрь", "декабрь",
    )
    private val monthWord = "(?:" + months.joinToString("|") + ")"

    // --- финансы (spec-commands §12) ---

    private val financeShow = Regex(
        "^(?:покажи|открой|выведи)\\s+финансы(?:\\s+за\\s+(?:последний\\s+|прошлый\\s+)?(месяц|неделю|год|день))?$",
    )
    private val spentCategory = Regex(
        "^сколько\\s+(?:я\\s+)?(?:потратил|потратила|потрачено|ушло)\\s+на\\s+(.+?)\\s+за\\s+(?:последний\\s+|прошлый\\s+)?(месяц|неделю|год|день)$",
    )
    private val spentPeriod = Regex(
        "^сколько\\s+(?:я\\s+)?(?:потратил|потратила|потрачено|ушло)\\s+(?:за\\s+(?:последний\\s+|прошлый\\s+)?(месяц|неделю|год|день)|(вчера|сегодня))$",
    )
    private val categories = Regex("^(?:покажи|выведи)\\s+расходы\\s+по\\s+категориям$")
    private val compare = Regex("^сравни\\s+расходы\\s+с\\s+прошл(?:ым|ой)\\s+(месяцем|месяц|неделей|неделю)$")
    private val subscriptions = Regex("^(?:какие\\s+)?подписки(?:\\s+у\\s+меня)?(?:\\s+активны|\\s+активные)?$")
    private val untilSalary = Regex("^сколько\\s+(?:мне\\s+)?осталось\\s+до\\s+зарплаты$")
    private val billDue = Regex("^когда\\s+платить\\s+за\\s+(.+)$")
    private val budgetCheck = Regex("^превысил\\s+ли\\s+я\\s+бюджет\\s+на\\s+(.+)$")
    private val savings = Regex("^сколько\\s+я\\s+отложил\\s+за\\s+(год|месяц)$")
    private val remindBill = Regex("^напомни\\s+оплатить\\s+счет(?:\\s+за\\s+(.+))?$")
    private val addExpense = Regex("^добавь\\s+расход(?:\\s+вручную)?\\s*:?\\s*(\\d+)\\s*(?:рублей|руб|р)?\\s*(.*)$")
    private val importStatement = Regex("^импортируй\\s+выписку$")

    // --- здоровье (spec-commands §13) ---

    private val steps = Regex(
        "^сколько\\s+шагов\\s+(сегодня|вчера|за\\s+неделю|за\\s+месяц|за\\s+прошлый\\s+месяц|за\\s+год)$",
    )
    private val sleep = Regex("^сколько\\s+(?:я\\s+)?спал(?:\\s+(сегодня|вчера|за\\s+неделю|за\\s+месяц))?$")
    private val pulse = Regex("^(?:покажи\\s+)?пульс\\s+за\\s+(неделю|месяц)$")
    private val caloriesBurned = Regex("^сколько\\s+калорий\\s+я\\s+(?:сжег|сожгла)$")
    private val water = Regex("^запиши\\s+прием\\s+воды$")
    private val remindWater = Regex("^напомни\\s+выпить\\s+воды$")
    private val remindMedicine = Regex("^напомни\\s+принять\\s+лекарство$")
    private val workout = Regex("^запиши\\s+тренировку\\s*:?\\s*(.*)$")
    private val weightRecord = Regex("^запиши\\s+вес\\s+(\\d+)(?:[.,]\\d+)?\\s*(?:кг|килограмм(?:ов)?)?$")
    private val weightProgress = Regex("^(?:покажи\\s+)?прогресс\\s+по\\s+весу$")
    private val appointment = Regex("^когда\\s+следующий\\s+прием\\s+у\\s+врача$")
    private val meals = Regex("^сколько\\s+калорий\\s+в\\s+моем\\s+(завтраке|обеде|ужине|перекусе)$")
    private val addMeal = Regex("^добавь\\s+калории\\s*:?\\s*(.+?)\\s+(\\d+)\\s*(?:ккал|калорий)$")
    private val foodEstimate = Regex("^(?:посчитай|рассчитай)\\s+калории\\s+в\\s+(.+)$")
    private val healthShow = Regex("^(?:покажи|открой)\\s+здоровье$")

    // --- почта и документы (spec-commands §10) ---

    private val mailList = Regex("^(?:прочитай|покажи|открой)\\s+(?:последние\\s+)?письма$")
    private val mailUnread = Regex("^сколько\\s+непрочитанных\\s+писем$")
    private val mailSearch = Regex("^найди\\s+письмо\\s+от\\s+(.+?)(?:\\s+за\\s+(" + monthWord + "))?$")
    private val mailSummary = Regex("^суммируй\\s+письма\\s+за\\s+(неделю|месяц)$")
    private val mailAttachments = Regex("^(?:покажи|выведи)\\s+вложения\\s+из\\s+письма$")
    private val mailDownload = Regex("^скачай\\s+файл\\s+из\\s+письма$")
    private val mailSend = Regex("^отправь\\s+письмо\\s+(.+?)\\s*:\\s*(.+)$")
    private val mailSendBare = Regex("^отправь\\s+письмо\\s+(.+)$")
    private val mailReply = Regex("^ответь\\s+на\\s+(?:последнее\\s+)?письмо(?:\\s*:\\s*(.+))?$")
    private val docsShow = Regex("^(?:покажи|открой)\\s+документ\\s+(.+)$")
    private val docsSearch = Regex("^найди\\s+в\\s+документах\\s+(?:упоминание\\s+)?(.+)$")
    private val docsCreate = Regex("^создай\\s+документ\\s+(?:с\\s+текстом\\s*)?:?(.*)$")
    private val docsTelegram = Regex("^отправь\\s+документ\\s+в\\s+(?:телеграм[а-я]*|тг|telegram)(?:\\s+(.+))?$")

    // --- путешествия (spec-commands §16) ---

    private val flights = Regex("^(?:покажи|выведи)\\s+расписание\\s+рейсов$")
    private val departure = Regex("^когда\\s+вылет$")
    private val bookHotel = Regex("^забронируй\\s+отель(?:\\s+в\\s+(.+))?$")
    private val buyTicket = Regex("^купи\\s+билет(?:\\s+(?:в|до)\\s+(.+))?$")
    private val packing = Regex("^собери\\s+список\\s+вещей\\s+в\\s+поездку(?:\\s+в\\s+(.+))?$")
    private val remindDeparture = Regex("^напомни\\s+за\\s+день\\s+до\\s+вылета$")

    // --- резервные копии и синхронизация (spec-commands §18) ---

    private val backup = Regex("^сделай\\s+резервную\\s+копию$")
    private val syncStatus = Regex("^(?:покажи\\s+)?что\\s+синхронизировано$")
    private val syncNotes = Regex("^синхронизируй\\s+(?:заметки|журнал|заметки\\s+и\\s+журнал)$")

    fun match(c: Ctx): ParseResult? =
        matchFinance(c) ?: matchHealth(c) ?: matchMail(c) ?: matchDocs(c) ?: matchTravel(c) ?: matchSync(c)

    private fun matchFinance(c: Ctx): ParseResult? {
        financeShow.find(c.text)?.let { match ->
            val raw = match.groupValues[1]
            val slots = mutableMapOf<String, Slot>()
            if (raw.isNotBlank()) {
                slots["period"] = Slot.Text(periodOf(raw))
                if (c.text.contains("прошлый")) slots["previous"] = Slot.Flag(true)
            }
            return c.command("finance.show", slots)
        }
        spentCategory.find(c.text)?.let { match ->
            val slots = mutableMapOf<String, Slot>(
                "category" to Slot.Text(match.groupValues[1].trim()),
                "period" to Slot.Text(periodOf(match.groupValues[2])),
            )
            if (c.text.contains("прошлый")) slots["previous"] = Slot.Flag(true)
            return c.command("finance.spent", slots)
        }
        spentPeriod.find(c.text)?.let { match ->
            val raw = match.groupValues[1].ifBlank { match.groupValues[2] }
            val slots = mutableMapOf<String, Slot>("period" to Slot.Text(periodOf(raw)))
            if (c.text.contains("прошлый")) slots["previous"] = Slot.Flag(true)
            return c.command("finance.spent", slots)
        }
        if (categories.matches(c.text)) return c.command("finance.categories", mapOf("period" to Slot.Text("month")))
        if (compare.matches(c.text)) return c.command("finance.compare", mapOf("period" to Slot.Text("month")))
        if (subscriptions.matches(c.text)) return c.command("finance.subscriptions")
        if (untilSalary.matches(c.text)) return c.command("finance.until_salary")
        billDue.find(c.text)?.let { match ->
            val name = match.groupValues[1].trim()
            if (name.isEmpty()) return c.clarify("За что платить?", "название")
            return c.command("finance.bill_due", mapOf("name" to Slot.Text(name)))
        }
        budgetCheck.find(c.text)?.let { match ->
            val category = match.groupValues[1].trim()
            if (category.isEmpty()) return c.clarify("Бюджет на какую категорию?", "категория")
            return c.command("finance.budget_check", mapOf("category" to Slot.Text(category)))
        }
        if (savings.matches(c.text)) return c.command("finance.savings")
        remindBill.find(c.text)?.let { match ->
            val name = match.groupValues[1].trim()
            val slots = if (name.isEmpty()) emptyMap() else mapOf("name" to Slot.Text(name))
            return c.command("finance.remind_bill", slots)
        }
        addExpense.find(c.text)?.let { match ->
            val amount = match.groupValues[1].toLongOrNull()
                ?: return c.clarify("Сколько потрачено?", "сумма")
            val category = match.groupValues[2].trim()
            val slots = mutableMapOf<String, Slot>("amount" to Slot.Number(amount))
            if (category.isNotEmpty()) slots["category"] = Slot.Text(category)
            return c.command("finance.add_expense", slots)
        }
        if (importStatement.matches(c.text)) return c.command("finance.import")
        return null
    }

    private fun matchHealth(c: Ctx): ParseResult? {
        steps.find(c.text)?.let { match ->
            val raw = match.groupValues[1]
            val slots = mutableMapOf<String, Slot>("period" to Slot.Text(periodOf(raw)))
            if (raw.contains("прошлый")) slots["previous"] = Slot.Flag(true)
            return c.command("health.steps", slots)
        }
        sleep.find(c.text)?.let { match ->
            val raw = match.groupValues[1]
            val slots = if (raw.isBlank()) emptyMap() else mapOf("period" to Slot.Text(periodOf(raw)))
            return c.command("health.sleep", slots)
        }
        pulse.find(c.text)?.let { match ->
            return c.command("health.pulse", mapOf("period" to Slot.Text(periodOf(match.groupValues[1]))))
        }
        if (caloriesBurned.matches(c.text)) return c.command("health.calories", mapOf("period" to Slot.Text("today")))
        if (water.matches(c.text)) {
            return c.command(
                "health.add_entry",
                mapOf(
                    "kind" to Slot.Text("water"),
                    "value" to Slot.Number(250L),
                    "unit" to Slot.Text("мл"),
                ),
            )
        }
        if (remindWater.matches(c.text)) return c.command("health.reminder", mapOf("kind" to Slot.Text("water")))
        if (remindMedicine.matches(c.text)) return c.command("health.reminder", mapOf("kind" to Slot.Text("medicine")))
        workout.find(c.text)?.let { match ->
            val raw = match.groupValues[1].trim()
            if (raw.isEmpty()) return c.clarify("Какая тренировка?", "тренировка")
            val parsed = workoutParts(raw)
            val slots = mutableMapOf<String, Slot>(
                "kind" to Slot.Text("workout"),
                "value" to Slot.Number(parsed.value),
            )
            if (parsed.unit.isNotEmpty()) slots["unit"] = Slot.Text(parsed.unit)
            slots["note"] = Slot.Text(parsed.note)
            return c.command("health.add_entry", slots)
        }
        weightRecord.find(c.text)?.let { match ->
            val value = match.groupValues[1].toLongOrNull() ?: return c.clarify("Какой вес?", "вес")
            return c.command(
                "health.add_entry",
                mapOf(
                    "kind" to Slot.Text("weight"),
                    "value" to Slot.Number(value),
                    "unit" to Slot.Text("кг"),
                ),
            )
        }
        if (weightProgress.matches(c.text)) return c.command("health.weight", mapOf("period" to Slot.Text("month")))
        if (appointment.matches(c.text)) return c.command("health.appointment")
        meals.find(c.text)?.let { match ->
            return c.command("health.meals", mapOf("meal_type" to Slot.Text(mealOf(match.groupValues[1]))))
        }
        addMeal.find(c.text)?.let { match ->
            val name = match.groupValues[1].trim()
            val kcal = match.groupValues[2].toLongOrNull() ?: return c.clarify("Сколько калорий?", "калории")
            if (name.isEmpty()) return c.clarify("Что съел?", "блюдо")
            return c.command(
                "health.add_meal",
                mapOf("name" to Slot.Text(name), "kcal" to Slot.Number(kcal), "meal_type" to Slot.Text("breakfast")),
            )
        }
        foodEstimate.find(c.text)?.let { match ->
            val name = match.groupValues[1].trim()
            if (name.isEmpty()) return c.clarify("Какое блюдо?", "блюдо")
            return c.command("health.food_estimate", mapOf("name" to Slot.Text(name)))
        }
        if (healthShow.matches(c.text)) return c.command("health.show")
        return null
    }

    private fun matchMail(c: Ctx): ParseResult? {
        if (mailList.matches(c.text)) return c.command("mail.list", mapOf("limit" to Slot.Number(5L)))
        if (mailUnread.matches(c.text)) return c.command("mail.unread")
        mailSearch.find(c.text)?.let { match ->
            val query = match.groupValues[1].trim()
            if (query.isEmpty()) return c.clarify("От кого письмо?", "отправитель")
            val slots = mutableMapOf("query" to Slot.Text(query))
            val month = match.groupValues[2].trim()
            if (month.isNotEmpty()) slots["month"] = Slot.Text(month)
            return c.command("mail.search", slots)
        }
        mailSummary.find(c.text)?.let { match ->
            return c.command("mail.summary", mapOf("period" to Slot.Text(periodOf(match.groupValues[1]))))
        }
        if (mailAttachments.matches(c.text)) return c.command("mail.attachments")
        if (mailDownload.matches(c.text)) return c.command("mail.download_attachment")
        mailSend.find(c.text)?.let { match ->
            val to = match.groupValues[1].trim()
            if (to.isEmpty()) return c.clarify("Кому отправить письмо?", "получатель")
            val parts = subjectAndText(match.groupValues[2].trim())
            if (parts.second.isEmpty()) return c.clarify("Что написать в письме?", "текст")
            return c.command(
                "mail.send",
                mapOf(
                    "to" to Slot.Text(to),
                    "subject" to Slot.Text(parts.first),
                    "text" to Slot.Text(parts.second),
                ),
            )
        }
        mailSendBare.find(c.text)?.let { match ->
            val to = match.groupValues[1].trim()
            if (to.isEmpty()) return c.clarify("Кому отправить письмо?", "получатель")
            return c.clarify("Что написать в письме?", "текст")
        }
        mailReply.find(c.text)?.let { match ->
            val text = match.groupValues[1].trim()
            if (text.isEmpty()) return c.clarify("Что ответить?", "текст")
            return c.command("mail.reply", mapOf("text" to Slot.Text(text)))
        }
        return null
    }

    private fun matchDocs(c: Ctx): ParseResult? {
        docsShow.find(c.text)?.let { match ->
            val title = match.groupValues[1].trim()
            if (title.isEmpty()) return c.clarify("Какой документ?", "название")
            return c.command("docs.show", mapOf("title" to Slot.Text(title)))
        }
        docsSearch.find(c.text)?.let { match ->
            val query = match.groupValues[1].trim()
            if (query.isEmpty()) return c.clarify("Что искать в документах?", "запрос")
            return c.command("docs.search", mapOf("query" to Slot.Text(query)))
        }
        docsCreate.find(c.text)?.let { match ->
            val text = match.groupValues[1].trim()
            if (text.isEmpty()) return c.clarify("Какой текст положить в документ?", "текст")
            return c.command("docs.create", mapOf("text" to Slot.Text(text)))
        }
        docsTelegram.find(c.text)?.let { match ->
            val title = match.groupValues[1].trim()
            val slots = if (title.isEmpty()) emptyMap() else mapOf("title" to Slot.Text(title))
            return c.command("docs.send_telegram", slots)
        }
        return null
    }

    private fun matchTravel(c: Ctx): ParseResult? {
        if (flights.matches(c.text)) return c.command("travel.flights")
        if (departure.matches(c.text)) return c.command("travel.departure")
        bookHotel.find(c.text)?.let { match ->
            val city = match.groupValues[1].trim()
            val slots = if (city.isEmpty()) emptyMap() else mapOf("city" to Slot.Text(city))
            return c.command("travel.book_hotel", slots)
        }
        buyTicket.find(c.text)?.let { match ->
            val destination = match.groupValues[1].trim()
            val slots = if (destination.isEmpty()) emptyMap() else mapOf("destination" to Slot.Text(destination))
            return c.command("travel.buy_ticket", slots)
        }
        packing.find(c.text)?.let { match ->
            val destination = match.groupValues[1].trim()
            val slots = if (destination.isEmpty()) emptyMap() else mapOf("destination" to Slot.Text(destination))
            return c.command("travel.packing", slots)
        }
        if (remindDeparture.matches(c.text)) return c.command("travel.remind_departure")
        return null
    }

    private fun matchSync(c: Ctx): ParseResult? {
        if (backup.matches(c.text)) return c.command("backup.export")
        if (syncStatus.matches(c.text)) return c.command("sync.status")
        if (syncNotes.matches(c.text)) return c.command("sync.notes")
        return null
    }

    /** «месяц» → month, «за неделю» → week, «вчера» → yesterday. */
    private fun periodOf(raw: String): String {
        val text = raw.trim().removePrefix("за ").trim()
        return when (text) {
            "сегодня", "день" -> "today"
            "вчера" -> "yesterday"
            "неделю", "неделя", "недели", "неделей" -> "week"
            "год", "года" -> "year"
            else -> "month"
        }
    }

    private fun mealOf(raw: String): String = when (raw.trim()) {
        "обеде" -> "lunch"
        "ужине" -> "dinner"
        "перекусе" -> "snack"
        else -> "breakfast"
    }

    private data class WorkoutParts(val value: Long, val unit: String, val note: String)

    /** «бег 5 км» → 5 км, «бег» → 30 минут. */
    private fun workoutParts(raw: String): WorkoutParts {
        val match = Regex("^(.+?)\\s+(\\d+)\\s*(км|м|мин|минут|ч|часов)?$").find(raw)
        if (match == null) return WorkoutParts(30L, "мин", raw)
        val unit = when (match.groupValues[3]) {
            "км" -> "км"
            "м" -> "м"
            "ч", "часов" -> "ч"
            "мин", "минут" -> "мин"
            else -> "мин"
        }
        return WorkoutParts(match.groupValues[2].toLong(), unit, match.groupValues[1].trim())
    }

    /** «тема X текст Y» → (X, Y); без маркеров — пустая тема и весь текст. */
    private fun subjectAndText(raw: String): Pair<String, String> {
        val subjectIndex = raw.indexOf("тема ")
        val textIndex = raw.indexOf("текст ")
        return when {
            subjectIndex >= 0 && textIndex > subjectIndex ->
                raw.substring(subjectIndex + 5, textIndex).trim() to raw.substring(textIndex + 5).trim()
            subjectIndex >= 0 -> raw.substring(subjectIndex + 5).trim() to ""
            else -> "" to raw
        }
    }
}