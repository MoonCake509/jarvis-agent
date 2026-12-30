package net.jarvis.agent.tools.server

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import net.jarvis.agent.server.JarvisServerClient
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** «Покажи расписание рейсов»: только то, что владелец добавил сам. */
class TravelFlightsTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("travel.flights", "расписание рейсов", ToolCategory.TRAVEL),
    client,
) {

    override fun describe(args: Args): String = "показать расписание рейсов"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult = readJson("/api/v1/travel/flights") { json ->
        val items = json.getArray("items").orEmpty()
        if (items.isEmpty()) {
            ok("Расписание не загружено: рейсов в списке нет. Добавь рейс, и я покажу расписание.")
        } else {
            val text = items.joinToString("; ") { item ->
                (item.getString("flight") ?: "рейс") + " " + (item.getString("from") ?: "") + " → " +
                    (item.getString("to") ?: "") + ", вылет " + (item.getString("departure") ?: "")
            }
            ok("Рейсов: " + items.size + ". " + text + ".")
        }
    }
}

/** «Когда вылет»: ближайший рейс из списка. */
class TravelDepartureTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("travel.departure", "когда вылет", ToolCategory.TRAVEL),
    client,
) {

    override fun describe(args: Args): String = "когда вылет"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult = readJson("/api/v1/travel/flights") { json ->
        val items = json.getArray("items").orEmpty()
        val next = items.minByOrNull { it.getString("departure").orEmpty() }
            ?: return@readJson ok("Расписание не загружено: рейсов в списке нет.")
        ok(
            "Вылет " + (next.getString("flight") ?: "рейса") + " " + (next.getString("from") ?: "") + " → " +
                (next.getString("to") ?: "") + ": " + (next.getString("departure") ?: "время не указано") + ".",
        )
    }
}

/** «Забронируй отель»: честный отказ, механизма нет. */
class TravelBookHotelTool : Tool {

    override val spec = ToolSpec(
        id = "travel.book_hotel",
        title = "забронировать отель",
        category = ToolCategory.TRAVEL,
        args = ArgsSchema.of(ArgField("city", ArgType.TEXT, required = false)),
        level = { _, _ -> 3 },
        offline = true,
    )

    override fun describe(args: Args): String = "забронировать отель" + (args.text("city")?.let { " в «" + it + "»" } ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult = ToolResult(
        ok = false,
        message = "Бронирование отеля не подключено: агент не может купить или забронировать. Открой приложение сам, я подскажу шаги.",
        failure = "not_implemented",
    )

    override suspend fun verify(args: Args): Boolean = true
}

/** «Купи билет»: честный отказ, механизма нет. */
class TravelBuyTicketTool : Tool {

    override val spec = ToolSpec(
        id = "travel.buy_ticket",
        title = "купить билет",
        category = ToolCategory.TRAVEL,
        args = ArgsSchema.of(ArgField("destination", ArgType.TEXT, required = false)),
        level = { _, _ -> 3 },
        offline = true,
    )

    override fun describe(args: Args): String = "купить билет"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult = ToolResult(
        ok = false,
        message = "Покупку билетов не подключил: оплату делает владелец. Открой приложение сам, я подскажу шаги.",
        failure = "not_implemented",
    )

    override suspend fun verify(args: Args): Boolean = true
}

/** «Собери список вещей в поездку»: список собирает сервер. */
class TravelPackingTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read(
        "travel.packing",
        "список вещей в поездку",
        ToolCategory.TRAVEL,
        ArgField("destination", ArgType.TEXT, required = false),
        ArgField("days", ArgType.NUMBER, required = false),
    ),
    client,
) {

    override fun describe(args: Args): String = "собрать список вещей в поездку"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val destination = args.text("destination")?.trim().orEmpty()
        val days = args.number("days") ?: 3L
        val body = Json.obj(
            "destination" to Json.str(destination.ifEmpty { "поездка" }),
            "days" to Json.num(days.toDouble()),
        )
        return speak(client.post("/api/v1/travel/packing", body)) { json ->
            val items = json.getArray("items").orEmpty()
            if (items.isEmpty()) {
                ok("Список вещей собрать не удалось: сервер вернул пустой список.")
            } else {
                val text = items.take(12).joinToString(", ") { item ->
                    val name = item.getString("name") ?: "вещь"
                    val qty = item.get("qty")?.asNum()?.toInt() ?: 1
                    if (qty > 1) name + " ×" + qty else name
                }
                ok("Список вещей на " + days + " дн.: " + text + ".")
            }
        }
    }
}

/** «Напомни за день до вылета»: дата с сервера, напоминание — в приложении. */
class TravelRemindDepartureTool(
    client: JarvisServerClient,
    private val reminders: ReminderPort,
    private val clock: Clock = SystemClock,
) : ServerTool(
    ServerSpecs.write("travel.remind_departure", "напомнить за день до вылета", ToolCategory.TRAVEL),
    client,
) {

    override fun describe(args: Args): String = "напомнить за день до вылета"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult = readJson("/api/v1/travel/flights") { json ->
        val items = json.getArray("items").orEmpty()
        val next = items.minByOrNull { it.getString("departure").orEmpty() }
            ?: return@readJson refuse("Расписание не загружено: не знаю, когда вылет.", "no_flights")
        val departure = next.getString("departure").orEmpty()
        val trigger = triggerMillis(departure)
        val flight = next.getString("flight") ?: "рейс"
        val created = reminders.create(trigger, "завтра вылет " + flight)
        if (!created) {
            refuse("Не смог поставить напоминание в телефоне.", "reminder_failed")
        } else {
            ok("Напомню за день до вылета " + flight + " (" + departure + ").")
        }
    }

    private fun triggerMillis(departure: String): Long {
        val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(clock.nowMillis()), ZoneId.systemDefault())
        val parsed = runCatching { LocalDateTime.parse(departure) }.getOrNull()
        val moment = if (parsed == null) {
            now.plusDays(1).withHour(9).withMinute(0).withSecond(0).withNano(0)
        } else {
            parsed.minusDays(1).withHour(9).withMinute(0).withSecond(0).withNano(0)
        }
        return moment.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
}