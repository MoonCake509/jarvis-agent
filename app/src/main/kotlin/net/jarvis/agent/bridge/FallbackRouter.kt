package net.jarvis.agent.bridge

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.Intent
import net.jarvis.agent.core.ToolRegistry
import net.jarvis.agent.llm.LlmRouter
import net.jarvis.agent.llm.PhraseOrigin
import net.jarvis.agent.llm.RouterOutcome
import net.jarvis.agent.llm.RouterRequest
import net.jarvis.agent.llm.ToolHint

/**
 * Запасной разбор: фразу, которую не поняла грамматика, спрашиваем у модели.
 * Модель может только предложить команду из реестра или ответить текстом.
 * Предложенная команда помечается как предложенная агентом и проходит тот же
 * гейт уровней с подтверждением «да» (spec §5, принцип 3).
 *
 * Чужой текст сюда не передаётся: источник всегда фраза владельца, а роутер
 * отклоняет другие источники без вызова модели.
 */
class FallbackRouter(
    private val router: LlmRouter,
    private val registry: ToolRegistry,
) {

    suspend fun route(phrase: String, origin: PhraseOrigin = PhraseOrigin.OWNER_VOICE): RouterOutcome =
        withContext(Dispatchers.IO) {
            router.route(RouterRequest(phrase = phrase, origin = origin, tools = hints()))
        }

    /** Что модель знает о командах: идентификатор, название и имена аргументов. */
    fun hints(): List<ToolHint> = registry.all()
        .filter { it.spec.announced }
        .map { tool -> ToolHint(tool.spec.id, tool.spec.title, tool.spec.args.fields.map { it.name }) }

    /**
     * Предложение модели → намерение ядра. Аргументы приходят текстом и
     * приводятся к типам схемы; аргументы, которых в схеме нет, отбрасываются:
     * выполнять неизвестное нельзя.
     */
    fun toIntent(outcome: RouterOutcome.Command, utteranceId: String): Intent {
        val fields = registry.byId(outcome.proposal.toolId)?.spec?.args?.fields.orEmpty()
        val values = LinkedHashMap<String, ArgValue>()
        for (field in fields) {
            val raw = outcome.proposal.args[field.name] ?: continue
            values[field.name] = convert(field.type, raw)
        }
        return Intent(
            toolId = outcome.proposal.toolId,
            args = Args(values),
            confidence = outcome.proposal.confidence,
            utteranceId = utteranceId,
            phrase = outcome.phrase,
            proposedByAgent = true,
        )
    }

    private fun convert(type: ArgType, raw: String): ArgValue = when (type) {
        ArgType.NUMBER -> raw.trim().toLongOrNull()?.let { ArgValue.Number(it) } ?: ArgValue.Text(raw)
        ArgType.FLAG -> when (raw.trim().lowercase()) {
            "true", "да", "1", "yes" -> ArgValue.Flag(true)
            "false", "нет", "0", "no" -> ArgValue.Flag(false)
            else -> ArgValue.Text(raw)
        }
        ArgType.TEXT_LIST -> ArgValue.TextList(raw.split('|').map { it.trim() }.filter { it.isNotEmpty() })
        ArgType.TEXT -> ArgValue.Text(raw)
    }
}
