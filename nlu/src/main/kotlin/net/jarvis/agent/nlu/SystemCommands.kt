package net.jarvis.agent.nlu

import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Системные команды блока 2: переключатели, «не беспокоить», память и версия,
 * настройки, приложения, контакты, уведомления, медиа, камера, навигация,
 * погода, время в городе и календарь.
 */
internal object SystemCommands {

    private class Toggle(val toolId: String, val pattern: Regex)

    private val toggles = listOf(
        Toggle("bluetooth.set", Regex("^(включи|выключи|отключи)\\s+(?:bluetooth|блютуз|блютус)(?:\\s|$)")),
        Toggle("airplane.set", Regex("^(включи|выключи|отключи)\\s+режим\\s+полета(?:\\s|$)")),
        Toggle("hotspot.set", Regex("^(включи|выключи|отключи)\\s+(?:точку\\s+доступа|раздачу\\s+интернета)(?:\\s|$)")),
        Toggle("nfc.set", Regex("^(включи|выключи|отключи)\\s+nfc(?:\\s|$)")),
        Toggle("location.set", Regex("^(включи|выключи|отключи)\\s+(?:геолокацию|геопозицию)(?:\\s|$)")),
        Toggle("battery_saver.set", Regex("^(включи|выключи|отключи)\\s+энергосбережение(?:\\s|$)")),
        Toggle("dark_theme.set", Regex("^(включи|выключи|отключи)\\s+темную\\s+тему(?:\\s|$)")),
    )

    private val dnd = Regex("^(включи|выключи|отключи)\\s+(?:режим\\s+)?не\\s+беспокоить(?:\\s+(.*))?$")

    /** «Включи или выключи X»: направление не названо — агент переспрашивает. */
    private val eitherWay = Regex("^включи\\s+или\\s+выключи\\s+(.+)$")

    private val eitherWayNames = mapOf(
        "wifi" to "Wi-Fi",
        "bluetooth" to "Bluetooth",
        "блютуз" to "Bluetooth",
        "блютус" to "Bluetooth",
        "режим полета" to "режим полёта",
        "точку доступа" to "точку доступа",
        "раздачу интернета" to "точку доступа",
        "nfc" to "NFC",
        "геолокацию" to "геолокацию",
        "геопозицию" to "геолокацию",
        "энергосбережение" to "энергосбережение",
        "темную тему" to "тёмную тему",
        "автоповорот" to "автоповорот",
        "автоповорот экрана" to "автоповорот экрана",
    )

    private val memory = Regex("^(?:сколько\\s+(?:свободной\\s+)?памяти|покажи\\s+(?:свободную\\s+)?память)")
    private val version = Regex("^(?:какая\\s+версия\\s+(?:android|андроид[а]?)|покажи\\s+версию\\s+(?:android|андроид[а]?))")

    private val settings = Regex("^(?:открой|открыть|покажи)\\s+настройки(?:\\s+(.+))?$")
    private val headphones = Regex("^(?:подключи|подключить)\\s+наушники$")

    private val openApp = Regex("^(?:открой|открыть|запусти|запустить)\\s+(?:приложение\\s+)?(.+)$")
    private val blockedAppTargets = listOf(
        "будильник", "журнал", "задач", "заметк", "список", "списк", "таймер", "напоминан", "контакт",
    )

    /**
     * Длительность в имени приложения: «тренировка языка на 10 минут» — не приложение,
     * а команда, которой агент не умеет. Открывать «тренировку языка» нельзя.
     */
    private val durationInTarget = Regex(
        "\\sна\\s+\\d+\\s*(?:минут|минуты|минуту|час|часа|часов|секунд|секунды|день|дня|дней)(?![а-я])",
    )

    private val contactShow = Regex("^(?:покажи|найди|поищи)\\s+контакт(?:ы|ов|а)?(?:\\s+с\\s+именем)?\\s+(.+)$")
    private val contactAdd = Regex("^(?:добавь|создай|запиши|сохрани)\\s+контакт\\s+(.+)$")
    private val contactDelete = Regex("^(?:удали|убери|сотри)\\s+контакт(?:\\s+(.+))?$")

    private val senders = Regex("^кто\\s+(?:мне\\s+)?писал(?:\\s+сегодня)?$")

    private val camera = Regex("^(?:сделай|сними|сфотографируй|сфоткай)\\s+(?:фото|фотографию|фотку|селфи)$")
    private val photos = Regex("^(?:покажи|выведи)\\s+(?:последние\\s+)?(?:(\\d+)\\s+)?(?:последние\\s+)?фото(?:графии|графию)?$")

    private val where = Regex("^где\\s+я(?:\\s+сейчас|\\s+нахожусь)?$")
    private val routeHome = Regex("^(?:построй\\s+маршрут\\s+(?:домой|до\\s+дома)|маршрут\\s+домой|как\\s+добраться\\s+домой)$")

    private val weather = Regex("^(?:какая\\s+погода|какая\\s+температура|погода|будет\\s+ли\\s+дождь|дождь)(?:\\s+(.*))?$")
    private val worldClock = Regex("^(?:сколько\\s+(?:сейчас\\s+)?времени|который\\s+час|какое\\s+время)(?:\\s+в\\s+(?:городе\\s+)?(.+))?$")

    private val free = Regex("^свободен\\s+ли\\s+я(?:\\s+(.*))?$")
    private val calendarQuery = Regex(
        "^(?:что\\s+у\\s+меня|что\\s+в\\s+календаре|покажи\\s+календарь|какие\\s+встречи)" +
            "(?:\\s+в\\s+календаре)?(?:\\s+(.*))?$",
    )
    private val calendarAdd = Regex("^(?:добавь|запиши|создай|поставь)\\s+в\\s+календарь\\s+(.+)$")
    private val meetingAdd = Regex("^(?:добавь|создай|запиши)\\s+встречу\\s+(.+)$")
    private val meetingMove = Regex("^(?:перенеси|отложи)\\s+встречу\\s+(.+)$")
    private val meetingCancel = Regex("^(?:отмени|удали|убери)\\s+встречу(?:\\s+(.+))?$")

    fun match(c: Ctx): ParseResult? =
        matchToggles(c)
            ?: matchDnd(c)
            ?: matchDevice(c)
            ?: matchSettings(c)
            ?: matchContacts(c)
            ?: matchNotifications(c)
            ?: matchMedia(c)
            ?: matchCamera(c)
            ?: matchLocation(c)
            ?: matchWeather(c)
            ?: matchWorldClock(c)
            ?: matchCalendar(c)
            ?: matchApps(c)

    private fun matchToggles(c: Ctx): ParseResult? {
        eitherWay.find(c.text)?.let { match ->
            val name = eitherWayNames[match.groupValues[1].trim()] ?: return null
            return c.clarify("Включить или выключить " + name + "?", "направление")
        }
        for (toggle in toggles) {
            val match = toggle.pattern.find(c.text) ?: continue
            val on = match.groupValues[1] == "включи"
            return c.command(toggle.toolId, mapOf("on" to Slot.Flag(on)))
        }
        return null
    }

    private fun matchDnd(c: Ctx): ParseResult? {
        val match = dnd.find(c.text) ?: return null
        val on = match.groupValues[1] == "включи"
        val slots = mutableMapOf<String, Slot>("on" to Slot.Flag(on))
        val tail = match.groupValues[2].trim()
        if (on && tail.isNotEmpty()) {
            val millis = DurationParser.parse(tail)
                ?: return c.clarify("На сколько включить режим «не беспокоить»?", "длительность")
            val minutes = millis / 60_000L
            if (minutes > 0L) slots["minutes"] = Slot.Number(minutes)
        }
        return c.command("dnd.set", slots)
    }

    private fun matchDevice(c: Ctx): ParseResult? {
        if (memory.containsMatchIn(c.text)) return c.command("memory.status")
        if (version.containsMatchIn(c.text)) return c.command("device.version")
        val head = c.tokens.firstOrNull()
        if (c.text.contains("разрешени") && (head == "покажи" || head == "какие")) {
            return c.command("permissions.show")
        }
        return null
    }

    private fun matchSettings(c: Ctx): ParseResult? {
        if (headphones.matches(c.text)) {
            return c.command(
                "settings.open",
                mapOf("screen" to Slot.Text("bluetooth"), "purpose" to Slot.Text("headphones")),
            )
        }
        val match = settings.find(c.text) ?: return null
        val tail = match.groupValues[1].trim()
        if (tail.isEmpty()) return c.command("settings.open")
        return c.command("settings.open", mapOf("screen" to Slot.Text(settingsScreen(tail) ?: tail)))
    }

    private fun settingsScreen(tail: String): String? = when {
        tail.contains("экран") -> "display"
        tail.contains("wifi") -> "wifi"
        tail.contains("bluetooth") || tail.contains("блютуз") -> "bluetooth"
        tail.contains("звук") -> "sound"
        tail.contains("приложени") -> "apps"
        tail.contains("специальн") || tail.contains("доступност") -> "accessibility"
        tail.contains("уведомлен") && tail.contains("доступ") -> "listener"
        tail.contains("уведомлен") -> "notifications"
        tail.contains("батаре") || tail.contains("аккумулятор") -> "battery"
        tail.contains("геолокац") || tail.contains("местоположен") -> "location"
        tail.contains("точк") && tail.contains("доступ") -> "hotspot"
        else -> null
    }

    private fun matchContacts(c: Ctx): ParseResult? {
        contactShow.find(c.text)?.let { match ->
            val name = match.groupValues[1].trim()
            if (name.isEmpty()) return c.clarify("Какое имя искать в контактах?", "имя")
            return c.command("contact.show", contactSlots(name))
        }
        contactAdd.find(c.text)?.let { match ->
            val tail = match.groupValues[1].trim()
            val byWord = tail.split(Regex("\\s+номер\\s+"), limit = 2)
            val name: String
            val number: String
            if (byWord.size == 2) {
                name = byWord[0].trim()
                number = byWord[1].trim()
            } else {
                val trailing = Regex("^(.+?)\\s+(\\d[\\d\\s]*)$").find(tail)
                    ?: return c.clarify("Назови имя и номер контакта.", "имя", "номер")
                name = trailing.groupValues[1].trim()
                number = trailing.groupValues[2].trim()
            }
            if (name.isEmpty() || number.isEmpty()) return c.clarify("Назови имя и номер контакта.", "имя", "номер")
            return c.command("contact.add", contactSlots(name) + ("number" to Slot.Text(number)))
        }
        contactDelete.find(c.text)?.let { match ->
            val name = match.groupValues[1].trim()
            if (name.isEmpty()) return c.clarify("Какой контакт удалить?", "имя")
            return c.command("contact.delete", contactSlots(name))
        }
        return null
    }

    private fun contactSlots(name: String): Map<String, Slot> = mapOf(
        "name" to Slot.Text(name),
        "nameKey" to Slot.Text(Names.canonical(name)),
    )

    private fun matchNotifications(c: Ctx): ParseResult? {
        if (senders.matches(c.text)) {
            val slots = mutableMapOf<String, Slot>("senders" to Slot.Flag(true))
            if (c.text.contains("сегодня")) slots["today"] = Slot.Flag(true)
            return c.command("notification.read", slots)
        }
        val head = c.tokens.firstOrNull() ?: return null
        if (head != "прочитай" && head != "прочитать" && head != "покажи") return null
        if (!c.text.contains("сообщени")) return null
        val slots = mutableMapOf<String, Slot>()
        if (c.text.contains("сегодня")) slots["today"] = Slot.Flag(true)
        val limit = Regex("\\d+").find(c.text)?.value?.toLongOrNull()
        if (limit != null) slots["limit"] = Slot.Number(limit)
        return c.command("notification.read", slots)
    }

    private fun matchMedia(c: Ctx): ParseResult? {
        val text = c.text
        return when {
            text == "пауза" || text == "поставь паузу" || text == "останови музыку" || text == "выключи музыку" ->
                c.command("media.pause")
            text == "включи музыку" || text == "продолжи музыку" || text == "музыка" ->
                c.command("media.play")
            text == "дальше" ||
                Regex("^(?:следующий|следующая|следующее)\\s+(?:трек|песню|песня|композицию)$").matches(text) ->
                c.command("media.next")
            text == "назад" ||
                Regex("^(?:предыдущий|предыдущая|предыдущее)\\s+(?:трек|песню|песня|композицию)$").matches(text) ->
                c.command("media.previous")
            Regex("^что\\s+(?:сейчас\\s+)?играет$").matches(text) ->
                c.command("media.now_playing")
            else -> null
        }
    }

    private fun matchCamera(c: Ctx): ParseResult? {
        camera.find(c.text)?.let {
            val slots = if (c.text.contains("селфи")) mapOf("selfie" to Slot.Flag(true)) else emptyMap()
            return c.command("camera.photo", slots)
        }
        photos.find(c.text)?.let { match ->
            val limit = match.groupValues[1].toLongOrNull()
            val slots = if (limit == null) emptyMap() else mapOf("limit" to Slot.Number(limit))
            return c.command("photos.last", slots)
        }
        return null
    }

    private fun matchLocation(c: Ctx): ParseResult? {
        if (where.matches(c.text)) return c.command("location.where")
        if (routeHome.matches(c.text)) return c.command("nav.route_home")
        return null
    }

    private fun matchWeather(c: Ctx): ParseResult? {
        val match = weather.find(c.text) ?: return null
        val tail = match.groupValues[1].trim()
        val slots = mutableMapOf<String, Slot>()
        slots["dayOffset"] = Slot.Number(
            when {
                tail.contains("послезавтра") -> 2L
                tail.contains("завтра") -> 1L
                else -> 0L
            },
        )
        if (c.text.contains("дождь")) slots["rain"] = Slot.Flag(true)
        val city = cityOf(tail)
        if (city != null) slots["city"] = citySlot(city)
        return c.command("weather.current", slots)
    }

    private fun matchWorldClock(c: Ctx): ParseResult? {
        val match = worldClock.find(c.text) ?: return null
        val city = match.groupValues[1].trim()
        if (city.isEmpty()) return c.clarify("В каком городе?", "город")
        return c.command("time.city", mapOf("city" to citySlot(city)))
    }

    private fun cityOf(tail: String): String? {
        val match = Regex("(?:в\\s+городе\\s+|в\\s+|городе\\s+)([а-яa-z][а-яa-z\\s-]*)$").find(tail)
        return match?.groupValues?.get(1)?.trim()?.ifEmpty { null }
    }

    private fun citySlot(raw: String): Slot.Text {
        val canonical = Cities.nominative(raw)
        return Slot.Text(canonical.replaceFirstChar { it.uppercase() })
    }

    private fun matchCalendar(c: Ctx): ParseResult? {
        free.find(c.text)?.let { match ->
            val (from, to) = range(c, match.groupValues[1].trim())
            return c.command(
                "calendar.query",
                mapOf("fromMillis" to Slot.Number(from), "toMillis" to Slot.Number(to), "free" to Slot.Flag(true)),
            )
        }
        calendarQuery.find(c.text)?.let { match ->
            val (from, to) = range(c, match.groupValues[1].trim())
            return c.command(
                "calendar.query",
                mapOf("fromMillis" to Slot.Number(from), "toMillis" to Slot.Number(to)),
            )
        }
        calendarAdd.find(c.text)?.let { match ->
            val moment = c.moment(match.groupValues[1].trim())
                ?: return c.clarify("Когда и какую встречу добавить?", "время")
            val title = meetingTitle(moment.text)
            if (title.isEmpty()) return c.clarify("Как назвать встречу?", "название")
            return c.command(
                "calendar.add",
                mapOf("title" to Slot.Text(title), "startMillis" to Slot.Number(moment.millis)),
            )
        }
        meetingAdd.find(c.text)?.let { match ->
            val moment = c.moment(match.groupValues[1].trim())
                ?: return c.clarify("Когда добавить встречу?", "время")
            val extra = moment.text
            val title = if (extra.isEmpty()) "встреча" else meetingTitle(extra)
            return c.command(
                "calendar.add",
                mapOf("title" to Slot.Text(title), "startMillis" to Slot.Number(moment.millis)),
            )
        }
        meetingMove.find(c.text)?.let { match ->
            val tail = match.groupValues[1].trim()
            val rawSelector: String
            val whenPart: String
            if (tail.startsWith("на ")) {
                rawSelector = ""
                whenPart = tail.removePrefix("на ").trim()
            } else {
                val index = tail.lastIndexOf(" на ")
                if (index < 0) return c.clarify("На когда перенести встречу?", "время")
                rawSelector = tail.substring(0, index).trim()
                whenPart = tail.substring(index + 4).trim()
            }
            val selector = cleanSelector(rawSelector)
            if (selector.isEmpty()) return c.clarify("Какую встречу перенести?", "встреча")
            val moment = c.moment(whenPart)
                ?: return c.clarify("На когда перенести встречу?", "время")
            return c.command(
                "calendar.move",
                mapOf("selector" to Slot.Text(selector), "startMillis" to Slot.Number(moment.millis)),
            )
        }
        meetingCancel.find(c.text)?.let { match ->
            val selector = cleanSelector(match.groupValues[1].trim())
            if (selector.isEmpty()) return c.clarify("Какую встречу отменить?", "встреча")
            return c.command("calendar.cancel", mapOf("selector" to Slot.Text(selector)))
        }
        return null
    }

    private fun matchApps(c: Ctx): ParseResult? {
        val match = openApp.find(c.text) ?: return null
        val tail = match.groupValues[1].trim()
        if (tail.isEmpty()) return c.clarify("Какое приложение открыть?", "приложение")
        if (blockedAppTargets.any { tail.startsWith(it) }) return null
        if (durationInTarget.containsMatchIn(Numbers.wordsToDigits(tail))) return null
        val target = when (tail) {
            "камеру", "камера" -> "camera"
            "калькулятор", "калькулятора" -> "calculator"
            else -> tail
        }
        return c.command("app.open", mapOf("target" to Slot.Text(target)))
    }

    private fun meetingTitle(text: String): String = when (text) {
        "встречу", "встреча", "встречи" -> "встреча"
        else -> text
    }

    /** «с Гордоном» → «гордон»: селектор ищется по вхождению в название встречи. */
    private fun cleanSelector(raw: String): String = Names.canonical(raw.removePrefix("с ").trim())

    /** Диапазон запроса календаря: день целиком или «с 14 до 16». */
    private fun range(c: Ctx, tail: String): Pair<Long, Long> {
        val date = DateParser.find(tail, c.now) ?: c.now.toLocalDate()
        val tokens = tail.split(" ").filter { it.isNotBlank() }
        val startHour = hourAfter(tokens, "с")
        val endHour = hourAfter(tokens, "до")
        val start = if (startHour != null) date.atTime(startHour, 0) else date.atStartOfDay()
        val end = if (endHour != null) {
            date.atTime(endHour, 0)
        } else {
            date.plusDays(1).atStartOfDay().minusNanos(1_000_000)
        }
        return millis(start) to millis(end)
    }

    private fun hourAfter(tokens: List<String>, word: String): Int? {
        val index = tokens.indexOf(word)
        if (index < 0) return null
        val next = tokens.getOrNull(index + 1) ?: return null
        val hour = next.substringBefore(':').toIntOrNull() ?: return null
        return if (hour in 0..23) hour else null
    }

    private fun millis(moment: LocalDateTime): Long =
        moment.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
}
