package net.jarvis.agent.tools.local

/** Подписи вариантов выбора: одинаковые подписи различаются номером. */
internal object ChoiceLabels {

    /** Если подписи повторяются — нумерует все: «1) …», «2) …». */
    fun distinct(labels: List<String>): List<String> {
        if (labels.size == labels.toSet().size) return labels
        return labels.mapIndexed { index, label -> (index + 1).toString() + ") " + label }
    }
}