package net.jarvis.agent.tools.a11y

/**
 * Сравнение названия чата с именем, которое назвал владелец (блок 17).
 * Каноническая форма слова та же, что в NLU (Names.canonical): «Елена»,
 * «Елене» → «елен»; «маме» → «мама». Точное совпадение — когда все слова
 * названия чата в канонической форме равны словам ключа поиска: группа
 * «Подарок для Елены» точным совпадением для «елен» не считается.
 */
object ChatNames {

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

    private val endings = listOf(
        "ому", "ему", "ой", "ей", "ем", "ом", "ам", "ям", "ах", "ях", "у", "ю", "е", "и", "а", "я",
    )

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

    fun words(raw: String): List<String> =
        raw.trim().lowercase().replace('ё', 'е')
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .map { canonical(it) }

    /** Точное совпадение названия чата с ключом: ни больше, ни меньше слов. */
    fun exact(title: String, key: String): Boolean {
        val titleWords = words(title)
        val keyWords = words(key)
        return titleWords.isNotEmpty() && titleWords == keyWords
    }

    /** Похожее название: в нём встречаются все слова ключа (или их основы) подряд. */
    fun partial(title: String, key: String): Boolean {
        val label = title.trim().lowercase().replace('ё', 'е')
        val keyWords = key.trim().lowercase().replace('ё', 'е')
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
        if (keyWords.isEmpty()) return false
        return keyWords.all { token -> label.contains(token) || label.contains(canonical(token)) }
    }
}

/** Что нашлось на экране результатов поиска чата в WhatsApp. */
sealed class ChatLookup {

    /** Ровно один чат с точным названием — открываем именно его. */
    data class One(val title: String, val node: UiNode) : ChatLookup()

    /** Несколько точных или только похожие — нужен выбор владельца. */
    data class Choose(val titles: List<String>, val nodes: List<UiNode>) : ChatLookup()

    /** Ни одного подходящего чата. */
    object None : ChatLookup()
}

/**
 * Разбор экрана результатов поиска WhatsApp (блок 17): чат выбирается только
 * по точному совпадению названия, а не по куску имени. Частичное совпадение —
 * повод спросить владельца, а не угадывать.
 */
object WhatsAppChats {

    const val SEARCH_ID = "com.whatsapp:id/search"

    private const val MAX_OPTIONS = 5

    fun lookup(tree: ScreenTree, key: String): ChatLookup {
        val rows = candidates(tree)
        val exact = rows.filter { ChatNames.exact(it.label, key) }
        if (exact.isNotEmpty()) {
            if (exact.size == 1) return ChatLookup.One(exact[0].label.trim(), exact[0])
            val shown = exact.take(MAX_OPTIONS)
            return ChatLookup.Choose(shown.map { it.label.trim() }, shown)
        }
        val partial = rows.filter { ChatNames.partial(it.label, key) }
        if (partial.isNotEmpty()) {
            val shown = distinct(partial)
            return ChatLookup.Choose(shown.map { it.label.trim() }, shown)
        }
        return ChatLookup.None
    }

    /** Строка чата с названием, которое владелец выбрал в вопросе-выборе. */
    fun byTitle(tree: ScreenTree, title: String): UiNode? {
        val wanted = title.trim()
        val rows = candidates(tree)
        return rows.firstOrNull { it.label.trim().equals(wanted, ignoreCase = true) }
            ?: rows.firstOrNull { ChatNames.exact(it.label, wanted) }
    }

    /** Поле поиска уже показывает запрос: значит, экран результатов обновился. */
    fun searchShows(tree: ScreenTree, key: String): Boolean {
        val field = tree.nodes.firstOrNull { it.id == SEARCH_ID } ?: return true
        val value = field.text.trim()
        if (value.isEmpty()) return false
        val a = value.lowercase().replace('ё', 'е')
        val b = key.trim().lowercase().replace('ё', 'е')
        return a == b || a.contains(b) || b.contains(a)
    }

    /**
     * Подписи строк результатов: кликабельные узлы, кроме поля поиска; если
     * кликабельных подписей нет — любые непустые подписи, кроме поля ввода.
     */
    private fun candidates(tree: ScreenTree): List<UiNode> {
        val usable = tree.nodes.filter { node ->
            node.id != SEARCH_ID && !node.editable && node.label.isNotBlank() &&
                !node.className.contains("EditText", ignoreCase = true)
        }
        val clickable = usable.filter { it.clickable }
        return if (clickable.isNotEmpty()) clickable else usable
    }

    private fun distinct(nodes: List<UiNode>): List<UiNode> {
        val seen = mutableSetOf<String>()
        val out = mutableListOf<UiNode>()
        for (node in nodes) {
            val title = node.label.trim().lowercase()
            if (seen.add(title)) out += node
            if (out.size >= MAX_OPTIONS) break
        }
        return out
    }
}
