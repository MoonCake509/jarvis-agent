package net.jarvis.agent.voice.tinyasr

import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue

/** Запись models.json: языки файла, ссылка на архив и минимальная версия библиотеки. */
data class TinyAsrModelEntry(
    val languages: List<String>,
    val model: String,
    val version: Int,
    /** Ожидаемый SHA-256 архива из models.json; null — берётся из листинга релиза. */
    val sha256: String? = null,
) {

    /** Имя распакованного файла, как его ждёт tinyasr_load_file. */
    val fileName: String
        get() = model.substringAfterLast('/').removeSuffix(".gz")
}

/**
 * Разбор списка моделей и правило версий из INTEGRATION.md: для каждого кода
 * берём запись с максимальной version ≤ версии библиотеки; при равной версии
 * побеждает первая по порядку файла. Коды сравниваются без учёта регистра,
 * «_» и «-» равнозначны.
 */
object TinyAsrModels {

    const val INDEX_URL = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models.json"

    /** Вспомогательные модели: не языки, а части библиотеки. */
    val HELPERS: Set<String> = setOf("tinylid", "tinypar", "silero-vad")

    /** Разбор models.json; битые записи пропускаются, мусор даёт пустой список. */
    fun parse(text: String): List<TinyAsrModelEntry> {
        val root = Json.parseOrNull(text) ?: return emptyList()
        val items = (root as? JsonValue.Arr)?.items ?: return emptyList()
        return items.mapNotNull { item ->
            val languages = item.getArray("languages")?.mapNotNull { it.asStr() } ?: return@mapNotNull null
            val model = item.getString("model") ?: return@mapNotNull null
            val version = item.getLong("version")?.toInt() ?: return@mapNotNull null
            if (languages.isEmpty() || model.isBlank()) return@mapNotNull null
            TinyAsrModelEntry(languages, model, version, item.getString("sha256"))
        }
    }

    fun normalize(code: String): String = code.trim().lowercase().replace('_', '-')

    /** Базовый язык кода: часть до первого «-» или «_». */
    fun baseLanguage(code: String): String = normalize(code).substringBefore('-')

    fun resolve(entries: List<TinyAsrModelEntry>, libVersion: Int): Map<String, TinyAsrModelEntry> {
        val best = LinkedHashMap<String, TinyAsrModelEntry>()
        for (entry in entries) {
            if (entry.version > libVersion) continue
            for (code in entry.languages) {
                val key = normalize(code)
                val current = best[key]
                if (current == null || entry.version > current.version) best[key] = entry
            }
        }
        return best
    }

    /** Языки, которые можно распознавать: без вспомогательных моделей. */
    fun speechLanguages(resolved: Map<String, TinyAsrModelEntry>): List<String> =
        resolved.keys.filterNot { it in HELPERS }
}
