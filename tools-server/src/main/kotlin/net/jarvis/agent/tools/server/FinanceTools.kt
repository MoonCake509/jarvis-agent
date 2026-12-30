package net.jarvis.agent.tools.server

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.server.JarvisServerClient
import net.jarvis.agent.server.ServerResult
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** «Покажи финансы за последний месяц»: сводка и экран аналитики. */
class FinanceShowTool(
    client: JarvisServerClient,
    private val opener: ScreenOpener,
) : ServerTool(
    ServerSpecs.read(
        "finance.show",
        "показать финансы",
        ToolCategory.FINANCE,
        ArgField("period", ArgType.TEXT, required = false),
        ArgField("previous", ArgType.FLAG, required = false),
    ),
    client,
) {

    override fun describe(args: Args): String = "показать финансы за " + Say.period(args.text("period") ?: "month")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val period = args.text("period") ?: "month"
        val previous = args.flag("previous") ?: false
        return speak(client.financeSummary(period, PeriodAnchor.anchor(period, previous))) { summary ->
            opener.open(ScreenOpener.FINANCE)
            ok(
                "Финансы за " + summary.label.ifBlank { Say.period(period) } + ": расходов " +
                    Say.money(summary.total) + ", операций " + summary.count + ".",
                mapOf("screen" to ScreenOpener.FINANCE, "total" to summary.total.toString(), "count" to summary.count.toString()),
            )
        }
    }
}

/** «Сколько я потратил на кафе за неделю» и «Сколько я потратил вчера». */
class FinanceSpentTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read(
        "finance.spent",
        "сколько потрачено",
        ToolCategory.FINANCE,
        ArgField("period", ArgType.TEXT, required = false),
        ArgField("category", ArgType.TEXT, required = false),
        ArgField("previous", ArgType.FLAG, required = false),
    ),
    client,
) {

    override fun describe(args: Args): String {
        val category = args.text("category")
        val period = Say.period(args.text("period") ?: "month")
        return if (category.isNullOrBlank()) "сколько потрачено за " + period else "сколько потрачено на «" + category + "» за " + period
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val period = args.text("period") ?: "month"
        val previous = args.flag("previous") ?: false
        val category = args.text("category")?.trim().orEmpty()
        return speak(client.financeSummary(period, PeriodAnchor.anchor(period, previous))) { summary ->
            if (category.isEmpty()) {
                ok("За " + Say.period(period) + " потрачено " + Say.money(summary.total) + ".")
            } else {
                val found = summary.byCategory.firstOrNull { NameMatch.matches(it.category, category) }
                if (found == null) {
                    ok("На «" + category + "» за " + Say.period(period) + " трат не было.")
                } else {
                    ok("На «" + found.category + "» за " + Say.period(period) + " потрачено " + Say.money(found.amount) + ".")
                }
            }
        }
    }

}

/** «Покажи расходы по категориям». */
class FinanceCategoriesTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("finance.categories", "расходы по категориям", ToolCategory.FINANCE, ArgField("period", ArgType.TEXT, required = false)),
    client,
) {

    override fun describe(args: Args): String = "показать расходы по категориям"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val period = args.text("period") ?: "month"
        return speak(client.financeSummary(period)) { summary ->
            if (summary.byCategory.isEmpty()) {
                ok("За " + Say.period(period) + " расходов по категориям нет.")
            } else {
                val top = summary.byCategory.sortedByDescending { it.amount }.take(5)
                val text = top.joinToString("; ") { it.category + " — " + Say.money(it.amount) }
                ok("Расходы по категориям за " + Say.period(period) + ": " + text + ".")
            }
        }
    }
}

/** «Сравни расходы с прошлым месяцем». */
class FinanceCompareTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("finance.compare", "сравнить расходы", ToolCategory.FINANCE, ArgField("period", ArgType.TEXT, required = false)),
    client,
) {

    override fun describe(args: Args): String = "сравнить расходы с прошлым периодом"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val period = args.text("period") ?: "month"
        return readJson("/api/v1/finance/compare", mapOf("period" to period)) { json ->
            val current = json.get("current")?.get("total")?.asNum() ?: 0.0
            val previous = json.get("previous")?.get("total")?.asNum() ?: 0.0
            val delta = json.get("delta")?.get("total")?.asNum() ?: (current - previous)
            val direction = if (delta > 0) "больше" else if (delta < 0) "меньше" else "столько же"
            ok(
                "За " + Say.period(period) + " потрачено " + Say.money(current) + ", за прошлый период — " +
                    Say.money(previous) + ": на " + Say.money(kotlin.math.abs(delta)) + " " + direction + ".",
            )
        }
    }
}

/** «Какие подписки у меня активны». */
class FinanceSubscriptionsTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("finance.subscriptions", "активные подписки", ToolCategory.FINANCE),
    client,
) {

    override fun describe(args: Args): String = "показать активные подписки"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult = readJson("/api/v1/finance/subscriptions") { json ->
        val active = json.getArray("items").orEmpty().filter { it.getBool("active") ?: true }
        if (active.isEmpty()) {
            ok("Активных подписок нет.")
        } else {
            val text = active.joinToString("; ") { item ->
                (item.getString("name") ?: "подписка") + " — " + Say.money(item.get("amount")?.asNum() ?: 0.0) +
                    (item.getString("next_charge")?.let { " с " + it } ?: "")
            }
            ok("Активных подписок: " + active.size + ". " + text + ".")
        }
    }
}

/** «Сколько осталось до зарплаты». */
class FinanceUntilSalaryTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("finance.until_salary", "до зарплаты", ToolCategory.FINANCE),
    client,
) {

    override fun describe(args: Args): String = "сколько осталось до зарплаты"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult = readJson("/api/v1/finance/until-salary") { json ->
        val days = json.get("days_left")?.asNum()?.toInt() ?: 0
        val left = json.get("left")?.asNum() ?: 0.0
        val daily = json.get("daily_budget")?.asNum() ?: 0.0
        val date = json.getString("next_salary_date") ?: ""
        ok(
            "До зарплаты " + days + " дн. (следующая — " + date + "). Осталось " + Say.money(left) +
                ", это по " + Say.money(daily) + " в день.",
        )
    }
}

/** «Когда платить за интернет». */
class FinanceBillDueTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("finance.bill_due", "когда платить по счёту", ToolCategory.FINANCE, ArgField("name", ArgType.TEXT)),
    client,
) {

    override fun describe(args: Args): String = "когда платить: " + (args.text("name") ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val name = args.text("name")?.trim().orEmpty()
        return readJson("/api/v1/finance/bills") { json ->
            val bills = json.getArray("items").orEmpty()
            val found = bills.firstOrNull { NameMatch.matches(it.getString("name").orEmpty(), name) }
                ?: return@readJson refuse("Счёта «" + name + "» в списке нет.", "bill_not_found")
            val due = found.getString("due_date") ?: ""
            val amount = found.get("amount")?.asNum() ?: 0.0
            val paid = found.getBool("paid") ?: false
            if (paid) {
                ok("Счёт «" + name + "» уже оплачен.")
            } else {
                ok("Счёт «" + name + "» на " + Say.money(amount) + " платить " + due + ".")
            }
        }
    }

}

/** «Превысил ли я бюджет на еду». */
class FinanceBudgetCheckTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("finance.budget_check", "проверить бюджет", ToolCategory.FINANCE, ArgField("category", ArgType.TEXT)),
    client,
) {

    override fun describe(args: Args): String = "проверить бюджет на «" + (args.text("category") ?: "") + "»"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val category = args.text("category")?.trim().orEmpty()
        return readJson("/api/v1/finance/budget") { json ->
            val items = json.getArray("items").orEmpty()
            val found = items.firstOrNull { NameMatch.matches(it.getString("category").orEmpty(), category) }
                ?: return@readJson refuse("Лимит на «" + category + "» не задан.", "budget_not_set")
            val limit = found.get("limit")?.asNum() ?: 0.0
            val spent = found.get("spent")?.asNum() ?: 0.0
            val remaining = found.get("remaining")?.asNum() ?: (limit - spent)
            if (found.getBool("exceeded") == true || remaining < 0) {
                ok("Бюджет на «" + category + "» превышен: потрачено " + Say.money(spent) + " при лимите " + Say.money(limit) + ".")
            } else {
                ok("Бюджет на «" + category + "» не превышен: потрачено " + Say.money(spent) + " из " + Say.money(limit) + ", осталось " + Say.money(remaining) + ".")
            }
        }
    }
}

/** «Сколько я отложил за год». */
class FinanceSavingsTool(
    client: JarvisServerClient,
    private val clock: Clock = SystemClock,
) : ServerTool(
    ServerSpecs.read("finance.savings", "сколько отложено", ToolCategory.FINANCE, ArgField("year", ArgType.NUMBER, required = false)),
    client,
) {

    override fun describe(args: Args): String = "сколько отложено за год"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val year = args.number("year") ?: yearNow()
        return readJson("/api/v1/finance/savings", mapOf("year" to year.toString())) { json ->
            val total = json.get("total")?.asNum() ?: 0.0
            val months = json.getArray("by_month").orEmpty().size
            ok("За " + year + " год отложено " + Say.money(total) + (if (months > 0) " за " + months + " мес." else "") + ".")
        }
    }

    private fun yearNow(): Long =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(clock.nowMillis()), ZoneId.systemDefault()).year.toLong()
}

/** «Напомни оплатить счёт»: дата из сервера, напоминание — в приложении. */
class FinanceRemindBillTool(
    client: JarvisServerClient,
    private val reminders: ReminderPort,
    private val clock: Clock = SystemClock,
) : ServerTool(
    ServerSpecs.write("finance.remind_bill", "напомнить оплатить счёт", ToolCategory.FINANCE, ArgField("name", ArgType.TEXT, required = false)),
    client,
) {

    override fun describe(args: Args): String {
        val name = args.text("name")
        return if (name.isNullOrBlank()) "напомнить оплатить счёт" else "напомнить оплатить «" + name + "»"
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val name = args.text("name")?.trim().orEmpty()
        return readJson("/api/v1/finance/bills") { json ->
            val bills = json.getArray("items").orEmpty().filter { it.getBool("paid") != true }
            val found = if (name.isEmpty()) {
                bills.minByOrNull { it.getString("due_date").orEmpty() }
            } else {
                bills.firstOrNull { NameMatch.matches(it.getString("name").orEmpty(), name) }
            } ?: return@readJson refuse("Не нашёл неоплаченных счетов. Скажи, за что напомнить.", "bill_not_found")
            val title = found.getString("name") ?: "счёт"
            val due = found.getString("due_date") ?: ""
            val trigger = triggerMillis(due)
            val created = reminders.create(trigger, "оплатить " + title)
            if (!created) {
                refuse("Не смог поставить напоминание в телефоне.", "reminder_failed")
            } else {
                ok("Напомню " + due + ": оплатить «" + title + "».")
            }
        }
    }

    private fun triggerMillis(due: String): Long {
        val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(clock.nowMillis()), ZoneId.systemDefault())
        val date = runCatching { LocalDate.parse(due) }.getOrNull()
        val moment = if (date == null || date.isBefore(now.toLocalDate())) {
            now.plusDays(1).withHour(10).withMinute(0).withSecond(0).withNano(0)
        } else {
            date.atTime(10, 0)
        }
        return moment.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
}

/** «Добавь расход вручную: 500 рублей, такси». */
class FinanceAddExpenseTool(
    client: JarvisServerClient,
    private val clock: Clock = SystemClock,
) : ServerTool(
    ServerSpecs.write(
        "finance.add_expense",
        "добавить расход",
        ToolCategory.FINANCE,
        ArgField("amount", ArgType.NUMBER),
        ArgField("category", ArgType.TEXT, required = false),
        ArgField("description", ArgType.TEXT, required = false),
    ),
    client,
) {

    override fun describe(args: Args): String {
        val amount = args.number("amount") ?: 0L
        val category = args.text("category")
        return "добавить расход " + amount + " рублей" + (if (category.isNullOrBlank()) "" else " на «" + category + "»")
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val amount = args.number("amount") ?: return refuse("Не понял сумму расхода.", "no_amount")
        if (amount <= 0) return refuse("Сумма расхода должна быть больше нуля.", "bad_amount")
        val category = args.text("category")?.trim().orEmpty()
        val description = args.text("description")?.trim().orEmpty()
        val today = LocalDateTime.ofInstant(Instant.ofEpochMilli(clock.nowMillis()), ZoneId.systemDefault()).toLocalDate().toString()
        val body = Json.obj(
            "amount" to Json.num(-amount.toDouble()),
            "currency" to Json.str("RUB"),
            "category" to Json.str(category.ifEmpty { "прочее" }),
            "description" to Json.str(description.ifEmpty { category }),
            "date" to Json.str(today),
        )
        return speak(client.post("/api/v1/finance/transactions", body)) { json ->
            ok(
                "Добавил расход " + Say.money(amount.toDouble()) + (if (category.isEmpty()) "" else " на «" + category + "»") + ".",
                mapOf("id" to (json.get("id")?.asNum()?.toLong()?.toString() ?: "")),
            )
        }
    }
}

/** «Импортируй выписку»: CSV из выбранного файла уходит на сервер. */
class FinanceImportTool(
    client: JarvisServerClient,
    private val statements: StatementSource,
) : ServerTool(
    ServerSpecs.write("finance.import", "импортировать выписку", ToolCategory.FINANCE),
    client,
) {

    override fun describe(args: Args): String = "импортировать выписку из файла"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val csv = statements.read()
            ?: return refuse(
                "Файл выписки не выбран. Открой «Настройки → Выписка» и выбери CSV-файл банка.",
                "no_statement",
            )
        if (csv.isBlank()) {
            return refuse("Файл выписки пуст. Выбери другой файл.", "empty_statement")
        }
        return speak(client.postText("/api/v1/finance/import?format=csv", csv, "text/csv; charset=utf-8")) { json ->
            val imported = json.get("imported")?.asNum()?.toInt() ?: 0
            val duplicates = json.get("duplicates")?.asNum()?.toInt() ?: 0
            val skipped = json.get("skipped")?.asNum()?.toInt() ?: 0
            ok(
                "Выписка загружена: операций " + imported + ", повторов " + duplicates + ", пропущено " + skipped + ".",
                mapOf("imported" to imported.toString()),
            )
        }
    }
}

/** Вспомогательное: элемент списка операций как текст. */
internal fun transactionLine(item: JsonValue): String {
    val amount = item.get("amount")?.asNum() ?: 0.0
    val category = item.getString("category") ?: "прочее"
    val date = item.getString("date") ?: ""
    return date + " " + category + " " + Say.money(kotlin.math.abs(amount))
}