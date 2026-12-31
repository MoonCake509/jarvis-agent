package net.jarvis.agent.nlu

/**
 * Нормализация фразы: регистр, «ё», пунктуация, омофоны и типичные
 * ошибки распознавания. Словарь правок — часть грамматики, а не «магия».
 */
object Normalizer {

    private val phraseFixes = listOf(
        "вай фай" to "wifi",
        "wi fi" to "wifi",
        "скрин шот" to "скриншот",
        "не записывай это в журнал" to "не записывай это",
    )

    /** Омофоны и опечатки распознавания: применяются ко всей фразе. */
    private val asrFixes = mapOf(
        "вайфай" to "wifi",
        "фонарек" to "фонарик",
        "будильнек" to "будильник",
        "завра" to "завтра",
        "завтро" to "завтра",
        "таймиер" to "таймер",
        "скрин" to "скриншот",
        "снимок" to "скриншот",
    )

    /**
     * Формы глагола-триггера. Применяются только к первому слову фразы:
     * в свободном тексте («напомни … позвонить маме») слова владельца не меняем.
     */
    private val verbFixes = mapOf(
        "напомнить" to "напомни",
        "позвонить" to "позвони",
        "записать" to "запиши",
        "удалить" to "удали",
        "включить" to "включи",
        "выключить" to "выключи",
        "отключить" to "отключи",
        "поставить" to "поставь",
        "установить" to "установи",
        "сделать" to "сделай",
        "показать" to "покажи",
        "отменить" to "отмени",
    )

    private val fillers = setOf("джарвис", "пожалуйста", "слушай", "эй", "ну")

    /**
     * Первое слово фразы — инфинитив («позвонить маме»): такая фраза чаще бывает
     * ответом на уточнение, чем новой командой.
     */
    fun isInfinitive(token: String): Boolean =
        verbFixes.containsKey(token.trim().lowercase().replace('ё', 'е'))

    fun normalize(raw: String): String {
        var text = raw.lowercase().replace('ё', 'е')
        text = text.replace(Regex("[^a-zа-я0-9:.]"), " ")
        text = text.replace(Regex("\\s+"), " ").trim()
        for ((from, to) in phraseFixes) {
            text = text.replace(from, to)
        }
        var tokens = text.split(" ").filter { it.isNotBlank() }
        while (tokens.isNotEmpty() && tokens.first() in fillers) {
            tokens = tokens.drop(1)
        }
        val fixed = tokens.mapIndexed { index, token ->
            val asr = asrFixes[token] ?: token
            if (index == 0) verbFixes[asr] ?: asr else asr
        }
        return fixed.joinToString(" ")
    }
}

/** Числительные словами: «пятнадцать минут» → «15 минут», «восемь двадцать пять» → «8 25». */
object Numbers {

    val units = mapOf(
        "ноль" to 0, "один" to 1, "одна" to 1, "два" to 2, "две" to 2, "три" to 3, "четыре" to 4,
        "пять" to 5, "шесть" to 6, "семь" to 7, "восемь" to 8, "девять" to 9, "десять" to 10,
        "одиннадцать" to 11, "двенадцать" to 12, "тринадцать" to 13, "четырнадцать" to 14,
        "пятнадцать" to 15, "шестнадцать" to 16, "семнадцать" to 17, "восемнадцать" to 18,
        "девятнадцать" to 19,
    )

    val tens = mapOf(
        "двадцать" to 20, "тридцать" to 30, "сорок" to 40, "пятьдесят" to 50,
        "шестьдесят" to 60, "семьдесят" to 70, "восемьдесят" to 80, "девяносто" to 90,
    )

    val hundreds = mapOf(
        "сто" to 100, "двести" to 200, "триста" to 300, "четыреста" to 400, "пятьсот" to 500,
        "шестьсот" to 600, "семьсот" to 700, "восемьсот" to 800, "девятьсот" to 900,
    )

    fun wordsToDigits(text: String): String {
        val tokens = text.split(" ").filter { it.isNotBlank() }
        val out = mutableListOf<String>()
        var index = 0
        while (index < tokens.size) {
            val token = tokens[index]
            val hundred = hundreds[token]
            if (hundred != null) {
                var total = hundred
                var next = index + 1
                val ten = tokens.getOrNull(next)?.let { tens[it] }
                if (ten != null) {
                    total += ten
                    next++
                }
                val unit = tokens.getOrNull(next)?.let { units[it] }
                if (unit != null && unit < 10) {
                    total += unit
                    next++
                }
                out += total.toString()
                index = next
                continue
            }
            val ten = tens[token]
            if (ten != null) {
                var total = ten
                var next = index + 1
                val unit = tokens.getOrNull(next)?.let { units[it] }
                if (unit != null && unit < 10) {
                    total += unit
                    next++
                }
                out += total.toString()
                index = next
                continue
            }
            val unit = units[token]
            if (unit != null) {
                out += unit.toString()
                index++
                continue
            }
            out += token
            index++
        }
        return out.joinToString(" ")
    }
}

/** Каноническая форма имени: «маме» → «мама», «Ольге» → «ольг». */
object Names {

    private val kinship = mapOf(
        "мама" to "мама", "маме" to "мама", "маму" to "мама", "мамой" to "мама", "мамочке" to "мама",
        "папа" to "папа", "папе" to "папа", "папу" to "папа", "папой" to "папа",
        "бабушка" to "бабушка", "бабушке" to "бабушка", "бабушку" to "бабушка",
        "дедушка" to "дедушка", "дедушке" to "дедушка", "дедушку" to "дедушка",
        "сестра" to "сестра", "сестре" to "сестра", "сестру" to "сестра",
        "брат" to "брат", "брату" to "брат", "брата" to "брат",
        "жена" to "жена", "жене" to "жена", "жену" to "жена",
        "муж" to "муж", "мужу" to "муж",
        "сын" to "сын", "сыну" to "сын",
        "дочь" to "дочь", "дочери" to "дочь",
    )

    private val endings = listOf("ому", "ему", "ой", "ей", "ем", "ом", "ам", "ям", "ах", "ях", "у", "ю", "е", "и", "а", "я")

    fun canonical(raw: String): String {
        val word = raw.trim().lowercase().replace('ё', 'е')
        kinship[word]?.let { return it }
        for (ending in endings) {
            if (word.length > ending.length + 2 && word.endsWith(ending)) {
                return word.dropLast(ending.length)
            }
        }
        return word
    }
}
