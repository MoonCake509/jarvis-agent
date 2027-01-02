package net.jarvis.agent.bridge

import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ConfirmationAnswer
import net.jarvis.agent.core.Intent
import net.jarvis.agent.core.MetaKind
import net.jarvis.agent.core.Utterance
import net.jarvis.agent.nlu.AnswerKind
import net.jarvis.agent.nlu.ParseResult
import net.jarvis.agent.nlu.Slot
import net.jarvis.agent.nlu.MetaKind as NluMetaKind

/**
 * Мост разбора: результат грамматики превращается в фразу ядра.
 * Здесь же слоты становятся аргументами инструмента — модуль разбора
 * ничего не знает про ядро, а ядро про слоты.
 */
class IntentFactory {

    fun toUtterance(parsed: ParseResult, phrase: String, utteranceId: String): Utterance = when (parsed) {
        is ParseResult.Command -> Utterance.Command(
            Intent(
                toolId = parsed.command.toolId,
                args = Args(parsed.command.slots.mapValues { entry -> entry.value.toArgValue() }),
                confidence = parsed.command.confidence,
                utteranceId = utteranceId,
                phrase = phrase,
            ),
        )
        is ParseResult.ConfirmationAnswer -> Utterance.Answer(
            utteranceId = utteranceId,
            phrase = phrase,
            answer = if (parsed.answer == AnswerKind.YES) ConfirmationAnswer.YES else ConfirmationAnswer.NO,
        )
        is ParseResult.Meta -> Utterance.Meta(
            utteranceId = utteranceId,
            phrase = phrase,
            kind = if (parsed.kind == NluMetaKind.SILENCE_JOURNAL) MetaKind.SILENCE_JOURNAL else MetaKind.UNDO_LAST,
            confidence = parsed.confidence,
        )
        is ParseResult.Correction -> Utterance.Correction(
            utteranceId = utteranceId,
            phrase = phrase,
            from = parsed.from,
            to = parsed.to,
            confidence = parsed.confidence,
        )
        is ParseResult.NeedsClarification -> Utterance.Clarify(
            utteranceId = utteranceId,
            phrase = phrase,
            question = parsed.question,
            missing = parsed.missing,
            confidence = parsed.confidence,
            intent = parsed.toolId?.let { toolId ->
                Intent(
                    toolId = toolId,
                    args = Args(parsed.slots.mapValues { entry -> entry.value.toArgValue() }),
                    confidence = parsed.confidence,
                    utteranceId = utteranceId,
                    phrase = phrase,
                )
            },
        )
        is ParseResult.NotUnderstood -> Utterance.NotUnderstood(
            utteranceId = utteranceId,
            phrase = phrase,
            confidence = parsed.confidence,
        )
    }

    private fun Slot.toArgValue(): ArgValue = when (this) {
        is Slot.Text -> ArgValue.Text(value)
        is Slot.Number -> ArgValue.Number(value)
        is Slot.Flag -> ArgValue.Flag(value)
        is Slot.TextList -> ArgValue.TextList(value)
    }
}
