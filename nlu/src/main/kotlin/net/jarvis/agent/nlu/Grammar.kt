package net.jarvis.agent.nlu

import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Контекст разбора одной фразы: нормализованный текст, его токены,
 * уверенность (минимум из уверенности разбора и распознавания) и «сейчас».
 * Общий для всех групп команд, поэтому лежит отдельно от Nlu.
 */
class Ctx(
    val text: String,
    val confidence: Double,
    val now: LocalDateTime,
    /** Фраза владельца как есть: со знаками и регистром. Нужна справочным вопросам модели. */
    val raw: String = text,
) {

    val tokens: List<String> = text.split(" ").filter { it.isNotBlank() }

    fun command(toolId: String, slots: Map<String, Slot> = emptyMap()): ParseResult.Command =
        ParseResult.Command(ParsedCommand(toolId, slots, confidence))

    fun clarify(question: String, vararg missing: String): ParseResult.NeedsClarification =
        ParseResult.NeedsClarification(question, missing.toList(), confidence)

    /** Уточнение с шаблоном: инструмент и уже известные слоты, которых не хватает — в missing. */
    fun clarify(
        question: String,
        toolId: String,
        slots: Map<String, Slot>,
        vararg missing: String,
    ): ParseResult.NeedsClarification =
        ParseResult.NeedsClarification(question, missing.toList(), confidence, toolId, slots)

    /**
     * Дата и время из хвоста фразы: «купить хлеб на завтра» → завтра в 9:00
     * и текст «купить хлеб». Слова даты, времени и предлоги перед ними из текста
     * убираются. null — ни даты, ни времени в хвосте нет.
     */
    fun moment(tail: String, defaultHour: Int = 9): Moment? {
        val tokens = tail.split(" ").filter { it.isNotBlank() }
        if (tokens.isEmpty()) return null
        val drop = mutableSetOf<Int>()
        tokens.forEachIndexed { index, token ->
            if (DateParser.isDateWord(token)) {
                drop += index
                val previous = tokens.getOrNull(index - 1)
                if (previous == "на" || previous == "в" || previous == "во") drop += index - 1
            }
        }
        val time = TimeScanner.scan(tokens)
        if (time != null) {
            for (index in time.startIndex..time.endIndex) drop += index
        }
        val date = DateParser.find(tail, now)
        if (date == null && time == null) return null
        val base = date ?: now.toLocalDate()
        var trigger = base.atTime(time?.hour ?: defaultHour, time?.minute ?: 0)
        if (date == null && trigger.isBefore(now)) trigger = trigger.plusDays(1)
        val text = tokens.filterIndexed { index, _ -> index !in drop }.joinToString(" ").trim()
        return Moment(
            millis = trigger.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            text = text,
            hasDate = date != null,
            hasTime = time != null,
        )
    }
}

/** Момент из фразы и текст без слов даты и времени. */
data class Moment(val millis: Long, val text: String, val hasDate: Boolean, val hasTime: Boolean)

/** Имена списков в канонической форме: «список покупок» и «список покупки» — один список. */
object ListNames {

    private val known = mapOf(
        "покупок" to "покупки",
        "покупкам" to "покупки",
        "покупки" to "покупки",
        "продуктов" to "продукты",
        "продуктам" to "продукты",
        "продукты" to "продукты",
        "дел" to "дела",
        "делам" to "дела",
        "дела" to "дела",
    )

    fun canonical(raw: String): String {
        val key = raw.trim().lowercase().replace('ё', 'е')
        return known[key] ?: key
    }
}
