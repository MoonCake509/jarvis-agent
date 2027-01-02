package net.jarvis.agent.tools.a11y

/**
 * Слепок живого узла службы доступности: всё, по чему его можно сопоставить
 * с узлом снимка.
 */
data class LiveNode(
    val id: String = "",
    val text: String = "",
    val description: String = "",
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
)

/**
 * Совпадение узла снимка с живым узлом (блок 20, ADR-110).
 *
 * У строк списка один id на все строки: «com.whatsapp:id/row_root» у каждой.
 * По одному id нужную строку не отличить — клик ушёл бы в первую. Поэтому
 * сначала ищем узел, совпадающий ещё и по границам, потом — по всем непустым
 * полям, и только в крайнем случае — по любому полю, как раньше.
 */
object NodeMatch {

    /** Есть ли у узла снимка хоть одно поле, по которому его можно узнать. */
    fun recognisable(wanted: UiNode): Boolean =
        wanted.id.isNotEmpty() || wanted.text.isNotEmpty() || wanted.description.isNotEmpty()

    /** Все непустые поля обязаны совпасть. */
    fun identity(wanted: UiNode, live: LiveNode): Boolean {
        if (!recognisable(wanted)) return false
        if (wanted.id.isNotEmpty() && !wanted.id.equals(live.id, ignoreCase = true)) return false
        if (wanted.text.isNotEmpty() && !wanted.text.equals(live.text, ignoreCase = true)) return false
        if (wanted.description.isNotEmpty() &&
            !wanted.description.equals(live.description, ignoreCase = true)
        ) {
            return false
        }
        return true
    }

    /** То же плюс границы: нужно, когда у нескольких узлов один id. */
    fun withBounds(wanted: UiNode, live: LiveNode): Boolean {
        if (!identity(wanted, live)) return false
        if (wanted.right <= wanted.left || wanted.bottom <= wanted.top) return false
        return wanted.left == live.left && wanted.top == live.top &&
            wanted.right == live.right && wanted.bottom == live.bottom
    }

    /** Прежнее правило: совпало любое из полей. */
    fun any(wanted: UiNode, live: LiveNode): Boolean {
        if (wanted.id.isNotEmpty() && wanted.id.equals(live.id, ignoreCase = true)) return true
        if (wanted.text.isNotEmpty() && wanted.text.equals(live.text, ignoreCase = true)) return true
        if (wanted.description.isNotEmpty() &&
            wanted.description.equals(live.description, ignoreCase = true)
        ) {
            return true
        }
        return false
    }
}