package net.jarvis.agent.tools.server

/**
 * Сверка названия категории или счёта с тем, что сказал владелец.
 *
 * Речь даёт падежные формы («еду» против «еда», «интернета» против
 * «интернет»), поэтому точное совпадение не годится: сравниваем по вхождению,
 * по основе слова и по расстоянию Левенштейна не больше одной буквы.
 */
object NameMatch {

    private val endings = listOf(
        "ами", "ями", "ого", "его", "ому", "ему",
        "ов", "ев", "ей", "ам", "ям", "ах", "ях", "ом", "ем", "ой", "ую", "ия", "ие", "ий",
        "у", "ю", "е", "и", "а", "я", "ы", "ь",
    )

    fun matches(actual: String, wanted: String): Boolean {
        val a = norm(actual)
        val b = norm(wanted)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        if (minOf(a.length, b.length) >= 3 && (a.contains(b) || b.contains(a))) return true
        val stemA = stem(a)
        val stemB = stem(b)
        if (stemA.length >= 2 && stemA == stemB) return true
        if (a.length >= 3 && b.length >= 3 && distance(a, b) <= 1) return true
        return false
    }

    private fun norm(raw: String): String = raw.trim().lowercase().replace('ё', 'е')

    private fun stem(word: String): String {
        for (ending in endings) {
            if (word.length - ending.length >= 2 && word.endsWith(ending)) {
                return word.dropLast(ending.length)
            }
        }
        return word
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