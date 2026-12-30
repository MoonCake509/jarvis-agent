package net.jarvis.agent.nlu

/**
 * Команды этапа 5: умный дом (spec-commands §14), проактивные сценарии (§21)
 * и ручная синхронизация.
 *
 * Группа стоит сразу после команд отмены: фразы умного дома короткие
 * («включи свет», «закрой шторы»), и общие правила системы иначе перехватят
 * их раньше. Там, где механизма нет (автоответ в Telegram, перенос встречи
 * из-за пробок), фраза всё равно разбирается в инструмент: он отвечает
 * честным отказом (ADR-036, ADR-069).
 */
internal object Stage5Commands {

    // --- умный дом (spec-commands §14) ---

    private val light = Regex("""^(включи|выключи|отключи)\s+свет(?:\s+(.+))?$""")
    private val temperature = Regex(
        """^(?:установи|поставь|сделай|задай)\s+температур\S*\s+(минус\s+)?(-?\d+)(?:\s*градус\S*)?(?:\s+в\s+(.+))?$""",
    )
    private val curtains = Regex("""^(?:закрой|открой|раздвинь|сдвинь)\s+штор\S*(?:\s+в\s+(.+))?$""")
    private val door = Regex("""^(?:запри|отопри|открой|закрой)\s+(?:входную\s+|межкомнатную\s+)?двер\S*(?:\s+в\s+(.+))?$""")
    private val garage = Regex("""^(?:закрой|открой)\s+гараж\S*$""")
    private val scene = Regex("""^(?:включи|запусти|активируй)\s+сценарий\s+(.+)$""")
    private val sceneBare = Regex("""^(?:включи|запусти|активируй)\s+сценарий$""")
    private val alarm = Regex("""^(?:включи|выключи|отключи|сними)\s+сигнализаци\S*$""")
    private val camera = Regex("""^(?:покажи|открой|выведи)\s+камер\S+\s+(.+)$""")
    private val musicAll = Regex("""^(?:включи|выключи|отключи)\s+музык\S+\s+во\s+всех\s+комнатах$""")
    private val kettle = Regex("""^(?:включи|выключи|отключи|вскипяти)\s+чайник\S*$""")
    private val consumption = Regex("""^сколько\s+потребляет\s+дом(?:\s+(?:сегодня|сейчас))?$""")

    // --- сводки и сигналы (§21) ---

    private val morningDigest = Regex("""^(?:покажи\s+)?утренн\S+\s+сводк\S*(?::.*)?$""")
    private val eveningDigest = Regex("""^(?:покажи\s+)?вечерн\S+\s+отчет\S*(?::.*)?$""")
    private val weekDigest = Regex("""^(?:покажи\s+)?сводк\S+\s+за\s+неделю(?:\s+в\s+воскресенье(?:\s+вечером)?)?$""")
    private val anomalies = Regex("""^(?:покажи\s+)?(?:что\s+нового|сигналы|аномалии|сигнал\S*:\s*.+)$""")

    // --- проактивные сценарии (§21) ---

    private val callReminder = Regex("""^(?:напоминание\s*:?\s*)?(?:напомни\s*:?\s*)?давно\s+не\s+звонил\S*\s+(.+)$""")
    private val lastCall = Regex("""^когда\s+(?:я\s+)?(?:последний\s+раз\s+)?звонил\S*\s+(.+)$""")
    private val subscriptionReminder = Regex("""^напоминание\s*:\s*пора\s+продлить\s+подписк\S*$""")
    private val trafficMeeting = Regex("""^(?:предложение\s*:?\s*)?(?:предложи\s+)?перенес\S*\s+встречу\s+из\s+за\s+пробок$""")
    private val telegramAutoReply = Regex(
        """^(?:включи\s+|выключи\s+|отключи\s+)?автоответ\s+в\s+(?:телеграм\S*|telegram)(?:\s+когда\s+(?:я\s+)?за\s+рулем)?$""",
    )
    private val reportTask = Regex(
        """^(?:создай\s+)?(?:регулярн\S+\s+)?задач\S*:?\s+каждый\s+понедельник\s+отчет\s+по\s+финансам$""",
    )
    private val reportTaskShort = Regex("""^отчет\s+по\s+финансам\s+каждый\s+понедельник$""")

    // --- синхронизация ---

    private val syncNow = Regex("""^синхронизируй(?:\s+(?:все|сейчас|данные))?$""")

    private val everywhere = setOf("везде", "всюду", "во всех комнатах", "в доме", "в квартире")

    fun match(c: Ctx): ParseResult? =
        matchHome(c) ?: matchDigest(c) ?: matchProactive(c) ?: matchSync(c)

    private fun matchHome(c: Ctx): ParseResult? {
        light.find(c.text)?.let { match ->
            val on = match.groupValues[1] == "включи"
            val tail = match.groupValues[2].trim()
            if (tail.isEmpty()) {
                return c.clarify(
                    "В какой комнате " + (if (on) "включить" else "выключить") + " свет?",
                    "комната",
                )
            }
            val slots = mutableMapOf<String, Slot>("on" to Slot.Flag(on))
            if (everywhere.contains(tail)) {
                slots["all"] = Slot.Flag(true)
            } else {
                slots["room"] = Slot.Text(room(tail))
            }
            return c.command("home.light", slots)
        }
        temperature.find(c.text)?.let { match ->
            val raw = match.groupValues[2].toLongOrNull()
                ?: return c.clarify("Какую температуру поставить?", "температура")
            // Минус нормализатор съедает: знак берём из исходной фразы или из слова «минус».
            val negative = match.groupValues[1].isNotBlank() || minusInRaw(c.raw)
            val slots = mutableMapOf<String, Slot>("temperature" to Slot.Number(if (negative) -raw else raw))
            val place = match.groupValues[3].trim()
            if (place.isNotEmpty()) slots["room"] = Slot.Text(room(place))
            return c.command("home.climate", slots)
        }
        curtains.find(c.text)?.let { match ->
            val verb = c.tokens.first()
            val slots = mutableMapOf<String, Slot>(
                "action" to Slot.Text(if (verb == "закрой" || verb == "сдвинь") "close" else "open"),
            )
            val place = match.groupValues[1].trim()
            if (place.isNotEmpty()) slots["room"] = Slot.Text(room(place))
            return c.command("home.cover", slots)
        }
        door.find(c.text)?.let { match ->
            val verb = c.tokens.first()
            val slots = mutableMapOf<String, Slot>(
                "action" to Slot.Text(if (verb == "запри" || verb == "закрой") "lock" else "unlock"),
            )
            val place = match.groupValues[1].trim()
            if (place.isNotEmpty()) slots["room"] = Slot.Text(room(place))
            return c.command("home.lock", slots)
        }
        if (garage.matches(c.text)) {
            val verb = c.tokens.first()
            return c.command(
                "home.garage",
                mapOf("action" to Slot.Text(if (verb == "закрой") "close" else "open")),
            )
        }
        scene.find(c.text)?.let { match ->
            val name = match.groupValues[1].trim()
            if (name.isEmpty()) return c.clarify("Какой сценарий включить?", "сценарий")
            return c.command("home.scene", mapOf("name" to Slot.Text(name)))
        }
        if (sceneBare.matches(c.text)) return c.clarify("Какой сценарий включить?", "сценарий")
        if (alarm.matches(c.text)) {
            val verb = c.tokens.first()
            return c.command("home.alarm", mapOf("on" to Slot.Flag(verb == "включи")))
        }
        camera.find(c.text)?.let { match ->
            return c.command("home.camera", mapOf("name" to Slot.Text(room(match.groupValues[1].trim()))))
        }
        if (musicAll.matches(c.text)) {
            val verb = c.tokens.first()
            return c.command(
                "home.media",
                mapOf("on" to Slot.Flag(verb == "включи"), "all" to Slot.Flag(true)),
            )
        }
        if (kettle.matches(c.text)) {
            val verb = c.tokens.first()
            return c.command(
                "home.kettle",
                mapOf("on" to Slot.Flag(verb == "включи" || verb == "вскипяти")),
            )
        }
        if (consumption.matches(c.text)) return c.command("home.consumption")
        return null
    }

    private fun matchDigest(c: Ctx): ParseResult? = when {
        morningDigest.matches(c.text) -> c.command("digest.morning")
        eveningDigest.matches(c.text) -> c.command("digest.evening")
        weekDigest.matches(c.text) -> c.command("digest.week")
        anomalies.matches(c.text) -> c.command("anomalies.list")
        else -> null
    }

    private fun matchProactive(c: Ctx): ParseResult? {
        if (subscriptionReminder.matches(c.text)) return c.command("anomalies.list")
        val caller = callReminder.find(c.text) ?: lastCall.find(c.text)
        if (caller != null) {
            val name = caller.groupValues[1].trim()
            if (name.isEmpty()) return c.clarify("Кому давно не звонил?", "контакт")
            return c.command(
                "proactive.call_reminder",
                mapOf("name" to Slot.Text(name), "nameKey" to Slot.Text(Names.canonical(name))),
            )
        }
        if (trafficMeeting.matches(c.text)) return c.command("proactive.traffic_meeting")
        if (telegramAutoReply.matches(c.text)) return c.command("proactive.telegram_autoreply")
        if (reportTask.matches(c.text) || reportTaskShort.matches(c.text)) {
            return c.command("proactive.report_task")
        }
        return null
    }

    private fun matchSync(c: Ctx): ParseResult? =
        if (syncNow.matches(c.text)) c.command("sync.now") else null

    /** «в гостиной» → «гостиной»: предлог места убираем, падеж оставляем. */
    private fun room(raw: String): String {
        val text = raw.trim()
        return when {
            text.startsWith("во ") -> text.removePrefix("во ").trim()
            text.startsWith("в ") -> text.removePrefix("в ").trim()
            text.startsWith("на ") -> text.removePrefix("на ").trim()
            else -> text
        }
    }

    /** Знак минус перед числом в исходной фразе: «-5» нормализатор превращает в «5». */
    private fun minusInRaw(raw: String): Boolean = Regex("""-\s*\d""").containsMatchIn(raw)
}
