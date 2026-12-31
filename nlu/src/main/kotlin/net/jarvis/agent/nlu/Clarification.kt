package net.jarvis.agent.nlu

import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Что получилось из фразы-ответа на уточнение: слоты шаблона,
 * чего ещё не хватает и вопрос по первому недостающему слоту.
 */
data class ClarificationFill(
    val slots: Map<String, Slot>,
    val remaining: List<String>,
    val question: String,
)

/**
 * Доразбор короткой фразы-ответа на уточнение: «через минуту», «в 7:40»,
 * «на 15 минут», «маме», «про хлеб».
 *
 * Уточнение — продолжение команды, а не новая команда: фраза дополняет
 * шаблон (toolId + уже известные слоты), а не разбирается с нуля.
 * null — фраза не подошла ни к одному недостающему слоту: агент переспрашивает.
 */
object ClarificationParser {

    private const val DEFAULT_HOUR = 9

    /** Слова, которые снимаются с начала фразы-ответа. */
    private val servicePrefixes = setOf(
        "что", "мне", "про", "пожалуйста", "джарвис", "то", "чтобы", "на", "в", "во",
    )

    /** Служебные слова, которые не попадают в текст, когда время и текст берутся из одной фразы. */
    private val serviceWords = setOf(
        "что", "мне", "про", "пожалуйста", "джарвис", "то", "чтобы", "на", "в", "во", "к", "через",
    )

    fun fill(
        toolId: String,
        known: Map<String, Slot>,
        missing: List<String>,
        phrase: String,
        now: LocalDateTime,
    ): ClarificationFill? {
        val normalized = Normalizer.normalize(phrase)
        val tokens = normalized.split(" ").filter { it.isNotBlank() }
        if (tokens.isEmpty()) return null
        val clean = cleanText(phrase)
        val slots = LinkedHashMap<String, Slot>(known)
        val remaining = mutableListOf<String>()
        var filledAny = false

        val timeNeeded = missing.contains("время")
        val textNeeded = missing.contains("текст")
        // «завтра в 10 позвонить маме» отвечает сразу и на время, и на текст.
        val leftover = if (timeNeeded && textNeeded) leftoverText(tokens) else ""

        for (slot in missing) {
            when (slot) {
                "время" -> {
                    val value = fillTime(toolId, tokens, normalized, now)
                    if (value == null) {
                        remaining += slot
                    } else {
                        slots.putAll(value)
                        filledAny = true
                    }
                }
                "длительность" -> {
                    val value = fillDuration(toolId, tokens, normalized)
                    if (value == null) {
                        remaining += slot
                    } else {
                        slots.putAll(value)
                        filledAny = true
                    }
                }
                "текст" -> {
                    val value = if (timeNeeded) leftover else clean
                    if (value.isEmpty()) {
                        remaining += slot
                    } else {
                        slots["text"] = Slot.Text(value)
                        filledAny = true
                    }
                }
                "контакт" -> {
                    val value = fillContact(toolId, tokens, clean)
                    if (value == null) {
                        remaining += slot
                    } else {
                        slots.putAll(value)
                        filledAny = true
                    }
                }
                "название" -> {
                    if (clean.isEmpty()) {
                        remaining += slot
                    } else {
                        slots["listName"] = Slot.Text(ListNames.canonical(clean))
                        filledAny = true
                    }
                }
                else -> remaining += slot
            }
        }

        if (!filledAny) return null
        val question = remaining.firstOrNull()?.let { questionFor(toolId, it) } ?: ""
        return ClarificationFill(slots, remaining, question)
    }

    /** Вопрос по оставшемуся слоту — только про него, без повтора уже сказанного. */
    fun questionFor(toolId: String, slot: String): String = when (slot) {
        "время" -> when (toolId) {
            "alarm.create" -> "На какое время поставить будильник?"
            "reminder.create" -> "Во сколько напомнить?"
            else -> "Во сколько?"
        }
        "длительность" -> when (toolId) {
            "timer.create" -> "На сколько поставить таймер?"
            "reminder.snooze" -> "На сколько отложить напоминания?"
            else -> "На сколько?"
        }
        "текст" -> when (toolId) {
            "reminder.create" -> "О чём напомнить?"
            "note.create" -> "Что записать в заметку?"
            else -> "Что записать?"
        }
        "контакт" -> "Кому позвонить?"
        "название" -> "Как назвать список?"
        else -> "Уточни, пожалуйста."
    }

    /** Текст фразы без служебных слов в начале и без знаков. */
    fun cleanText(phrase: String): String {
        var text = phrase.lowercase().replace('ё', 'е')
        text = text.replace(Regex("[^a-zа-я0-9:.\\s]"), " ")
        text = text.replace(Regex("\\s+"), " ").trim()
        var tokens = text.split(" ").filter { it.isNotBlank() }
        while (tokens.isNotEmpty() && tokens.first() in servicePrefixes) {
            tokens = tokens.drop(1)
        }
        return tokens.joinToString(" ")
    }

    private fun leftoverText(tokens: List<String>): String {
        val drop = mutableSetOf<Int>()
        tokens.forEachIndexed { index, token ->
            if (DateParser.isDateWord(token)) drop += index
        }
        TimeScanner.scan(tokens)?.let { for (index in it.startIndex..it.endIndex) drop += index }
        RelativeTimeParser.scan(tokens)?.let { for (index in it.startIndex..it.endIndex) drop += index }
        return tokens
            .filterIndexed { index, token -> index !in drop && token !in serviceWords }
            .joinToString(" ")
            .trim()
    }

    private fun fillTime(
        toolId: String,
        tokens: List<String>,
        normalized: String,
        now: LocalDateTime,
    ): Map<String, Slot>? {
        val absolute = TimeScanner.scan(tokens)
        val relative = if (absolute == null) RelativeTimeParser.scan(tokens) else null
        val date = DateParser.find(normalized, now)
        if (absolute == null && relative == null && date == null) return null

        val moment = when {
            relative != null -> now.plusNanos(relative.durationMillis * 1_000_000L)
            absolute != null -> (date ?: now.toLocalDate()).atTime(absolute.hour, absolute.minute)
            else -> (date ?: now.toLocalDate()).atTime(DEFAULT_HOUR, 0)
        }

        return when (toolId) {
            "alarm.create" -> {
                if (absolute == null && relative == null) return null
                val slots = mutableMapOf<String, Slot>(
                    "hour" to Slot.Number(moment.hour.toLong()),
                    "minute" to Slot.Number(moment.minute.toLong()),
                )
                val day = when {
                    date != null -> date
                    relative != null && moment.toLocalDate() != now.toLocalDate() -> moment.toLocalDate()
                    else -> null
                }
                if (day != null) slots["dateEpochDay"] = Slot.Number(day.toEpochDay())
                slots
            }
            "reminder.create" -> {
                var at = moment
                if (absolute != null && date == null && at.isBefore(now)) at = at.plusDays(1)
                mapOf(
                    "triggerAtMillis" to Slot.Number(
                        at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                    ),
                )
            }
            else -> null
        }
    }

    private fun fillDuration(
        toolId: String,
        tokens: List<String>,
        normalized: String,
    ): Map<String, Slot>? {
        val millis = RelativeTimeParser.scan(tokens)?.durationMillis
            ?: DurationParser.parse(normalized)
            ?: return null
        if (millis <= 0L) return null
        return when (toolId) {
            "timer.create" -> mapOf("durationMillis" to Slot.Number(millis))
            "reminder.snooze" -> mapOf("minutes" to Slot.Number(millis / 60_000L))
            else -> null
        }
    }

    private fun fillContact(toolId: String, tokens: List<String>, clean: String): Map<String, Slot>? {
        if (toolId != "call.dial") return null
        if (clean.isEmpty()) return null
        // «в 7:40» — это время, а не контакт: переспрашиваем, а не звоним.
        if (TimeScanner.scan(tokens) != null) return null
        if (RelativeTimeParser.scan(tokens) != null) return null

        val slots = mutableMapOf<String, Slot>()
        if (clean.contains("последний номер")) {
            slots["lastNumber"] = Slot.Flag(true)
            return slots
        }
        val digits = clean.filter { it.isDigit() }
        if (digits.length >= 5) {
            slots["number"] = Slot.Text(clean.filter { it.isDigit() || it == '+' })
            return slots
        }
        slots["name"] = Slot.Text(clean)
        slots["nameKey"] = Slot.Text(Names.canonical(clean))
        return slots
    }
}