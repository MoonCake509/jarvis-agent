package net.jarvis.agent.tools.home

import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue
import java.util.Locale

/** Сущность Home Assistant из ответа GET /api/states. */
internal data class HaEntity(
    val entityId: String,
    val state: String,
    val attributes: Map<String, JsonValue>,
) {
    val domain: String get() = entityId.substringBefore('.', "")
    val friendlyName: String get() = attributes["friendly_name"]?.asStr()?.trim().orEmpty()
    val deviceClass: String get() = attributes["device_class"]?.asStr()?.trim()?.lowercase(Locale.ROOT).orEmpty()
    val unit: String get() = attributes["unit_of_measurement"]?.asStr()?.trim().orEmpty()

    fun attrNumber(name: String): Double? = attributes[name]?.asNum()
}

internal fun parseEntities(body: String): List<HaEntity>? {
    val parsed = Json.parseOrNull(body) ?: return null
    val items = parsed.asArr()?.items ?: return null
    return items.mapNotNull { parseEntity(it) }
}

internal fun parseEntity(value: JsonValue): HaEntity? {
    if (value !is JsonValue.Obj) return null
    val id = value.getString("entity_id")?.trim().orEmpty()
    if (id.isEmpty()) return null
    val state = value.getString("state") ?: ""
    val attributes = value.get("attributes")?.asObj()?.entries ?: emptyMap()
    return HaEntity(id, state, attributes)
}

/**
 * Сверка названий комнат, устройств и сценариев с тем, что сказал владелец.
 * Речь даёт падежные формы («гостиной» против «гостиная»), а Home Assistant
 * часто хранит английские entity_id, поэтому сравниваем по основе слова и
 * подбираем простые английские синонимы комнат.
 */
internal object HaText {

    private val endings = listOf(
        "ами", "ями", "ого", "его", "ому", "ему",
        "ов", "ев", "ей", "ам", "ям", "ах", "ях", "ом", "ем", "ой", "ую",
        "ия", "ие", "ий", "ии", "а", "я", "е", "и", "ы", "у", "ю", "ь",
    )

    private val synonyms = mapOf(
        "гостин" to listOf("living"),
        "спальн" to listOf("bedroom"),
        "кухн" to listOf("kitchen"),
        "ванн" to listOf("bathroom", "bath"),
        "прихож" to listOf("hallway", "entry", "hall"),
        "коридор" to listOf("corridor", "hall"),
        "детск" to listOf("kids", "children", "child"),
        "кабинет" to listOf("office", "study"),
        "балкон" to listOf("balcony"),
        "туалет" to listOf("toilet", "wc"),
        "гараж" to listOf("garage"),
        "двер" to listOf("door"),
        "веранд" to listOf("veranda"),
        "столов" to listOf("dining"),
    )

    private val spaces = Regex("\\s+")

    fun normalize(raw: String): String {
        val lowered = raw.lowercase(Locale.ROOT).replace('ё', 'е')
        val cleared = lowered.map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("")
        return cleared.replace(spaces, " ").trim()
    }

    fun stem(word: String): String {
        for (ending in endings) {
            if (word.length - ending.length >= 3 && word.endsWith(ending)) return word.dropLast(ending.length)
        }
        return word
    }

    fun haystack(entity: HaEntity): String {
        val idWords = entity.entityId.map { if (it == '.' || it == '_' || it == '-') ' ' else it }.joinToString("")
        return normalize(idWords + " " + entity.friendlyName)
    }

    fun matches(entity: HaEntity, wanted: String?): Boolean {
        if (wanted.isNullOrBlank()) return false
        val hay = haystack(entity)
        val normalized = normalize(wanted)
        if (normalized.isEmpty()) return false
        if (hay.contains(normalized)) return true
        val words = normalized.split(' ').filter { it.length >= 2 }
        if (words.isEmpty()) return false
        // Все значимые слова названия должны найтись: иначе «утренний свет»
        // совпадёт с любым сценарием, где есть слово «свет».
        return words.all { word ->
            val stem = stem(word)
            hay.contains(word) || hay.contains(stem) || (synonyms[stem]?.any { hay.contains(it) } ?: false)
        }
    }

    fun isGarage(entity: HaEntity): Boolean {
        val hay = haystack(entity)
        return hay.contains("garage") || hay.contains("гараж")
    }

    fun isKettle(entity: HaEntity): Boolean {
        val hay = haystack(entity)
        return hay.contains("kettle") || hay.contains("чайник")
    }
}

/**
 * Состав сценария из его атрибутов: entity_id или entities бывают строкой
 * через запятую или списком (иногда списком объектов с entity_id).
 * null — состав неизвестен, значит сценарий нельзя считать безопасным.
 */
internal fun sceneMembers(entity: HaEntity): List<String>? {
    val raw = entity.attributes["entity_id"] ?: entity.attributes["entities"] ?: return null
    return when (raw) {
        is JsonValue.Str -> {
            val text = raw.value.trim()
            if (text.isEmpty()) null else text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        }
        is JsonValue.Arr -> raw.items.mapNotNull { item ->
            val direct = item.asStr()?.trim()?.takeIf { it.isNotEmpty() }
            direct ?: item.get("entity_id")?.asStr()?.trim()?.takeIf { it.isNotEmpty() }
        }
        else -> null
    }
}
