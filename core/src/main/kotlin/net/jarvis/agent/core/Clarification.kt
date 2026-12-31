package net.jarvis.agent.core

/**
 * Ожидающее уточнение: шаблон команды, которую владелец начал, чего в ней
 * не хватает и до какого момента ждём ответ.
 *
 * Уточнение — продолжение команды, а не новая команда: короткая фраза
 * дополняет intent, а не разбирается с нуля (ADR-078).
 */
class PendingClarification(
    val intent: Intent,
    val missing: List<String>,
    val utteranceId: String,
    val question: String,
    val startedAtMillis: Long,
    val windowMillis: Long = DEFAULT_WINDOW_MILLIS,
    /** Варианты ответа на вопрос-выбор из инструмента (Clarifiable); у NLU-уточнений пусто. */
    val options: List<String> = emptyList(),
    /** id записей для вариантов выбора (параллельный options список). */
    val optionIds: List<Long> = emptyList(),
    /** Инструмент умеет аргумент all: «оба»/«все» выбирает все варианты. */
    val allowAll: Boolean = false,
) {
    val deadlineMillis: Long get() = startedAtMillis + windowMillis

    fun isExpired(nowMillis: Long): Boolean = nowMillis >= deadlineMillis

    companion object {
        /** Столько ждём ответа на уточнение: как окно подтверждения, но дольше — на ответ нужно время. */
        const val DEFAULT_WINDOW_MILLIS = 60_000L
    }
}

/** Что разбор фразы-ответа сделал с ожидающим уточнением. */
sealed class ClarificationOutcome {

    /** Шаблон дополнен. remaining пуст — можно выполнять, иначе спрашиваем дальше. */
    data class Filled(val args: Args, val remaining: List<String>, val question: String) : ClarificationOutcome()

    /** Фраза не подошла к недостающим слотам: переспрашиваем то же самое. */
    data class Rejected(val question: String) : ClarificationOutcome()

    /** Пришла полная новая команда: уточнение снимается, новая команда важнее. */
    object NewCommand : ClarificationOutcome()
}

/**
 * Порт доразбора фразы-ответа. Ядро не знает про грамматику: реализация
 * живёт в модуле приложения, где встречаются разбор и ядро.
 */
interface ClarificationResolver {
    fun resolve(pending: PendingClarification, phrase: String, nowMillis: Long): ClarificationOutcome
}