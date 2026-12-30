package net.jarvis.agent.bridge

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import net.jarvis.agent.llm.LlmFailure
import net.jarvis.agent.llm.LlmResult
import net.jarvis.agent.llm.LlmRouter
import net.jarvis.agent.llm.PhraseOrigin

private const val MAX_SPOKEN_CHARS = 900

/**
 * Справочный вопрос модели: «сколько калорий в банане», «как пишется слово».
 * Инструментов у модели нет: она отвечает текстом, который читает системный
 * синтез. Вопрос приходит из фразы владельца; тексты Telegram, уведомлений и
 * экрана сюда не попадают (spec §5).
 */
class LlmAskTool(private val router: LlmRouter) : Tool {

    private var answered: String? = null

    override val spec = ToolSpec(
        id = "llm.ask",
        args = ArgsSchema.of(ArgField("question", ArgType.TEXT)),
        level = { _, _ -> 0 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
        title = "спросить модель",
        category = ToolCategory.INFO,
    )

    override fun describe(args: Args): String = "спросить модель: " + (args.text("question") ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val question = args.text("question")?.trim().orEmpty()
        if (question.isEmpty()) {
            return ToolResult(ok = false, message = "Не понял вопрос.", failure = "no_question")
        }
        val result = withContext(Dispatchers.IO) { router.ask(question, PhraseOrigin.OWNER_VOICE) }
        return when (result) {
            is LlmResult.Ok -> {
                answered = result.answer.text
                ToolResult(
                    ok = true,
                    message = spoken(result.answer.text),
                    data = mapOf("model" to result.answer.model),
                )
            }
            is LlmResult.Failed -> ToolResult(
                ok = false,
                message = result.failure.message(),
                failure = failureCode(result.failure),
            )
        }
    }

    /** Модель ответила текстом: проверить это можно только по факту ответа. */
    override suspend fun verify(args: Args): Boolean = answered != null

    private fun spoken(text: String): String =
        if (text.length <= MAX_SPOKEN_CHARS) text else text.take(MAX_SPOKEN_CHARS) + "…"

    private fun failureCode(failure: LlmFailure): String = when (failure) {
        LlmFailure.NotConfigured -> "not_configured"
        LlmFailure.Timeout -> "timeout"
        is LlmFailure.Network -> "network"
        is LlmFailure.Http -> "http_" + failure.code
        is LlmFailure.BadResponse -> "bad_response"
        LlmFailure.EmptyAnswer -> "empty_answer"
        LlmFailure.ForeignText -> "foreign_text"
    }
}
