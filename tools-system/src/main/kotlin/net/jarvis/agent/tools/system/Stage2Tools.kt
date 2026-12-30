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

/** «Отправь SMS маме: буду в 8»: внешнее действие, уровень 3. */
class SmsSendTool(
    private val contacts: ContactDirectory,
    private val sender: SmsSender,
) : Tool {

    private var sent: SentSms? = null

    override val spec = ToolSpec(
        id = "sms.send",
        title = "отправить SMS",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("name", ArgType.TEXT),
            ArgField("nameKey", ArgType.TEXT),
            ArgField("text", ArgType.TEXT),
        ),
        level = { _, _ -> 3 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String =
        "отправить SMS «" + (args.text("name") ?: "") + "»: " + (args.text("text") ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val name = args.text("name")?.trim().orEmpty()
        val text = args.text("text")?.trim().orEmpty()
        val nameKey = args.text("nameKey")?.trim().orEmpty().ifEmpty { name.lowercase() }
        if (name.isEmpty() || text.isEmpty()) {
            return ToolResult(ok = false, message = "Не понял, кому и что отправить.", failure = "no_args")
        }
        val lookup = contacts.find(nameKey)
        if (lookup is ContactLookup.NoPermission) {
            return ToolResult(
                ok = false,
                message = "Нет доступа к контактам. Выдай разрешение в настройках приложения.",
                failure = "permission:contacts",
            )
        }
        if (lookup is ContactLookup.Failed) {
            return ToolResult(
                ok = false,
                message = "Не смог посмотреть контакты: " + lookup.reason + ".",
                failure = "contacts_failed",
            )
        }
        val found = (lookup as ContactLookup.Found).contacts
        if (found.isEmpty()) {
            return ToolResult(ok = false, message = "Не нашёл контакт «" + name + "».", failure = "contact_not_found")
        }
        if (found.size > 1) {
            return ToolResult(ok = false, message = "Подходит несколько контактов — скажи точнее.", failure = "ambiguous")
        }
        val contact = found[0]
        return when (val result = sender.send(contact.number, text)) {
            SmsResult.Sent -> {
                sent = SentSms(contact.number, text)
                ToolResult(
                    ok = true,
                    message = "Отправил SMS «" + contact.name + "»: " + text + ".",
                    data = mapOf("name" to contact.name, "number" to contact.number),
                )
            }
            is SmsResult.NeedsPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на отправку SMS. Выдай его в настройках приложения.",
                failure = "permission:" + result.permission,
            )
            is SmsResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось отправить SMS: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Проверяем по данным: система приняла именно это сообщение. */
    override suspend fun verify(args: Args): Boolean {
        val expected = sent ?: return false
        return sender.lastSent() == expected
    }
}

/** «Где ближайший банкомат»: чтение, уровень 0, нужна сеть. */
class AtmTool(private val places: PlacesService) : Tool {

    private var answered: Boolean = false

    override val spec = ToolSpec(
        id = "places.atm",
        title = "ближайший банкомат",
        category = ToolCategory.NAVIGATION,
        args = ArgsSchema.of(ArgField("limit", ArgType.NUMBER, required = false)),
        level = { _, _ -> 0 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "ближайшие банкоматы"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val limit = (args.number("limit") ?: DEFAULT_LIMIT).toInt().coerceIn(1, 5)
        return when (val result = places.nearestAtms(limit)) {
            is PlacesResult.Found -> {
                answered = true
                if (result.places.isEmpty()) {
                    ToolResult(ok = true, message = "Рядом банкоматов не нашёл.")
                } else {
                    val text = result.places.joinToString("; ") { place ->
                        place.name + " — " + distance(place.distanceMeters)
                    }
                    ToolResult(
                        ok = true,
                        message = "Ближайшие банкоматы: " + text + ".",
                        data = mapOf("count" to result.places.size.toString()),
                    )
                }
            }
            PlacesResult.NothingFound -> {
                answered = true
                ToolResult(ok = true, message = "Рядом банкоматов не нашёл.")
            }
            PlacesResult.NoLocation -> ToolResult(
                ok = false,
                message = "Не знаю, где ты: нет координат.",
                failure = "no_location",
            )
            PlacesResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на геолокацию. Выдай его в настройках приложения.",
                failure = "permission:location",
            )
            PlacesResult.Offline -> ToolResult(
                ok = false,
                message = "Без сети банкоматы не найти.",
                failure = "offline",
            )
            is PlacesResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось найти банкоматы: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Сервис ответил: либо списком, либо честным «рядом нет». */
    override suspend fun verify(args: Args): Boolean = answered

    private fun distance(meters: Int): String =
        if (meters < 1_000) {
            meters.toString() + " м"
        } else {
            String.format(Locale.forLanguageTag("ru"), "%.1f км", meters / 1_000.0)
        }

    private companion object {
        const val DEFAULT_LIMIT = 3L
    }
}

/** «Покажи часовой пояс города»: чтение, уровень 0, без сети. */
class TimeZoneTool(private val clock: WorldClock) : Tool {

    override val spec = ToolSpec(
        id = "time.zone",
        title = "часовой пояс города",
        category = ToolCategory.INFO,
        args = ArgsSchema.of(ArgField("city", ArgType.TEXT)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "часовой пояс города " + (args.text("city") ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val city = args.text("city")?.trim()
            ?: return ToolResult(ok = false, message = "Не понял, какой город.", failure = "no_city")
        val found = clock.lookup(city)
            ?: return ToolResult(ok = false, message = "Не знаю город «" + city + "».", failure = "unknown_city")
        val zone = try {
            ZoneId.of(found.zoneId)
        } catch (e: Exception) {
            return ToolResult(
                ok = false,
                message = "Не знаю часовой пояс города «" + city + "».",
                failure = "unknown_zone",
            )
        }
        val there = ZonedDateTime.now(zone)
        val here = ZonedDateTime.now()
        val hours = (there.offset.totalSeconds - here.offset.totalSeconds) / 3600
        val difference = when {
            hours == 0 -> "как у тебя"
            hours > 0 -> "на " + hours + " ч больше твоего"
            else -> "на " + abs(hours) + " ч меньше твоего"
        }
        val offset = offsetText(there.offset.totalSeconds)
        val time = String.format(Locale.forLanguageTag("ru"), "%02d:%02d", there.hour, there.minute)
        return ToolResult(
            ok = true,
            message = "Город " + found.city + ": часовой пояс " + offset + ", сейчас " + time + " (" + difference + ").",
            data = mapOf("city" to found.city, "zone" to found.zoneId, "offset" to offset, "time" to time),
        )
    }

    override suspend fun verify(args: Args): Boolean = args.text("city")?.let { clock.lookup(it) } != null

    private fun offsetText(totalSeconds: Int): String {
        val minutes = totalSeconds / 60
        val sign = if (minutes < 0) "-" else "+"
        val absolute = abs(minutes)
        val hours = absolute / 60
        val rest = absolute % 60
        return if (rest == 0) {
            "UTC" + sign + hours
        } else {
            "UTC" + sign + hours + ":" + String.format(Locale.forLanguageTag("ru"), "%02d", rest)
        }
    }
}

/** «Покажи подключённые устройства»: чтение, уровень 0. */
class ConnectedDevicesTool(private val reader: ConnectedDevicesReader) : Tool {

    private var answered: Boolean = false

    override val spec = ToolSpec(
        id = "device.connected",
        title = "подключённые устройства",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "подключённые устройства"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val result = reader.read()
        return when (result) {
            is DevicesResult.Devices -> {
                answered = true
                if (result.devices.isEmpty()) {
                    ToolResult(ok = true, message = "Сейчас ничего не подключено.")
                } else {
                    val text = result.devices.joinToString(", ") { device ->
                        device.name + " (" + kindTitle(device.kind) + ")"
                    }
                    ToolResult(
                        ok = true,
                        message = "Подключено: " + text + ".",
                        data = mapOf("count" to result.devices.size.toString()),
                    )
                }
            }
            is DevicesResult.NeedsPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на Bluetooth. Выдай его в настройках приложения.",
                failure = "permission:" + result.permission,
            )
            is DevicesResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось прочитать устройства: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Система ответила списком: пустой список тоже честный ответ. */
    override suspend fun verify(args: Args): Boolean = answered

    private fun kindTitle(kind: String): String = when (kind) {
        "bluetooth" -> "Bluetooth"
        "usb" -> "USB"
        else -> kind
    }
}
