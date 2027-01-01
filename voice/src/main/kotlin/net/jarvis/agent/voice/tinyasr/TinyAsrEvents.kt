package net.jarvis.agent.voice.tinyasr

import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue
import net.jarvis.agent.voice.SttEvent

/** Слово распознавания: текст и признак «приклеить к предыдущему без пробела». */
data class TinyAsrWord(val text: String, val join: Boolean = false)

/** Событие сессии tinyasr (push/finish отдают массив таких событий в JSON). */
sealed class TinyAsrEvent {
    data class Commit(val words: List<TinyAsrWord>) : TinyAsrEvent()
    data class Partial(val open: List<TinyAsrWord>, val tail: List<TinyAsrWord>) : TinyAsrEvent()
    data class Replace(val words: List<TinyAsrWord>) : TinyAsrEvent()
    data class EndOfTurn(val at: Double, val probability: Double) : TinyAsrEvent()
    data class Unknown(val type: String) : TinyAsrEvent()
}

/** Разбор JSON событий и сборка текста из слов. */
object TinyAsrEvents {

    fun parse(json: String): List<TinyAsrEvent> {
        val root = Json.parseOrNull(json) ?: return emptyList()
        val items = (root as? JsonValue.Arr)?.items ?: return emptyList()
        return items.map { item ->
            when (val type = item.getString("type").orEmpty()) {
                "commit" -> TinyAsrEvent.Commit(words(item.getArray("words")))
                "replace" -> TinyAsrEvent.Replace(words(item.getArray("words")))
                "partial" -> TinyAsrEvent.Partial(
                    words(item.getArray("open")),
                    words(item.getArray("tail")),
                )
                "eou" -> TinyAsrEvent.EndOfTurn(
                    item.get("at")?.asNum() ?: 0.0,
                    item.get("p")?.asNum() ?: 0.0,
                )
                else -> TinyAsrEvent.Unknown(type)
            }
        }
    }

    /** Пробел между словами ставится, если слово не помечено join. */
    fun join(words: List<TinyAsrWord>): String {
        val builder = StringBuilder()
        words.forEachIndexed { index, word ->
            if (index > 0 && !word.join) builder.append(' ')
            builder.append(word.text)
        }
        return builder.toString()
    }

    private fun words(items: List<JsonValue>?): List<TinyAsrWord> =
        items.orEmpty().mapNotNull { item ->
            val text = item.getString("text") ?: return@mapNotNull null
            TinyAsrWord(text, item.getBool("join") == true)
        }
}

/**
 * Текст одной сессии: окончательные слова, текущий «хвост» и замена всего
 * текста в конце (tinypar). Наружу отдаёт события распознавания приложения.
 */
class TinyAsrTranscript {

    private val committed = mutableListOf<TinyAsrWord>()
    private var partial: List<TinyAsrWord> = emptyList()

    /** Всё, что распознано к этому моменту. */
    val text: String get() = TinyAsrEvents.join(committed + partial).trim()

    /** Только окончательные слова. */
    val committedText: String get() = TinyAsrEvents.join(committed).trim()

    fun accept(events: List<TinyAsrEvent>): List<SttEvent> {
        val out = mutableListOf<SttEvent>()
        for (event in events) {
            when (event) {
                is TinyAsrEvent.Commit -> {
                    committed += event.words
                    partial = emptyList()
                    out += SttEvent.Partial(text)
                }
                is TinyAsrEvent.Partial -> {
                    partial = event.open + event.tail
                    out += SttEvent.Partial(text)
                }
                is TinyAsrEvent.Replace -> {
                    committed.clear()
                    committed += event.words
                    partial = emptyList()
                    out += SttEvent.Partial(text)
                }
                is TinyAsrEvent.EndOfTurn -> Unit
                is TinyAsrEvent.Unknown -> Unit
            }
        }
        return out
    }

    /** Итог сессии: пустой текст — «не расслышал». */
    fun finish(): SttEvent =
        if (text.isBlank()) SttEvent.NoMatch else SttEvent.Final(text, UNKNOWN_CONFIDENCE)

    private companion object {
        /** tinyasr не отдаёт уверенность: полагаемся на разбор фразы, как и с системным движком. */
        const val UNKNOWN_CONFIDENCE = 1.0
    }
}
