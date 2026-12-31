package net.jarvis.agent.debug

/**
 * Отладочный вход фразой (ADR-079): на эмуляторе нет живого микрофона,
 * поэтому фразу и ответы на подтверждение передаём через extras intent.
 *
 * В release-сборке вход выключен: [handle] с enabled = false ничего не вызывает.
 */

/** Что отладочный вход просит у контроллера: тот же набор, что у кнопок на экране. */
interface DebugActions {
    fun submit(phrase: String)
    fun answerYes()
    fun answerNo()
    fun stopVoice()
    fun undo()
}

/** Значения extras отладочного intent. */
data class DebugExtras(
    val phrase: String? = null,
    val answer: String? = null,
    val cancel: String? = null,
)

/** Разбор extras отладочного intent: какие команды отдать контроллеру. */
object DebugEntry {

    const val EXTRA_PHRASE = "jarvis_phrase"
    const val EXTRA_ANSWER = "jarvis_answer"
    const val EXTRA_CANCEL = "jarvis_cancel"

    /**
     * Выполняет команды из extras и возвращает их число.
     *
     * Порядок фиксирован: сначала отмена (гасим голос), потом ответ на
     * подтверждение, потом фраза. Пустые и неизвестные значения игнорируются.
     */
    fun handle(enabled: Boolean, extras: DebugExtras, actions: DebugActions): Int {
        if (!enabled) return 0
        var done = 0
        when (normalize(extras.cancel)) {
            null -> Unit
            "undo", "отмена", "отмени", "отменить" -> {
                actions.undo()
                done += 1
            }
            else -> {
                // Любое другое значение («voice», «stop», «true») — просто гасим голос.
                actions.stopVoice()
                done += 1
            }
        }
        when (normalize(extras.answer)) {
            "yes", "да", "true" -> {
                actions.answerYes()
                done += 1
            }
            "no", "нет", "false" -> {
                actions.answerNo()
                done += 1
            }
            else -> Unit
        }
        val phrase = extras.phrase?.trim().orEmpty()
        if (phrase.isNotEmpty()) {
            actions.submit(phrase)
            done += 1
        }
        return done
    }

    private fun normalize(value: String?): String? =
        value?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
}