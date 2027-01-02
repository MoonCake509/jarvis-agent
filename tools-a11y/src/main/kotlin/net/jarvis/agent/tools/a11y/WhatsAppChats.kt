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
 * Разбор экрана результатов поиска WhatsApp (блок 17; блок 20, ADR-110): чат
 * выбирается только по точному совпадению названия, а не по куску имени.
 *
 * Название чата часто лежит не на самой нажимаемой строке, а внутри неё —
 * в отдельном узле с именем, временем и последним сообщением. Узлы снимка
 * плоские (без родителей), поэтому строка собирается по границам: подпись
 * относится к самому маленькому нажимаемому узлу, внутри которого она лежит.
 * Нажимается всегда строка целиком. Частичное совпадение — повод спросить
 * владельца, а не угадывать.
 */
object WhatsAppChats {

    const val SEARCH_ID = "com.whatsapp:id/search"

    private const val MAX_OPTIONS = 5

    fun lookup(tree: ScreenTree, key: String): ChatLookup {
        val rows = rows(tree)
        val exact = rows.mapNotNull { row -> row.exact(key)?.let { row to it } }
        if (exact.isNotEmpty()) {
            if (exact.size == 1) return ChatLookup.One(exact[0].second, exact[0].first.node)
            val shown = exact.take(MAX_OPTIONS)
            return ChatLookup.Choose(shown.map { it.second }, shown.map { it.first.node })
        }
        val partial = rows.mapNotNull { row -> row.partial(key)?.let { row to it } }
        if (partial.isNotEmpty()) {
            val shown = distinct(partial)
            return ChatLookup.Choose(shown.map { it.second }, shown.map { it.first.node })
        }
        return ChatLookup.None
    }

    /** Строка чата с названием, которое владелец выбрал в вопросе-выборе. */
    fun byTitle(tree: ScreenTree, title: String): UiNode? {
        val wanted = title.trim()
        val rows = rows(tree)
        val same = rows.firstOrNull { row -> row.labels.any { it.equals(wanted, ignoreCase = true) } }
        if (same != null) return same.node
        return rows.firstOrNull { row -> row.labels.any { ChatNames.exact(it, wanted) } }?.node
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

    /** Строка списка: нажимаемый узел и все подписи внутри него. */
    private class Row(val node: UiNode, val labels: List<String>) {

        fun exact(key: String): String? = labels.firstOrNull { ChatNames.exact(it, key) }

        fun partial(key: String): String? = labels.firstOrNull { ChatNames.partial(it, key) }
    }

    /**
     * Строки результатов: каждая подпись привязывается к самому маленькому
     * нажимаемому узлу, внутри которого она лежит. Кликабельных узлов нет —
     * каждая подпись считается строкой сама по себе (как раньше).
     */
    private fun rows(tree: ScreenTree): List<Row> {
        val nodes = tree.nodes
        val usable = nodes.indices.filter { index ->
            val node = nodes[index]
            node.id != SEARCH_ID && !node.editable &&
                !node.className.contains("EditText", ignoreCase = true)
        }
        val clickable = usable.filter { nodes[it].clickable }
        val everyLabelIsRow = clickable.isEmpty()
        val labels = LinkedHashMap<Int, MutableList<String>>()
        for (index in usable) {
            val label = nodes[index].label.trim()
            if (label.isEmpty()) continue
            val rowIndex = if (everyLabelIsRow) index else smallestContainer(nodes, clickable, index)
            if (rowIndex < 0) continue
            labels.getOrPut(rowIndex) { mutableListOf() } += label
        }
        return labels.map { entry -> Row(nodes[entry.key], entry.value) }
    }

    /** Самый маленький нажимаемый узел, внутри которого лежит узел (или он сам). */
    private fun smallestContainer(nodes: List<UiNode>, clickable: List<Int>, index: Int): Int {
        val node = nodes[index]
        var best = -1
        var bestArea = Long.MAX_VALUE
        for (candidate in clickable) {
            val container = nodes[candidate]
            if (candidate != index && !contains(container, node)) continue
            val area = area(container)
            if (area < bestArea) {
                bestArea = area
                best = candidate
            }
        }
        return best
    }

    /** Узел целиком внутри границ контейнера и строго меньше него. */
    private fun contains(container: UiNode, node: UiNode): Boolean {
        if (container.right <= container.left || container.bottom <= container.top) return false
        if (node.right <= node.left || node.bottom <= node.top) return false
        if (node.left < container.left || node.top < container.top) return false
        if (node.right > container.right || node.bottom > container.bottom) return false
        return area(node) < area(container)
    }

    private fun area(node: UiNode): Long =
        (node.right - node.left).toLong() * (node.bottom - node.top).toLong()

    private fun distinct(matches: List<Pair<Row, String>>): List<Pair<Row, String>> {
        val seen = mutableSetOf<String>()
        val out = mutableListOf<Pair<Row, String>>()
        for (match in matches) {
            if (seen.add(match.second.lowercase())) out += match
            if (out.size >= MAX_OPTIONS) break
        }
        return out
    }
}