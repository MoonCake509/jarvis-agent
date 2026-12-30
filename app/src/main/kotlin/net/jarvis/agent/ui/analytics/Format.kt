package net.jarvis.agent.ui.analytics

import java.util.Locale

/** Как показывать числа на экранах: по-русски, без машинных единиц. */
object Format {

    private val RU = Locale("ru")

    /** 12345.6 → «12 346 ₽». */
    fun money(value: Double): String =
        String.format(RU, "%,.0f", value).replace('\u00A0', ' ').replace('\u202F', ' ') + " ₽"

    /** 7.5 → «7,5». */
    fun number(value: Double): String {
        val rounded = Math.round(value * 10.0) / 10.0
        val text = if (rounded == Math.floor(rounded)) {
            rounded.toLong().toString()
        } else {
            String.format(RU, "%.1f", rounded)
        }
        return text.replace('\u00A0', ' ').replace('\u202F', ' ')
    }

    fun percent(value: Double): String = number(value) + "%"

    fun hours(value: Double): String = number(value) + " ч"

    /** ISO-дата «2026-12-30» или «2026-12-30T10:00:00» → «30.12»; остальное — как есть. */
    fun date(raw: String): String {
        val parts = raw.substringBefore('T').split("-")
        if (parts.size != 3 || parts[0].length != 4 || parts[2].length != 2) return raw
        return parts[2] + "." + parts[1]
    }
}
