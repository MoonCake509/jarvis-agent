package net.jarvis.agent.core

/** Значение одного аргумента команды. */
sealed class ArgValue {
    data class Text(val value: String) : ArgValue()
    data class Number(val value: Long) : ArgValue()
    data class Flag(val value: Boolean) : ArgValue()
    data class TextList(val value: List<String>) : ArgValue()

    fun render(): String = when (this) {
        is Text -> value
        is Number -> value.toString()
        is Flag -> if (value) "да" else "нет"
        is TextList -> value.joinToString("|")
    }
}

enum class ArgType { TEXT, NUMBER, FLAG, TEXT_LIST }

data class ArgField(val name: String, val type: ArgType, val required: Boolean = true)

/** Схема аргументов инструмента: что ожидаем и что обязательно. */
data class ArgsSchema(val fields: List<ArgField> = emptyList()) {

    fun validate(args: Args): List<String> {
        val problems = mutableListOf<String>()
        for (field in fields) {
            val value = args.values[field.name]
            if (value == null) {
                if (field.required) problems += "нет " + field.name
                continue
            }
            val typeOk = when (field.type) {
                ArgType.TEXT -> value is ArgValue.Text
                ArgType.NUMBER -> value is ArgValue.Number
                ArgType.FLAG -> value is ArgValue.Flag
                ArgType.TEXT_LIST -> value is ArgValue.TextList
            }
            if (!typeOk) problems += "неверный тип " + field.name
        }
        for (name in args.values.keys) {
            if (fields.none { it.name == name }) problems += "лишний аргумент " + name
        }
        return problems
    }

    companion object {
        val EMPTY = ArgsSchema()
        fun of(vararg fields: ArgField) = ArgsSchema(fields.toList())
    }
}

/** Аргументы одного вызова инструмента. */
data class Args(val values: Map<String, ArgValue> = emptyMap()) {

    fun text(name: String): String? = (values[name] as? ArgValue.Text)?.value
    fun number(name: String): Long? = (values[name] as? ArgValue.Number)?.value
    fun flag(name: String): Boolean? = (values[name] as? ArgValue.Flag)?.value
    fun textList(name: String): List<String>? = (values[name] as? ArgValue.TextList)?.value
    fun has(name: String): Boolean = values.containsKey(name)

    fun with(name: String, value: ArgValue): Args = copy(values = values + (name to value))
    fun without(name: String): Args = copy(values = values - name)

    fun render(): String {
        if (values.isEmpty()) return "{}"
        return values.entries
            .sortedBy { it.key }
            .joinToString(separator = ", ", prefix = "{", postfix = "}") { it.key + "=" + it.value.render() }
    }

    companion object {
        val EMPTY = Args()

        fun of(vararg pairs: Pair<String, ArgValue>) = Args(pairs.toMap())

        fun fromValues(raw: Map<String, Any?>): Args {
            val mapped = LinkedHashMap<String, ArgValue>()
            for ((key, value) in raw) {
                when (value) {
                    null -> Unit
                    is String -> mapped[key] = ArgValue.Text(value)
                    is Boolean -> mapped[key] = ArgValue.Flag(value)
                    is Int -> mapped[key] = ArgValue.Number(value.toLong())
                    is Long -> mapped[key] = ArgValue.Number(value)
                    is Double -> mapped[key] = ArgValue.Number(value.toLong())
                    is List<*> -> mapped[key] = ArgValue.TextList(value.filterIsInstance<String>())
                    else -> mapped[key] = ArgValue.Text(value.toString())
                }
            }
            return Args(mapped)
        }
    }
}
