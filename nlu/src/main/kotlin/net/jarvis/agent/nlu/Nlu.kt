package net.jarvis.agent.nlu

import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Грамматика команд без модели: фраза → команда и слоты.
 * Уверенность разбора умножается на уверенность распознавания (берётся минимум).
 */
class Nlu(private val now: () -> LocalDateTime = { LocalDateTime.now() }) {

    private val yesWords = setOf("да", "ага", "угу", "верно", "подтверждаю", "делай", "давай", "хорошо")
    private val noWords = setOf("нет", "не делай")
    private val cancelWords = setOf("отмена", "стоп", "отмени", "прекрати", "подожди", "не надо")

    private val knownFirstWords = listOf(
        "поставь", "установи", "заведи", "создай", "добавь", "включи", "выключи", "отключи", "покажи",
        "отмени", "останови", "убери", "напомни", "запиши", "сохрани", "удали", "сотри", "позвони",
        "набери", "сделай", "сними", "открой", "выведи", "прибавь", "увеличь", "убавь", "уменьши",
        "сколько", "какой", "какая", "какие", "что", "не", "таймер", "таймеры", "будильник", "будильники",
        "заметка", "заметку", "заметки", "отмена", "стоп", "подожди", "да", "нет", "ага", "угу",
        "верно", "подтверждаю", "делай", "давай", "хорошо", "верни", "громче", "тише", "фонарик",
        "ответь", "сбрось", "отклони", "отбей", "прими", "возьми",
        "wifi", "журнал", "автоповорот", "яркость", "громкость", "заряд", "батарея", "батареи",
        "напомнить", "позвонить", "записать", "удалить", "включить", "выключить", "отключить",
        "поставить", "установить", "сделать", "показать", "отменить",
        "дополни", "допиши", "перенеси", "отложи", "отметь", "найди", "поищи", "посчитай",
        "вычисли", "экспортируй", "выгрузи", "заблокируй", "начни", "подключи",
        "закрой", "переключись", "исправь", "прочитай", "очисти", "внеси", "положи", "повтори",
        "скажи", "почему", "свободен", "построй", "запусти",
        "где", "который", "будет", "сфотографируй", "сфоткай", "вернись",
        "пауза", "следующий", "предыдущий", "дальше", "назад", "маршрут", "погода",
        "музыка", "музыку", "кто", "какое",
        "отправь", "напиши", "перешли", "закрепи", "отметь", "отзови", "забудь", "отвечай",
        "запомни", "запомнить",
        "прочитать", "объясни", "переведи", "дай", "проверь", "рецепт", "курс", "как",
        "банкомат", "часовой", "подключенные", "устройства", "сеанс", "sms", "смс",
        "импортируй", "суммируй", "забронируй", "собери", "синхронизируй", "сравни",
        "превысил", "купи", "скачай", "рассчитай", "когда",
    )

    private val alarmDisable = Regex("^(?:отключи|выключи|убери|отмени|сними)\\s+(?:все\\s+)?будильник(?:и|ов|а)?(?:\\s|$)(.*)$")
    private val alarmList = Regex("^(?:покажи|какие|что|выведи|открой)\\s+(?:мои\\s+|все\\s+)?будильник(?:и|ов|а)?(?:\\s|$)(.*)$")
    private val alarmCreate = Regex("^(?:поставь|установи|заведи|создай|добавь|включи)\\s+будильник(?:и|ов|а)?(?:\\s|$)(.*)$")
    private val alarmBare = Regex("^будильник(?:и|ов|а)?(?:\\s|$)(.*)$")
    private val alarmRemove = Regex("^(?:удали|сотри)\\s+(?:все\\s+)?будильник(?:и|ов|а)?(?:\\s|$)(.*)$")
    private val alarmEnableAll = Regex("^включи\\s+все\\s+будильник(?:и|ов|а)?$")
    private val ideaNote = Regex("^(?:запиши|сохрани)\\s+идею(?:\\s+(.*))?$")

    private val timerCancel = Regex("^(?:отмени|останови|выключи|убери|сбрось)\\s+(?:все\\s+)?таймер(?:ы|ов)?(?:\\s|$)(.*)$")
    private val timerCreate = Regex("^(?:поставь|запусти|включи|создай|добавь)?\\s*таймер\\s+на\\s+(.+)$")
    private val timerList = Regex(
        "^(?:(?:покажи|выведи|какие|открой|назови)\\s+(?:у\\s+меня\\s+)?(?:мои\\s+|все\\s+)?(?:список\\s+)?таймер(?:ы|ов)?" +
            "|(?:мои|все)\\s+таймеры|список\\s+таймеров|таймеры|таймеров)$",
    )
    private val timerBare = Regex("^таймер$")

    private val reminder = Regex("^напомни(?:\\s|$)(.*)$")

    private val noteDelete = Regex("^(?:удали|убери|сотри)\\s+(?:все\\s+)?заметк(?:у|а|и|е)(?:\\s|$)(.*)$")
    private val noteCreate = Regex("^(?:запиши|добавь|создай|сохрани)\\s+заметк(?:у|а|и)(?:\\s|:|$)(.*)$")

    private val call = Regex("^(?:позвони|набери)\\s+(.*)$")
    private val callBare = Regex("^(?:позвони|набери)$")

    private val flashlight = Regex("^(включи|выключи|отключи)\\s+фонарик(?:\\s|$)(.*)$")
    private val wifi = Regex("^(включи|выключи|отключи)\\s+wifi(?:\\s|$)(.*)$")
    private val screenshot = Regex("^(?:сделай|сними|сохрани|сфотографируй)\\s+скриншот(?:\\s|$)(.*)$")
    private val journal = Regex("^(?:покажи|открой|выведи)\\s+журнал(?:\\s|$)(.*)$")

    private val volumePercent = Regex("^(?:(?:установи|поставь|сделай)\\s+)?громкост\\S*\\s+(?:звонка\\s+|музыки\\s+|будильника\\s+)?(?:на\\s+)?(\\d+)\\s*(?:процент\\S*)?.*$")
    private val volumeUp = Regex("^(?:прибавь|увеличь|громче)\\s+громкост.*$")
    private val volumeDown = Regex("^(?:убавь|уменьши|тише)\\s+громкост.*$")
    private val volumeMute = Regex("^выключи\\s+звук.*$")

    private val brightnessPercent = Regex("^(?:(?:установи|поставь|сделай|уменьши|увеличь|прибавь|убавь)\\s+)?яркост\\S*\\s+(?:на\\s+|до\\s+)?(\\d+)\\s*(?:процент\\S*)?.*$")
    private val brightnessUp = Regex("^(?:прибавь|увеличь)\\s+яркост.*$")
    private val brightnessDown = Regex("^(?:убавь|уменьши)\\s+яркост.*$")

    private val rotation = Regex("^(включи|выключи)\\s+автоповорот.*$")

    /**
     * Слова заряда: «заряд» и «батарея» в падежах. «Зарядная станция», «зарядка»
     * и «зарядник» сюда не попадают: это другие команды, отвечать на них зарядом нельзя.
     */
    private val batteryWord = Regex(
        "(?<![а-я])(заряд|заряда|заряду|зарядом|батарея|батареи|батарее|батарею|батарей|батареей|" +
            "аккумулятор|аккумулятора|аккумуляторе)(?![а-я])",
    )

    fun parse(rawText: String, asrConfidence: Double = 1.0): ParseResult {
        val raw = rawText.trim()
        if (raw.isEmpty()) return ParseResult.NotUnderstood(raw, 0.0)
        var text = Normalizer.normalize(raw)
        var parseConfidence = 1.0
        val fixed = fuzzyFixFirstWord(text)
        if (fixed != null) {
            text = fixed
            parseConfidence -= 0.15
        }
        val ctx = Ctx(text, minOf(parseConfidence, asrConfidence), now(), raw)
        return matchAnswer(ctx)
            ?: matchMeta(ctx)
            ?: AgentCommands.match(ctx)
            ?: matchCancel(ctx)
            ?: Stage5Commands.match(ctx)
            ?: CleanupCommands.match(ctx)
            ?: Stage4Commands.match(ctx)
            ?: TaskCommands.match(ctx)
            ?: ListCommands.match(ctx)
            ?: NoteExtraCommands.match(ctx)
            ?: ReminderCommands.match(ctx)
            ?: Stage2Commands.match(ctx)
            ?: TelegramCommands.match(ctx)
            ?: ScreenCommands.match(ctx)
            ?: Stage3Commands.match(ctx)
            ?: SystemCommands.match(ctx)
            ?: CalcCommands.match(ctx)
            ?: matchAlarm(ctx)
            ?: matchTimer(ctx)
            ?: matchReminder(ctx)
            ?: matchNote(ctx)
            ?: matchCall(ctx)
            ?: matchIncomingCall(ctx)
            ?: matchFlashlight(ctx)
            ?: matchWifi(ctx)
            ?: matchScreenshot(ctx)
            ?: matchJournal(ctx)
            ?: matchVolume(ctx)
            ?: matchBrightness(ctx)
            ?: matchRotation(ctx)
            ?: matchBattery(ctx)
            ?: LlmCommands.match(ctx)
            ?: ParseResult.NotUnderstood(raw, ctx.confidence)
    }

    private fun matchAnswer(c: Ctx): ParseResult? = when (c.text) {
        in yesWords -> ParseResult.ConfirmationAnswer(AnswerKind.YES, c.confidence)
        in noWords -> ParseResult.ConfirmationAnswer(AnswerKind.NO, c.confidence)
        else -> null
    }

    private fun matchMeta(c: Ctx): ParseResult? {
        if (c.text == "не записывай это" || c.text == "не записывай эту фразу") {
            return ParseResult.Meta(MetaKind.SILENCE_JOURNAL, c.confidence)
        }
        if (c.text == "отмени последнее действие" || c.text == "отмени последнее" || c.text == "верни как было") {
            return ParseResult.Meta(MetaKind.UNDO_LAST, c.confidence)
        }
        return null
    }

    private fun matchCancel(c: Ctx): ParseResult? =
        if (c.text in cancelWords) c.command("agent.cancel", emptyMap()) else null

    private fun matchAlarm(c: Ctx): ParseResult? {
        if (alarmEnableAll.matches(c.text)) return c.command("alarm.enable", mapOf("all" to Slot.Flag(true)))
        if (alarmRemove.find(c.text) != null) return buildAlarmRemove(c)
        if (alarmDisable.find(c.text) != null) return buildAlarmDisable(c)
        if (alarmList.find(c.text) != null) return c.command("alarm.list", emptyMap())
        if (alarmCreate.find(c.text) != null) return buildAlarmCreate(c)
        if (alarmBare.find(c.text) != null) {
            val hasMoment = TimeScanner.scan(c.tokens) != null || RelativeTimeParser.scan(c.tokens) != null
            return if (hasMoment) buildAlarmCreate(c) else c.command("alarm.list", emptyMap())
        }
        return null
    }

    private fun buildAlarmCreate(c: Ctx): ParseResult {
        val slots = mutableMapOf<String, Slot>()
        when {
            c.text.contains("по будням") -> slots["daysMask"] = Slot.Number(31L)
            c.text.contains("каждый день") || c.text.contains("ежедневно") -> slots["daysMask"] = Slot.Number(127L)
        }
        val time = TimeScanner.scan(c.tokens)
        if (time == null) {
            val relative = RelativeTimeParser.scan(c.tokens)
            if (relative != null) {
                val target = c.now.plusNanos(relative.durationMillis * 1_000_000L)
                slots["hour"] = Slot.Number(target.hour.toLong())
                slots["minute"] = Slot.Number(target.minute.toLong())
                if (target.toLocalDate() != c.now.toLocalDate()) {
                    slots["dateEpochDay"] = Slot.Number(target.toLocalDate().toEpochDay())
                }
                return c.command("alarm.create", slots)
            }
            val date = DateParser.find(c.text, c.now)
            if (date != null) slots["dateEpochDay"] = Slot.Number(date.toEpochDay())
            return c.clarify("На какое время поставить будильник?", "alarm.create", slots, "время")
        }
        slots["hour"] = Slot.Number(time.hour.toLong())
        slots["minute"] = Slot.Number(time.minute.toLong())
        val date = DateParser.find(c.text, c.now)
        if (date != null) slots["dateEpochDay"] = Slot.Number(date.toEpochDay())
        return c.command("alarm.create", slots)
    }

    private fun buildAlarmDisable(c: Ctx): ParseResult {
        val slots = mutableMapOf<String, Slot>()
        if (c.text.contains("все")) slots["all"] = Slot.Flag(true)
        val date = DateParser.find(c.text, c.now)
        if (date != null) slots["dayEpochDay"] = Slot.Number(date.toEpochDay())
        val time = TimeScanner.scan(c.tokens)
        if (time != null) {
            slots["hour"] = Slot.Number(time.hour.toLong())
            slots["minute"] = Slot.Number(time.minute.toLong())
        }
        return c.command("alarm.disable", slots)
    }

    private fun buildAlarmRemove(c: Ctx): ParseResult {
        val slots = mutableMapOf<String, Slot>()
        if (c.text.contains("все")) slots["all"] = Slot.Flag(true)
        val time = TimeScanner.scan(c.tokens)
        if (time != null) {
            slots["hour"] = Slot.Number(time.hour.toLong())
            slots["minute"] = Slot.Number(time.minute.toLong())
        }
        return c.command("alarm.remove", slots)
    }

    private fun matchTimer(c: Ctx): ParseResult? {
        if (timerCancel.find(c.text) != null) {
            val slots = mutableMapOf<String, Slot>()
            if (c.text.contains("все")) slots["all"] = Slot.Flag(true)
            return c.command("timer.cancel", slots)
        }
        if (timerList.matches(c.text)) return c.command("timer.list", emptyMap())
        if (c.text.contains("таймер")) {
            val relative = RelativeTimeParser.scan(c.tokens)
            if (relative != null) {
                return c.command("timer.create", mapOf("durationMillis" to Slot.Number(relative.durationMillis)))
            }
            // «таймер через ноль минут»: длительность не поняли — переспрашиваем, а не молчим.
            if (c.tokens.contains("через")) {
                return c.clarify("На сколько поставить таймер?", "timer.create", emptyMap(), "длительность")
            }
        }
        if (timerCreate.find(c.text) != null) {
            val duration = DurationParser.parse(c.text)
            if (duration == null || duration <= 0L) {
                return c.clarify("На сколько поставить таймер?", "timer.create", emptyMap(), "длительность")
            }
            return c.command("timer.create", mapOf("durationMillis" to Slot.Number(duration)))
        }
        if (timerBare.matches(c.text)) {
            return c.clarify("На сколько поставить таймер?", "timer.create", emptyMap(), "длительность")
        }
        return null
    }

    private fun matchReminder(c: Ctx): ParseResult? {
        val match = reminder.find(c.text) ?: return null
        val tailText = match.groupValues[1].trim()
        val tokens = tailText.split(" ").filter { it.isNotBlank() }
        if (tokens.isEmpty()) {
            return c.clarify("О чём напомнить и во сколько?", "reminder.create", emptyMap(), "время", "текст")
        }

        val exclude = mutableSetOf<Int>()
        tokens.forEachIndexed { index, token ->
            if (DateParser.isDateWord(token)) exclude += index
        }
        val time = TimeScanner.scan(tokens)
        if (time != null) {
            for (index in time.startIndex..time.endIndex) exclude += index
        }
        val relative = if (time == null) RelativeTimeParser.scan(tokens) else null
        if (relative != null) {
            for (index in relative.startIndex..relative.endIndex) exclude += index
        }
        var text = tokens.filterIndexed { index, _ -> index !in exclude }.joinToString(" ").trim()
        text = text.removePrefix("что ").removePrefix("мне ").trim()

        if (time == null && relative == null) {
            val known: Map<String, Slot> = if (text.isEmpty()) emptyMap() else mapOf("text" to Slot.Text(text))
            return c.clarify("Во сколько напомнить?", "reminder.create", known, "время")
        }

        val millis = when {
            relative != null -> c.now.plusNanos(relative.durationMillis * 1_000_000L)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
            time != null -> {
                var date = DateParser.find(tailText, c.now) ?: c.now.toLocalDate()
                var trigger = date.atTime(time.hour, time.minute)
                if (trigger.isBefore(c.now)) {
                    date = date.plusDays(1)
                    trigger = date.atTime(time.hour, time.minute)
                }
                trigger.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }
            else -> return null
        }

        if (text.isEmpty()) {
            return c.clarify(
                "О чём напомнить?",
                "reminder.create",
                mapOf("triggerAtMillis" to Slot.Number(millis)),
                "текст",
            )
        }
        return c.command(
            "reminder.create",
            mapOf(
                "triggerAtMillis" to Slot.Number(millis),
                "text" to Slot.Text(text),
            ),
        )
    }

    private fun matchNote(c: Ctx): ParseResult? {
        ideaNote.find(c.text)?.let { match ->
            val tail = match.groupValues[1].trim()
                .removeSuffix("голосом и сохрани")
                .removeSuffix("голосом")
                .removePrefix(":")
                .trim()
            if (tail.isEmpty()) return c.clarify("Что записать в заметку?", "note.create", emptyMap(), "текст")
            return c.command("note.create", mapOf("text" to Slot.Text(tail.removePrefix("что ").trim())))
        }
        val deleteMatch = noteDelete.find(c.text)
        if (deleteMatch != null) {
            val tail = deleteMatch.groupValues[1].trim()
            val slots = mutableMapOf<String, Slot>()
            when {
                c.text.contains("все заметки") || tail.startsWith("все") -> slots["all"] = Slot.Flag(true)
                tail.contains("последн") -> slots["last"] = Slot.Flag(true)
                tail.isNotEmpty() -> slots["selector"] = Slot.Text(tail.removePrefix("про ").trim())
            }
            return c.command("note.delete", slots)
        }
        val createMatch = noteCreate.find(c.text)
        if (createMatch != null) {
            val text = createMatch.groupValues[1].trim().removePrefix("что ").trim()
            if (text.isEmpty()) return c.clarify("Что записать в заметку?", "note.create", emptyMap(), "текст")
            return c.command("note.create", mapOf("text" to Slot.Text(text)))
        }
        return null
    }

    private fun matchCall(c: Ctx): ParseResult? {
        if (callBare.matches(c.text)) return c.clarify("Кому позвонить?", "call.dial", emptyMap(), "контакт")
        val match = call.find(c.text) ?: return null
        var tail = match.groupValues[1].trim()
        if (tail.isEmpty()) return c.clarify("Кому позвонить?", "call.dial", emptyMap(), "контакт")
        val slots = mutableMapOf<String, Slot>()
        if (tail.contains("видео")) {
            slots["video"] = Slot.Flag(true)
            tail = tail
                .replace("по видеосвязи", "")
                .replace("по видео", "")
                .replace("видеозвонок", "")
                .trim()
        }
        if (tail.contains("последний номер")) {
            slots["lastNumber"] = Slot.Flag(true)
            return c.command("call.dial", slots)
        }
        if (tail.isEmpty()) return c.clarify("Кому позвонить?", "call.dial", slots, "контакт")
        slots["name"] = Slot.Text(tail)
        slots["nameKey"] = Slot.Text(Names.canonical(tail))
        return c.command("call.dial", slots)
    }

    /** Входящий звонок: «ответь на звонок», «сбрось звонок». */
    private fun matchIncomingCall(c: Ctx): ParseResult? {
        val head = c.tokens.firstOrNull() ?: return null
        val tail = c.tokens.drop(1).filter { it != "на" }
        val first = tail.firstOrNull() ?: return null
        if (first != "звонок" && first != "звонка" && first != "трубку") return null
        return when (head) {
            "ответь", "прими", "возьми" -> c.command("call.answer", emptyMap())
            "сбрось", "отклони", "отбей" -> c.command("call.reject", emptyMap())
            else -> null
        }
    }

    private fun matchFlashlight(c: Ctx): ParseResult? {
        val match = flashlight.find(c.text) ?: return null
        val on = match.groupValues[1] == "включи"
        return c.command("flashlight.set", mapOf("on" to Slot.Flag(on)))
    }

    private fun matchWifi(c: Ctx): ParseResult? {
        val match = wifi.find(c.text) ?: return null
        val on = match.groupValues[1] == "включи"
        return c.command("wifi.set", mapOf("on" to Slot.Flag(on)))
    }

    private fun matchScreenshot(c: Ctx): ParseResult? {
        if (c.text == "скриншот" || screenshot.find(c.text) != null) {
            return c.command("screen.screenshot", emptyMap())
        }
        return null
    }

    private fun matchJournal(c: Ctx): ParseResult? =
        if (journal.find(c.text) != null) c.command("journal.show", emptyMap()) else null

    private fun matchVolume(c: Ctx): ParseResult? {
        val slots = mutableMapOf<String, Slot>()
        volumePercent.find(c.text)?.let {
            slots["percent"] = Slot.Number(it.groupValues[1].toLong())
            slots["stream"] = Slot.Text(streamOf(c.text))
            return c.command("volume.set", slots)
        }
        if (volumeMute.matches(c.text)) {
            slots["mute"] = Slot.Flag(true)
            return c.command("volume.set", slots)
        }
        if (volumeUp.matches(c.text)) {
            slots["delta"] = Slot.Number(10L)
            return c.command("volume.set", slots)
        }
        if (volumeDown.matches(c.text)) {
            slots["delta"] = Slot.Number(-10L)
            return c.command("volume.set", slots)
        }
        return null
    }

    private fun streamOf(text: String): String = when {
        text.contains("музык") -> "music"
        text.contains("будильник") -> "alarm"
        else -> "ring"
    }

    private fun matchBrightness(c: Ctx): ParseResult? {
        brightnessPercent.find(c.text)?.let {
            return c.command("brightness.set", mapOf("percent" to Slot.Number(it.groupValues[1].toLong())))
        }
        if (brightnessUp.matches(c.text)) {
            return c.command("brightness.set", mapOf("delta" to Slot.Number(20L)))
        }
        if (brightnessDown.matches(c.text)) {
            return c.command("brightness.set", mapOf("delta" to Slot.Number(-20L)))
        }
        return null
    }

    private fun matchRotation(c: Ctx): ParseResult? {
        val match = rotation.find(c.text) ?: return null
        val on = match.groupValues[1] == "включи"
        return c.command("rotation.set", mapOf("on" to Slot.Flag(on)))
    }

    /**
     * Заряд устройства. Фразы про расход батареи приложениями («какие приложения тратят батарею»)
     * и про зарядные станции сюда не попадают: агент говорит «не понял», а не выдумывает ответ.
     */
    private fun matchBattery(c: Ctx): ParseResult? =
        if (batteryWord.containsMatchIn(c.text) && !c.text.contains("приложени")) {
            c.command("battery.status", emptyMap())
        } else {
            null
        }

    /** Исправление первого слова, если распознавание исказило глагол на одну букву. */
    private fun fuzzyFixFirstWord(text: String): String? {
        val tokens = text.split(" ").filter { it.isNotBlank() }
        if (tokens.isEmpty()) return null
        val first = tokens.first()
        if (first.length < 4 || knownFirstWords.contains(first)) return null
        val candidates = knownFirstWords.filter { it.length >= 4 && distance(first, it) == 1 }
        if (candidates.size != 1) return null
        return (listOf(candidates.first()) + tokens.drop(1)).joinToString(" ")
    }

    private fun distance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }
}
