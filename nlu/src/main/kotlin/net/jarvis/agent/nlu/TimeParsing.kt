package net.jarvis.agent.nlu

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

data class TimeMatch(val hour: Int, val minute: Int, val startIndex: Int, val endIndex: Int)

/** Ищет время в списке токенов: «на 8:25», «в 10», «в восемь двадцать пять», «в 10 вечера». */
object TimeScanner {

    private val prepositions = setOf("в", "во", "на", "к")

    private val unitWords = setOf(
        "минут", "минуты", "минуту", "минутам", "мин",
        "час", "часа", "часов", "часу",
        "секунд", "секунды", "секунду", "секундам", "сек",
    )

    private val dayParts = mapOf("утра" to 0, "дня" to 12, "вечера" to 12, "ночи" to 0)

    private val colonPattern = Regex("^\\d{1,2}[:.]\\d{2}$")

    fun scan(tokens: List<String>): TimeMatch? {
        for (index in tokens.indices) {
            val token = tokens[index]
            if (colonPattern.matches(token)) {
                val parsed = parseColon(token)
                if (parsed != null) return TimeMatch(parsed.first, parsed.second, index, index)
            }
            if (token in prepositions) {
                val match = readAfter(tokens, index + 1, index)
                if (match != null) return match
            }
        }
        return null
    }

    private fun readAfter(tokens: List<String>, from: Int, prepIndex: Int): TimeMatch? {
        if (from >= tokens.size) return null
        val first = tokens[from]
        if (colonPattern.matches(first)) {
            val parsed = parseColon(first) ?: return null
            return TimeMatch(parsed.first, parsed.second, prepIndex, from)
        }
        val hourRead = readNumber(tokens, from) ?: return null
        var hour = hourRead.first
        if (hour !in 0..23) return null
        var index = from + hourRead.second
        if (index < tokens.size && tokens[index] in unitWords) return null
        var minute = 0
        if (index < tokens.size) {
            val minuteRead = readNumber(tokens, index)
            if (minuteRead != null && minuteRead.first in 0..59) {
                minute = minuteRead.first
                index += minuteRead.second
            }
        }
        if (index < tokens.size) {
            val part = dayParts[tokens[index]]
            if (part != null) {
                hour = when {
                    part == 12 && hour < 12 -> hour + 12
                    part == 0 && hour == 12 -> 0
                    else -> hour
                }
                index++
            }
        }
        if (hour !in 0..23) return null
        return TimeMatch(hour, minute, prepIndex, index - 1)
    }

    /** Возвращает число и сколько токенов оно заняло. */
    private fun readNumber(tokens: List<String>, from: Int): Pair<Int, Int>? {
        if (from >= tokens.size) return null
        val first = tokens[from]
        val digit = first.toIntOrNull()
        if (digit != null) return digit to 1
        val ten = Numbers.tens[first]
        if (ten != null) {
            val next = tokens.getOrNull(from + 1)
            val unit = next?.let { Numbers.units[it] }
            return if (unit != null && unit in 1..9) (ten + unit) to 2 else ten to 1
        }
        val unit = Numbers.units[first] ?: return null
        return unit to 1
    }

    private fun parseColon(token: String): Pair<Int, Int>? {
        val parts = token.split(":", ".")
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour to minute
    }
}

/** Длительность: «15 минут», «пятнадцать минут», «полчаса», «1 час 30 минут». */
object DurationParser {

    private val pattern = Regex("(\\d+)\\s*(час(?:а|ов|у)?|минут(?:ы|у|ам)?|мин|секунд(?:ы|у|ам)?|сек)")

    /** «Несколько минут», «пару часов» — это не длительность, такие фразы не угадываем. */
    private val vague = Regex("(^|\\s)(несколько|пару|пара|сколько|много|чуть|примерно)(\\s|$)")

    private val hourAlone = Regex("(^|\\s)час(а|у|ов|ами|ом)?(\\s|$)")
    private val minuteAlone = Regex("(^|\\s)минут(а|ы|у|ам|ами|ой)?(\\s|$)")
    private val secondAlone = Regex("(^|\\s)секунд(а|ы|у|ам|ами|ой)?(\\s|$)")

    fun parse(text: String): Long? {
        val digits = Numbers.wordsToDigits(text)
        var total = 0L
        var found = false
        for (match in pattern.findAll(digits)) {
            val value = match.groupValues[1].toLong()
            val unit = match.groupValues[2]
            total += when {
                unit.startsWith("час") -> value * 3_600_000L
                unit.startsWith("мин") -> value * 60_000L
                else -> value * 1_000L
            }
            found = true
        }
        if (found) return total
        val lower = text.lowercase()
        if (vague.containsMatchIn(lower)) return null
        return when {
            lower.contains("полтора часа") || lower.contains("полторы часа") -> 90L * 60_000L
            lower.contains("полчаса") -> 30L * 60_000L
            hourAlone.containsMatchIn(lower) -> 60L * 60_000L
            minuteAlone.containsMatchIn(lower) -> 60_000L
            secondAlone.containsMatchIn(lower) -> 1_000L
            else -> null
        }
    }
}

/** Дата: «сегодня», «завтра», «послезавтра», дни недели. */
object DateParser {

    private val weekdays = mapOf(
        "понедельник" to 1, "вторник" to 2, "среда" to 3, "среду" to 3, "четверг" to 4,
        "пятница" to 5, "пятницу" to 5, "суббота" to 6, "субботу" to 6, "воскресенье" to 7,
    )

    private val relative = listOf("послезавтра" to 2L, "завтра" to 1L, "сегодня" to 0L)

    fun isDateWord(token: String): Boolean =
        token == "сегодня" || token == "завтра" || token == "послезавтра" || weekdays.containsKey(token)

    fun find(text: String, now: LocalDateTime): LocalDate? {
        for ((word, days) in relative) {
            if (text.contains(word)) return now.toLocalDate().plusDays(days)
        }
        for ((word, dayOfWeek) in weekdays) {
            if (text.contains(word)) {
                var date = now.toLocalDate().plusDays(1)
                val target = DayOfWeek.of(dayOfWeek)
                var guard = 0
                while (date.dayOfWeek != target && guard < 8) {
                    date = date.plusDays(1)
                    guard++
                }
                return date
            }
        }
        return null
    }
}

/** Относительное время: «через минуту», «через 5 минут», «через полчаса», «через два часа». */
data class RelativeMatch(val durationMillis: Long, val startIndex: Int, val endIndex: Int)

object RelativeTimeParser {

    private val lead = setOf("через")

    private val numberWords: Set<String> = Numbers.units.keys + Numbers.tens.keys + Numbers.hundreds.keys

    private val unitWords = setOf(
        "минут", "минуты", "минуту", "минутам", "минутой", "мин",
        "час", "часа", "часов", "часу", "часами", "часов",
        "секунд", "секунды", "секунду", "секундам", "секундой", "сек",
    )

    private val specialWords = setOf("полчаса", "полчасика", "полтора", "полторы")

    /**
     * Ищет «через …» и отдаёт длительность в миллисекундах вместе с занимаемыми токенами,
     * чтобы вызывающий мог убрать их из текста команды. Ноль и мусор («через ноль минут»)
     * возвращают null: агент переспросит, а не упадёт.
     */
    fun scan(tokens: List<String>): RelativeMatch? {
        val start = tokens.indexOfFirst { it in lead }
        if (start < 0) return null
        var index = start + 1
        var end = -1
        while (index < tokens.size) {
            val token = tokens[index]
            val numeric = token.toIntOrNull() != null || token in numberWords
            if (numeric || token in unitWords || token in specialWords) {
                end = index
                index++
            } else {
                break
            }
        }
        if (end < start + 1) return null
        val phrase = tokens.subList(start + 1, end + 1).joinToString(" ")
        val millis = DurationParser.parse(phrase) ?: return null
        if (millis <= 0L) return null
        return RelativeMatch(millis, start, end)
    }

    fun parse(text: String): Long? =
        scan(text.split(" ").filter { it.isNotBlank() })?.durationMillis
}
