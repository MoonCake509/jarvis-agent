package net.jarvis.agent.tools.system

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** «Где я сейчас». */
class LocationTool(private val location: LocationProvider) : Tool {

    private var last: LocationFix? = null

    override val spec = ToolSpec(
        id = "location.where",
        title = "где я",
        category = ToolCategory.NAVIGATION,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "где я сейчас"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        return when (val result = location.current()) {
            is LocationResult.Fix -> {
                last = result.fix
                val fix = result.fix
                ToolResult(
                    ok = true,
                    message = "Ты примерно здесь: широта " + coord(fix.latitude) +
                        ", долгота " + coord(fix.longitude) +
                        ", точность " + fix.accuracyMeters.roundToInt() + " метров.",
                    data = mapOf(
                        "latitude" to fix.latitude.toString(),
                        "longitude" to fix.longitude.toString(),
                        "accuracy" to fix.accuracyMeters.toString(),
                    ),
                )
            }
            is LocationResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на геолокацию. Выдай его в настройках приложения.",
                failure = "permission:location",
            )
            is LocationResult.Unavailable -> ToolResult(
                ok = false,
                message = "Не смог определить место: телефон не дал координат.",
                failure = "unavailable",
            )
            is LocationResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось определить место: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean = last != null

    private fun coord(value: Double): String =
        String.format(Locale.forLanguageTag("ru"), "%.5f", value)
}

/** «Построй маршрут домой»: адрес дома агент не хранит, поэтому открывает карты. */
class RouteHomeTool(private val navigator: Navigator) : Tool {

    private var opened = false

    override val spec = ToolSpec(
        id = "nav.route_home",
        title = "маршрут домой",
        category = ToolCategory.NAVIGATION,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "построить маршрут домой"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        return when (val result = navigator.routeHome()) {
            is LaunchResult.Opened -> {
                opened = true
                ToolResult(ok = true, message = "Открыл навигатор: маршрут домой.")
            }
            is LaunchResult.Manual -> ToolResult(
                ok = false,
                message = "Сам маршрут не строю: " + result.reason + ". Открыл карты — выбери адрес дома.",
                failure = "manual",
            )
            is LaunchResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось открыть навигатор: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean = opened
}

/** Расшифровка кода погоды WMO (open-meteo). */
object WeatherCodes {
    fun title(code: Int): String = when (code) {
        0 -> "ясно"
        1 -> "почти ясно"
        2 -> "переменная облачность"
        3 -> "пасмурно"
        45, 48 -> "туман"
        51, 53, 55 -> "морось"
        56, 57 -> "ледяная морось"
        61, 63, 65 -> "дождь"
        66, 67 -> "ледяной дождь"
        71, 73, 75 -> "снег"
        77 -> "снежная крупа"
        80, 81, 82 -> "ливень"
        85, 86 -> "снегопад"
        95 -> "гроза"
        96, 99 -> "гроза с градом"
        else -> "погода не описана"
    }
}

/** «Какая погода сегодня», «будет ли дождь завтра», «какая погода в городе». */
class WeatherTool(private val weather: WeatherService) : Tool {

    private var last: WeatherResult.Forecast? = null

    override val spec = ToolSpec(
        id = "weather.current",
        title = "погода",
        category = ToolCategory.INFO,
        args = ArgsSchema.of(
            ArgField("dayOffset", ArgType.NUMBER, required = false),
            ArgField("city", ArgType.TEXT, required = false),
            ArgField("rain", ArgType.FLAG, required = false),
        ),
        level = { _, _ -> 0 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val city = args.text("city")
        val where = if (city.isNullOrEmpty()) "" else " в городе " + city
        return "погода" + where + " " + dayTitle(args.number("dayOffset") ?: 0L)
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val dayOffset = ((args.number("dayOffset") ?: 0L).toInt()).coerceIn(0, 2)
        val city = args.text("city")?.trim()?.ifEmpty { null }
        return when (val result = weather.forecast(city, dayOffset)) {
            is WeatherResult.Forecast -> {
                last = result
                val day = result.day
                val where = if (result.city.isEmpty()) "здесь" else "в городе " + result.city
                val message = StringBuilder("Погода " + where + " " + dayTitle(dayOffset.toLong()) + ": ")
                    .append(WeatherCodes.title(day.code))
                    .append(", днём ").append(day.temperatureMaxC.roundToInt()).append(" градусов")
                    .append(", ночью ").append(day.temperatureMinC.roundToInt())
                    .append(", ветер ").append(day.windKmh.roundToInt()).append(" км/ч.")
                if (args.flag("rain") == true) {
                    message.append(" Осадков ").append(String.format(Locale.forLanguageTag("ru"), "%.1f", day.precipitationMm))
                        .append(" мм — ")
                        .append(if (day.precipitationMm > 0.1) "дождь будет." else "дождя не будет.")
                }
                ToolResult(
                    ok = true,
                    message = message.toString(),
                    data = mapOf(
                        "city" to result.city,
                        "code" to day.code.toString(),
                        "precipitation" to day.precipitationMm.toString(),
                    ),
                )
            }
            is WeatherResult.NoLocation -> ToolResult(
                ok = false,
                message = "Не знаю, где ты: нет координат. Назови город.",
                failure = "no_location",
            )
            is WeatherResult.UnknownCity -> ToolResult(
                ok = false,
                message = "Не нашёл город «" + result.city + "».",
                failure = "unknown_city",
            )
            is WeatherResult.Offline -> ToolResult(
                ok = false,
                message = "Без сети погоду не узнать.",
                failure = "offline",
            )
            is WeatherResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось узнать погоду: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean = last != null

    private fun dayTitle(offset: Long): String = when (offset) {
        0L -> "сегодня"
        1L -> "завтра"
        else -> "послезавтра"
    }
}

/** «Сколько сейчас времени в Лондоне». */
class WorldClockTool(private val clock: WorldClock) : Tool {

    override val spec = ToolSpec(
        id = "time.city",
        title = "время в городе",
        category = ToolCategory.INFO,
        args = ArgsSchema.of(ArgField("city", ArgType.TEXT)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "время в городе " + (args.text("city") ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val city = args.text("city")?.trim()
            ?: return ToolResult(ok = false, message = "Не понял, какой город.", failure = "no_city")
        val found = clock.lookup(city)
            ?: return ToolResult(
                ok = false,
                message = "Не знаю город «" + city + "». Назови крупный город.",
                failure = "unknown_city",
            )
        val there = try {
            ZonedDateTime.now(ZoneId.of(found.zoneId))
        } catch (e: Exception) {
            return ToolResult(
                ok = false,
                message = "Не знаю часовой пояс города «" + city + "».",
                failure = "unknown_zone",
            )
        }
        val here = ZonedDateTime.now()
        val hours = (there.offset.totalSeconds - here.offset.totalSeconds) / 3600
        val tail = when {
            hours == 0 -> " (как у тебя)"
            hours > 0 -> " (на " + hours + " ч больше твоего)"
            else -> " (на " + abs(hours) + " ч меньше твоего)"
        }
        val time = String.format(Locale.forLanguageTag("ru"), "%02d:%02d", there.hour, there.minute)
        return ToolResult(
            ok = true,
            message = "В городе " + found.city + " сейчас " + time + tail + ".",
            data = mapOf("city" to found.city, "zone" to found.zoneId, "time" to time),
        )
    }

    override suspend fun verify(args: Args): Boolean = args.text("city")?.let { clock.lookup(it) } != null
}
