package net.jarvis.agent.llm

/**
 * Минимальный JSON для шлюза: тело запроса chat/completions и разбор ответа.
 * Модуль llm не зависит от ядра (ADR-001), поэтому разбор здесь свой.
 */
sealed class LlmJson {

    data class Obj(val entries: Map<String, LlmJson>) : LlmJson()
    data class Arr(val items: List<LlmJson>) : LlmJson()
    data class Str(val value: String) : LlmJson()
    data class Num(val value: Double) : LlmJson()
    data class Bool(val value: Boolean) : LlmJson()
    object Null : LlmJson()

    fun obj(): Obj? = this as? Obj
    fun arr(): Arr? = this as? Arr
    fun str(): String? = (this as? Str)?.value
    fun num(): Double? = (this as? Num)?.value
    fun bool(): Boolean? = (this as? Bool)?.value

    fun get(key: String): LlmJson? = obj()?.entries?.get(key)
    fun getString(key: String): String? = get(key)?.str()
    fun getNumber(key: String): Double? = get(key)?.num()
    fun getArray(key: String): List<LlmJson>? = get(key)?.arr()?.items

    /**
     * Значение аргумента команды в виде строки: число без «.0», вложенные
     * структуры — JSON, null — пустая строка.
     */
    fun asArgText(): String = when (this) {
        is Str -> value
        is Num -> plain(value)
        is Bool -> if (value) "true" else "false"
        Null -> ""
        else -> write(this)
    }

    companion object {

        private const val SLASH = '\\'
        private const val QUOTE = '"'
        private const val MAX_SAFE_INTEGER = 9_007_199_254_740_992.0

        fun obj(vararg pairs: Pair<String, LlmJson>): Obj = Obj(LinkedHashMap(pairs.toMap()))

        fun arr(items: List<LlmJson>): Arr = Arr(items)

        fun parse(text: String): LlmJson {
            val reader = Reader(text)
            val value = reader.readValue()
            reader.skipSpaces()
            if (!reader.atEnd()) throw IllegalArgumentException("Лишние данные после JSON")
            return value
        }

        fun parseOrNull(text: String): LlmJson? = try {
            parse(text)
        } catch (e: IllegalArgumentException) {
            null
        }

        fun write(value: LlmJson): String {
            val builder = StringBuilder()
            writeTo(value, builder)
            return builder.toString()
        }

        private fun writeTo(value: LlmJson, builder: StringBuilder) {
            when (value) {
                is Obj -> {
                    builder.append('{')
                    var first = true
                    for ((key, item) in value.entries) {
                        if (!first) builder.append(',')
                        first = false
                        writeString(key, builder)
                        builder.append(':')
                        writeTo(item, builder)
                    }
                    builder.append('}')
                }
                is Arr -> {
                    builder.append('[')
                    value.items.forEachIndexed { index, item ->
                        if (index > 0) builder.append(',')
                        writeTo(item, builder)
                    }
                    builder.append(']')
                }
                is Str -> writeString(value.value, builder)
                is Num -> builder.append(plain(value.value))
                is Bool -> builder.append(if (value.value) "true" else "false")
                Null -> builder.append("null")
            }
        }

        /** Число без «.0» у целых значений, которые помещаются в Long без потерь. */
        fun plain(value: Double): String =
            if (!value.isInfinite() && !value.isNaN() && value == Math.floor(value) &&
                Math.abs(value) <= MAX_SAFE_INTEGER
            ) {
                value.toLong().toString()
            } else {
                value.toString()
            }

        private fun writeString(text: String, builder: StringBuilder) {
            builder.append(QUOTE)
            for (symbol in text) {
                when (symbol) {
                    QUOTE -> builder.append(SLASH).append(QUOTE)
                    SLASH -> builder.append(SLASH).append(SLASH)
                    '\n' -> builder.append(SLASH).append('n')
                    '\r' -> builder.append(SLASH).append('r')
                    '\t' -> builder.append(SLASH).append('t')
                    else -> if (symbol < ' ') {
                        builder.append(SLASH).append('u')
                        builder.append(String.format("%04x", symbol.code))
                    } else {
                        builder.append(symbol)
                    }
                }
            }
            builder.append(QUOTE)
        }

        private class Reader(private val text: String) {

            private var pos = 0

            fun atEnd(): Boolean = pos >= text.length

            fun skipSpaces() {
                while (pos < text.length && text[pos].isWhitespace()) pos++
            }

            fun readValue(): LlmJson {
                skipSpaces()
                if (atEnd()) throw IllegalArgumentException("Неожиданный конец JSON")
                val symbol = text[pos]
                return when {
                    symbol == '{' -> readObject()
                    symbol == '[' -> readArray()
                    symbol == QUOTE -> Str(readString())
                    text.startsWith("true", pos) -> {
                        pos += 4
                        Bool(true)
                    }
                    text.startsWith("false", pos) -> {
                        pos += 5
                        Bool(false)
                    }
                    text.startsWith("null", pos) -> {
                        pos += 4
                        Null
                    }
                    symbol == '-' || symbol.isDigit() -> readNumber()
                    else -> throw IllegalArgumentException("Неожиданный символ: " + symbol)
                }
            }

            private fun readObject(): Obj {
                expect('{')
                val entries = LinkedHashMap<String, LlmJson>()
                skipSpaces()
                if (peek() == '}') {
                    pos++
                    return Obj(entries)
                }
                while (true) {
                    skipSpaces()
                    val key = readString()
                    skipSpaces()
                    expect(':')
                    entries[key] = readValue()
                    skipSpaces()
                    val symbol = peek()
                    if (symbol == ',') {
                        pos++
                        continue
                    }
                    if (symbol == '}') {
                        pos++
                        break
                    }
                    throw IllegalArgumentException("Ожидалась запятая или закрывающая скобка объекта")
                }
                return Obj(entries)
            }

            private fun readArray(): Arr {
                expect('[')
                val items = mutableListOf<LlmJson>()
                skipSpaces()
                if (peek() == ']') {
                    pos++
                    return Arr(items)
                }
                while (true) {
                    items += readValue()
                    skipSpaces()
                    val symbol = peek()
                    if (symbol == ',') {
                        pos++
                        continue
                    }
                    if (symbol == ']') {
                        pos++
                        break
                    }
                    throw IllegalArgumentException("Ожидалась запятая или закрывающая скобка массива")
                }
                return Arr(items)
            }

            private fun readString(): String {
                expect(QUOTE)
                val builder = StringBuilder()
                while (true) {
                    if (atEnd()) throw IllegalArgumentException("Незакрытая строка")
                    val symbol = text[pos++]
                    if (symbol == QUOTE) break
                    if (symbol != SLASH) {
                        builder.append(symbol)
                        continue
                    }
                    if (atEnd()) throw IllegalArgumentException("Незакрытая escape-последовательность")
                    when (val escape = text[pos++]) {
                        QUOTE -> builder.append(QUOTE)
                        SLASH -> builder.append(SLASH)
                        '/' -> builder.append('/')
                        'b' -> builder.append('\b')
                        'f' -> builder.append('\u000C')
                        'n' -> builder.append('\n')
                        'r' -> builder.append('\r')
                        't' -> builder.append('\t')
                        'u' -> {
                            if (pos + 4 > text.length) {
                                throw IllegalArgumentException("Короткая escape-последовательность")
                            }
                            builder.append(text.substring(pos, pos + 4).toInt(16).toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("Неизвестная escape-последовательность: " + escape)
                    }
                }
                return builder.toString()
            }

            private fun readNumber(): Num {
                val start = pos
                while (!atEnd() && (text[pos].isDigit() || text[pos] == '-' || text[pos] == '+' ||
                        text[pos] == '.' || text[pos] == 'e' || text[pos] == 'E')
                ) {
                    pos++
                }
                val raw = text.substring(start, pos)
                val value = raw.toDoubleOrNull() ?: throw IllegalArgumentException("Не число: " + raw)
                return Num(value)
            }

            private fun expect(symbol: Char) {
                if (atEnd() || text[pos] != symbol) {
                    throw IllegalArgumentException("Ожидался символ " + symbol)
                }
                pos++
            }

            private fun peek(): Char {
                if (atEnd()) throw IllegalArgumentException("Неожиданный конец JSON")
                return text[pos]
            }
        }
    }
}
