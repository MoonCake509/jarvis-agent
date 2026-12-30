package net.jarvis.agent.core

/**
 * Минимальный JSON без зависимостей: экспорт базы и ответы погодного сервиса.
 * Разбор проверяется на JVM, поэтому модули не тянут ни Android, ни библиотеки.
 */
sealed class JsonValue {

    data class Obj(val entries: Map<String, JsonValue>) : JsonValue()
    data class Arr(val items: List<JsonValue>) : JsonValue()
    data class Str(val value: String) : JsonValue()
    data class Num(val value: Double) : JsonValue()
    data class Bool(val value: Boolean) : JsonValue()
    object Null : JsonValue()

    fun asObj(): Obj? = this as? Obj
    fun asArr(): Arr? = this as? Arr
    fun asStr(): String? = (this as? Str)?.value
    fun asNum(): Double? = (this as? Num)?.value
    fun asLong(): Long? = (this as? Num)?.value?.toLong()
    fun asBool(): Boolean? = (this as? Bool)?.value

    fun get(key: String): JsonValue? = (this as? Obj)?.entries?.get(key)

    fun getString(key: String): String? = get(key)?.asStr()
    fun getLong(key: String): Long? = get(key)?.asLong()
    fun getBool(key: String): Boolean? = get(key)?.asBool()
    fun getArray(key: String): List<JsonValue>? = get(key)?.asArr()?.items
}

object Json {

    fun parse(text: String): JsonValue {
        val reader = Reader(text)
        val value = reader.readValue()
        reader.skipSpaces()
        if (!reader.atEnd()) throw IllegalArgumentException("Лишние данные после JSON")
        return value
    }

    fun parseOrNull(text: String): JsonValue? = try {
        parse(text)
    } catch (e: IllegalArgumentException) {
        null
    }

    fun write(value: JsonValue): String {
        val builder = StringBuilder()
        writeTo(value, builder)
        return builder.toString()
    }

    fun str(value: String): JsonValue = JsonValue.Str(value)
    fun num(value: Long): JsonValue = JsonValue.Num(value.toDouble())
    fun num(value: Int): JsonValue = JsonValue.Num(value.toDouble())
    fun num(value: Double): JsonValue = JsonValue.Num(value)
    fun bool(value: Boolean): JsonValue = JsonValue.Bool(value)
    fun obj(vararg pairs: Pair<String, JsonValue>): JsonValue.Obj = JsonValue.Obj(LinkedHashMap(pairs.toMap()))
    fun arr(items: List<JsonValue>): JsonValue.Arr = JsonValue.Arr(items)

    private fun writeTo(value: JsonValue, builder: StringBuilder) {
        when (value) {
            is JsonValue.Obj -> {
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
            is JsonValue.Arr -> {
                builder.append('[')
                value.items.forEachIndexed { index, item ->
                    if (index > 0) builder.append(',')
                    writeTo(item, builder)
                }
                builder.append(']')
            }
            is JsonValue.Str -> writeString(value.value, builder)
            is JsonValue.Num -> builder.append(number(value.value))
            is JsonValue.Bool -> builder.append(if (value.value) "true" else "false")
            JsonValue.Null -> builder.append("null")
        }
    }

    private fun number(value: Double): String =
        if (!value.isInfinite() && !value.isNaN() && value == Math.floor(value)) {
            value.toLong().toString()
        } else {
            value.toString()
        }

    private fun writeString(text: String, builder: StringBuilder) {
        builder.append('"')
        for (symbol in text) {
            when {
                symbol == '"' -> builder.append("\\\"")
                symbol == '\\' -> builder.append("\\\\")
                symbol == '\n' -> builder.append("\\n")
                symbol == '\r' -> builder.append("\\r")
                symbol == '\t' -> builder.append("\\t")
                symbol < ' ' -> builder.append(String.format("\\u%04x", symbol.code))
                else -> builder.append(symbol)
            }
        }
        builder.append('"')
    }

    private class Reader(private val text: String) {

        private var pos = 0

        fun atEnd(): Boolean = pos >= text.length

        fun skipSpaces() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        fun readValue(): JsonValue {
            skipSpaces()
            if (atEnd()) throw IllegalArgumentException("Неожиданный конец JSON")
            val symbol = text[pos]
            return when {
                symbol == '{' -> readObject()
                symbol == '[' -> readArray()
                symbol == '"' -> JsonValue.Str(readString())
                text.startsWith("true", pos) -> { pos += 4; JsonValue.Bool(true) }
                text.startsWith("false", pos) -> { pos += 5; JsonValue.Bool(false) }
                text.startsWith("null", pos) -> { pos += 4; JsonValue.Null }
                symbol == '-' || symbol.isDigit() -> readNumber()
                else -> throw IllegalArgumentException("Неожиданный символ: " + symbol)
            }
        }

        private fun readObject(): JsonValue.Obj {
            expect('{')
            val entries = LinkedHashMap<String, JsonValue>()
            skipSpaces()
            if (peek() == '}') {
                pos++
                return JsonValue.Obj(entries)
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
            return JsonValue.Obj(entries)
        }

        private fun readArray(): JsonValue.Arr {
            expect('[')
            val items = mutableListOf<JsonValue>()
            skipSpaces()
            if (peek() == ']') {
                pos++
                return JsonValue.Arr(items)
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
            return JsonValue.Arr(items)
        }

        private fun readString(): String {
            expect('"')
            val builder = StringBuilder()
            while (true) {
                if (atEnd()) throw IllegalArgumentException("Незакрытая строка")
                val symbol = text[pos++]
                if (symbol == '"') break
                if (symbol != '\\') {
                    builder.append(symbol)
                    continue
                }
                if (atEnd()) throw IllegalArgumentException("Незакрытая escape-последовательность")
                when (val escape = text[pos++]) {
                    '"' -> builder.append('"')
                    '\\' -> builder.append('\\')
                    '/' -> builder.append('/')
                    'b' -> builder.append('\b')
                    'f' -> builder.append('\u000C')
                    'n' -> builder.append('\n')
                    'r' -> builder.append('\r')
                    't' -> builder.append('\t')
                    'u' -> {
                        if (pos + 4 > text.length) throw IllegalArgumentException("Короткая escape-последовательность")
                        builder.append(text.substring(pos, pos + 4).toInt(16).toChar())
                        pos += 4
                    }
                    else -> throw IllegalArgumentException("Неизвестная escape-последовательность: " + escape)
                }
            }
            return builder.toString()
        }

        private fun readNumber(): JsonValue.Num {
            val start = pos
            while (!atEnd() && (text[pos].isDigit() || text[pos] == '-' || text[pos] == '+' ||
                    text[pos] == '.' || text[pos] == 'e' || text[pos] == 'E')
            ) {
                pos++
            }
            val raw = text.substring(start, pos)
            val value = raw.toDoubleOrNull() ?: throw IllegalArgumentException("Не число: " + raw)
            return JsonValue.Num(value)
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
