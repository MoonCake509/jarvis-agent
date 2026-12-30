package net.jarvis.agent.tools.server

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.server.JarvisServerClient
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Даты периодов для инструментов здоровья: обёртка над общим якорем. */
class PeriodDates(private val clock: Clock = SystemClock) {

    fun today(): LocalDate = PeriodAnchor.today(clock)

    fun anchor(period: String, previous: Boolean): String = PeriodAnchor.anchor(period, previous, clock)

    fun nowMillis(): Long = clock.nowMillis()
}

/** «Покажи здоровье»: сводка за сегодня и экран аналитики. */
class HealthShowTool(
    client: JarvisServerClient,
    private val opener: ScreenOpener,
) : ServerTool(
    ServerSpecs.read("health.show", "показать здоровье", ToolCategory.HEALTH, ArgField("date", ArgType.TEXT, required = false)),
    client,
) {

    override fun describe(args: Args): String = "показать здоровье"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val date = args.text("date")
        return speak(client.healthSummary(date)) { summary ->
            opener.open(ScreenOpener.HEALTH)
            ok(
                "Здоровье за " + summary.date.ifBlank { "сегодня" } + ": шагов " + summary.steps +
                    ", сон " + Say.hours(summary.sleepHours) + ", калорий " + Say.number(summary.calories) + ".",
                mapOf("screen" to ScreenOpener.HEALTH),
            )
        }
    }
}

/** «Сколько шагов сегодня» и «Сколько шагов за прошлый месяц». */
class HealthStepsTool(
    client: JarvisServerClient,
    private val dates: PeriodDates = PeriodDates(),
) : ServerTool(
    ServerSpecs.read(
        "health.steps",
        "сколько шагов",
        ToolCategory.HEALTH,
        ArgField("period", ArgType.TEXT, required = false),
        ArgField("previous", ArgType.FLAG, required = false),
    ),
    client,
) {

    override fun describe(args: Args): String = "сколько шагов за " + Say.period(args.text("period") ?: "today")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val period = args.text("period") ?: "today"
        val previous = args.flag("previous") ?: false
        return speak(client.steps(period, dates.anchor(period, previous))) { series ->
            val tail = if (period == "today") "" else ", в среднем " + Say.number(series.average) + " в день"
            ok("Шагов за " + Say.period(period) + (if (previous) " (прошлый период)" else "") + ": " + Say.number(series.total) + tail + ".")
        }
    }
}

/** «Сколько я спал». */
class HealthSleepTool(
    client: JarvisServerClient,
    private val dates: PeriodDates = PeriodDates(),
) : ServerTool(
    ServerSpecs.read("health.sleep", "сколько спал", ToolCategory.HEALTH, ArgField("period", ArgType.TEXT, required = false)),
    client,
) {

    override fun describe(args: Args): String = "сколько спал за " + Say.period(args.text("period") ?: "today")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val period = args.text("period") ?: "today"
        return speak(client.sleep(period, dates.anchor(period, false))) { series ->
            val tail = if (period == "today") "" else ", в среднем " + Say.hours(series.average) + " за ночь"
            ok("Сон за " + Say.period(period) + ": " + Say.hours(series.total) + tail + ".")
        }
    }
}

/** «Покажи пульс за неделю». */
class HealthPulseTool(
    client: JarvisServerClient,
    private val dates: PeriodDates = PeriodDates(),
) : ServerTool(
    ServerSpecs.read("health.pulse", "пульс", ToolCategory.HEALTH, ArgField("period", ArgType.TEXT, required = false)),
    client,
) {

    override fun describe(args: Args): String = "пульс за " + Say.period(args.text("period") ?: "week")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val period = args.text("period") ?: "week"
        return speak(client.pulse(period, dates.anchor(period, false))) { series ->
            if (series.points.isEmpty()) {
                ok("Данных о пульсе за " + Say.period(period) + " нет.")
            } else {
                ok("Пульс за " + Say.period(period) + ": в среднем " + Say.number(series.average) + ", максимум " + Say.number(series.total) + ".")
            }
        }
    }
}

/** «Сколько калорий я сжёг». */
class HealthCaloriesTool(
    client: JarvisServerClient,
    private val dates: PeriodDates = PeriodDates(),
) : ServerTool(
    ServerSpecs.read("health.calories", "сожжённые калории", ToolCategory.HEALTH, ArgField("period", ArgType.TEXT, required = false)),
    client,
) {

    override fun describe(args: Args): String = "сколько калорий сжёг за " + Say.period(args.text("period") ?: "today")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val period = args.text("period") ?: "today"
        return speak(client.calories(period, dates.anchor(period, false))) { series ->
            ok("Калорий за " + Say.period(period) + ": " + Say.number(series.total) + " ккал.")
        }
    }
}

/** «Покажи прогресс по весу». */
class HealthWeightTool(
    client: JarvisServerClient,
    private val dates: PeriodDates = PeriodDates(),
) : ServerTool(
    ServerSpecs.read("health.weight", "прогресс по весу", ToolCategory.HEALTH, ArgField("period", ArgType.TEXT, required = false)),
    client,
) {

    override fun describe(args: Args): String = "прогресс по весу"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val period = args.text("period") ?: "month"
        return speak(client.weight(period, dates.anchor(period, false))) { progress ->
            val current = progress.current
            if (current == null) {
                ok("Данных о весе за " + Say.period(period) + " нет.")
            } else {
                val delta = progress.delta ?: 0.0
                val direction = if (delta > 0) "прибавил" else if (delta < 0) "сбросил" else "без изменений"
                ok("Вес сейчас " + Say.number(current) + " кг, за " + Say.period(period) + " " + direction + " " + Say.number(kotlin.math.abs(delta)) + " кг.")
            }
        }
    }
}

/** «Запиши приём воды», «Запиши тренировку: бег 5 км», «Запиши вес 78 кг». */
class HealthAddEntryTool(
    client: JarvisServerClient,
    private val dates: PeriodDates = PeriodDates(),
) : ServerTool(
    ServerSpecs.write(
        "health.add_entry",
        "записать в здоровье",
        ToolCategory.HEALTH,
        ArgField("kind", ArgType.TEXT),
        ArgField("value", ArgType.NUMBER),
        ArgField("unit", ArgType.TEXT, required = false),
        ArgField("note", ArgType.TEXT, required = false),
    ),
    client,
) {

    override fun describe(args: Args): String {
        val kind = args.text("kind") ?: ""
        val value = args.number("value") ?: 0L
        return "записать " + kindTitle(kind) + ": " + value + " " + (args.text("unit") ?: defaultUnit(kind))
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val kind = args.text("kind")?.trim().orEmpty()
        if (kind.isEmpty()) return refuse("Не понял, что записать.", "no_kind")
        val value = args.number("value") ?: return refuse("Не понял значение.", "no_value")
        val unit = args.text("unit")?.trim().orEmpty().ifEmpty { defaultUnit(kind) }
        val note = args.text("note")?.trim().orEmpty()
        val body = Json.obj(
            "kind" to Json.str(kind),
            "value" to Json.num(value.toDouble()),
            "unit" to Json.str(unit),
            "note" to Json.str(note),
            "date" to Json.str(dates.today().toString()),
        )
        return speak(client.post("/api/v1/health/entries", body)) { json ->
            ok("Записал: " + kindTitle(kind) + " — " + value + " " + unit + (if (note.isEmpty()) "" else " (" + note + ")") + ".",
                mapOf("id" to (json.get("id")?.asNum()?.toLong()?.toString() ?: "")))
        }
    }

    private fun defaultUnit(kind: String): String = when (kind) {
        "water" -> "мл"
        "weight" -> "кг"
        "calories" -> "ккал"
        else -> "мин"
    }

    private fun kindTitle(kind: String): String = when (kind) {
        "water" -> "вода"
        "weight" -> "вес"
        "calories" -> "калории"
        "workout" -> "тренировка"
        else -> kind
    }
}

/** «Напомни выпить воды» и «Напомни принять лекарство»: напоминание в приложении. */
class HealthReminderTool(
    client: JarvisServerClient,
    private val reminders: ReminderPort,
    private val clock: Clock = SystemClock,
) : ServerTool(
    ServerSpecs.write(
        "health.reminder",
        "напомнить о здоровье",
        ToolCategory.HEALTH,
        ArgField("kind", ArgType.TEXT),
        ArgField("text", ArgType.TEXT, required = false),
    ),
    client,
) {

    override fun describe(args: Args): String = "напомнить: " + (args.text("text") ?: kindTitle(args.text("kind") ?: ""))

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val kind = args.text("kind")?.trim().orEmpty()
        val text = args.text("text")?.trim().orEmpty().ifEmpty { kindTitle(kind) }
        if (text.isEmpty()) return refuse("Не понял, о чём напомнить.", "no_text")
        val trigger = clock.nowMillis() + HOUR_MILLIS
        val created = reminders.create(trigger, text)
        if (!created) return refuse("Не смог поставить напоминание в телефоне.", "reminder_failed")
        return ok("Напомню через час: " + text + ".")
    }

    private fun kindTitle(kind: String): String = when (kind) {
        "water" -> "выпить воды"
        "medicine" -> "принять лекарство"
        else -> kind
    }

    private companion object {
        const val HOUR_MILLIS = 60L * 60L * 1000L
    }
}

/** «Когда следующий приём у врача». */
class HealthAppointmentTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("health.appointment", "следующий приём у врача", ToolCategory.HEALTH),
    client,
) {

    override fun describe(args: Args): String = "когда следующий приём у врача"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult =
        readJson("/api/v1/health/appointments", mapOf("upcoming" to "true")) { json ->
            val items = json.getArray("items").orEmpty()
            val next = items.minByOrNull { it.getString("at").orEmpty() }
                ?: return@readJson ok("Записей к врачу нет.")
            val doctor = next.getString("doctor") ?: "врач"
            val at = next.getString("at") ?: ""
            val place = next.getString("place")
            ok("Следующий приём: " + doctor + ", " + at + (if (place.isNullOrBlank()) "" else ", " + place) + ".")
        }
}

/** «Сколько калорий в моём завтраке». */
class HealthMealsTool(
    client: JarvisServerClient,
    private val dates: PeriodDates = PeriodDates(),
) : ServerTool(
    ServerSpecs.read("health.meals", "калории за приём пищи", ToolCategory.HEALTH, ArgField("meal_type", ArgType.TEXT, required = false)),
    client,
) {

    override fun describe(args: Args): String = "калории: " + (args.text("meal_type") ?: "завтрак")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val mealType = args.text("meal_type") ?: "breakfast"
        return readJson("/api/v1/health/meals", mapOf("date" to dates.today().toString(), "meal_type" to mealType)) { json ->
            val items = json.getArray("items").orEmpty()
            val total = json.get("total_kcal")?.asNum() ?: items.sumOf { it.get("kcal")?.asNum() ?: 0.0 }
            if (items.isEmpty()) {
                ok("За " + mealTitle(mealType) + " записей нет.")
            } else {
                val names = items.joinToString(", ") { (it.getString("name") ?: "блюдо") + " " + Say.number(it.get("kcal")?.asNum() ?: 0.0) }
                ok("За " + mealTitle(mealType) + ": " + Say.number(total) + " ккал (" + names + ").")
            }
        }
    }

    private fun mealTitle(type: String): String = when (type) {
        "breakfast" -> "завтрак"
        "lunch" -> "обед"
        "dinner" -> "ужин"
        "snack" -> "перекус"
        else -> type
    }
}

/** «Добавь калории: овсянка 300 ккал». */
class HealthAddMealTool(
    client: JarvisServerClient,
    private val dates: PeriodDates = PeriodDates(),
) : ServerTool(
    ServerSpecs.write(
        "health.add_meal",
        "добавить калории",
        ToolCategory.HEALTH,
        ArgField("name", ArgType.TEXT),
        ArgField("kcal", ArgType.NUMBER),
        ArgField("meal_type", ArgType.TEXT, required = false),
    ),
    client,
) {

    override fun describe(args: Args): String =
        "добавить калории: " + (args.text("name") ?: "") + " " + (args.number("kcal") ?: 0L) + " ккал"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val name = args.text("name")?.trim().orEmpty()
        val kcal = args.number("kcal") ?: return refuse("Не понял, сколько калорий.", "no_kcal")
        if (name.isEmpty()) return refuse("Не понял, что съел.", "no_name")
        val body = Json.obj(
            "name" to Json.str(name),
            "kcal" to Json.num(kcal.toDouble()),
            "meal_type" to Json.str(args.text("meal_type") ?: "breakfast"),
            "date" to Json.str(dates.today().toString()),
        )
        return speak(client.post("/api/v1/health/meals", body)) { json ->
            ok("Добавил " + name + ": " + kcal + " ккал.", mapOf("id" to (json.get("id")?.asNum()?.toLong()?.toString() ?: "")))
        }
    }
}

/** «Сколько калорий в овсянке»: оценка по справочнику сервера. */
class HealthFoodEstimateTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("health.food_estimate", "калории в блюде", ToolCategory.HEALTH, ArgField("name", ArgType.TEXT)),
    client,
) {

    override fun describe(args: Args): String = "сколько калорий в «" + (args.text("name") ?: "") + "»"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val name = args.text("name")?.trim().orEmpty()
        if (name.isEmpty()) return refuse("Не понял, какое блюдо.", "no_name")
        return readJson("/api/v1/health/food-estimate", mapOf("name" to name)) { json ->
            if (json.getBool("known") != true) {
                ok("Про «" + name + "» в справочнике ничего нет. Скажи, сколько калорий, и я запишу.")
            } else {
                val kcal = json.get("kcal")?.asNum() ?: 0.0
                val note = json.getString("note")
                ok("В «" + name + "» примерно " + Say.number(kcal) + " ккал" + (if (note.isNullOrBlank()) "" else " (" + note + ")") + ".")
            }
        }
    }
}