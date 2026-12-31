package net.jarvis.agent.bridge

import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ClarificationOutcome
import net.jarvis.agent.core.ClarificationResolver
import net.jarvis.agent.core.PendingClarification
import net.jarvis.agent.nlu.ChoiceFill
import net.jarvis.agent.nlu.ClarificationParser
import net.jarvis.agent.nlu.Normalizer
import net.jarvis.agent.nlu.Nlu
import net.jarvis.agent.nlu.ParseResult
import net.jarvis.agent.nlu.Slot
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Мост доразбора уточнений: пока ждём уточнение, короткая фраза сначала
 * предлагается как ответ на него, и только потом — как новая команда.
 *
 * Полная новая команда (грамматика дала команду, и фраза начинается с
 * повелительного наклонения) снимает уточнение: новая команда важнее.
 * Фраза с инфинитивом («позвонить маме») — это текст ответа, а не команда.
 */
class BridgeClarificationResolver(private val nlu: Nlu) : ClarificationResolver {

    override fun resolve(
        pending: PendingClarification,
        phrase: String,
        nowMillis: Long,
    ): ClarificationOutcome {
        val parsed = nlu.parse(phrase)
        val choice = if (pending.options.isNotEmpty()) {
            ClarificationParser.choose(
                phrase,
                pending.options,
                pending.optionIds,
                pending.allowAll,
            )
        } else {
            null
        }
        if (parsed is ParseResult.Command && !startsWithInfinitive(phrase)) {
            // «Все напоминания» или «Все таймеры» при вопросе выбора — это ответ
            // «все», а не команда списка: выбор важнее совпавшей команды.
            if (choice !is ChoiceFill.All) return ClarificationOutcome.NewCommand
        }
        if (pending.options.isNotEmpty()) {
            val chosen = choice ?: return ClarificationOutcome.Rejected(pending.question)
            val args = when (chosen) {
                is ChoiceFill.All -> pending.intent.args.with("all", ArgValue.Flag(true))
                is ChoiceFill.One -> pending.intent.args.with("id", ArgValue.Number(chosen.id))
            }
            return ClarificationOutcome.Filled(args, emptyList(), "")
        }
        val known = pending.intent.args.values.mapValues { entry -> entry.value.toSlot() }
        val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), ZoneId.systemDefault())
        val fill = ClarificationParser.fill(pending.intent.toolId, known, pending.missing, phrase, now)
            ?: return ClarificationOutcome.Rejected(pending.question)
        return ClarificationOutcome.Filled(
            args = Args(fill.slots.mapValues { entry -> entry.value.toArgValue() }),
            remaining = fill.remaining,
            question = fill.question,
        )
    }

    private fun startsWithInfinitive(phrase: String): Boolean {
        val first = phrase.trim().lowercase().replace('ё', 'е')
            .split(" ")
            .firstOrNull { it.isNotBlank() }
            ?.replace(Regex("[^a-zа-я]"), "")
            ?: return false
        return Normalizer.isInfinitive(first)
    }

    private fun ArgValue.toSlot(): Slot = when (this) {
        is ArgValue.Text -> Slot.Text(value)
        is ArgValue.Number -> Slot.Number(value)
        is ArgValue.Flag -> Slot.Flag(value)
        is ArgValue.TextList -> Slot.TextList(value)
    }

    private fun Slot.toArgValue(): ArgValue = when (this) {
        is Slot.Text -> ArgValue.Text(value)
        is Slot.Number -> ArgValue.Number(value)
        is Slot.Flag -> ArgValue.Flag(value)
        is Slot.TextList -> ArgValue.TextList(value)
    }
}