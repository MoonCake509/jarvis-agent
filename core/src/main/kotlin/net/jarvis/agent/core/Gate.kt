package net.jarvis.agent.core

/** Намерение: разобранная фраза, готовая к решению гейта. */
data class Intent(
    val toolId: String,
    val args: Args,
    val confidence: Double,
    val utteranceId: String,
    val phrase: String = "",
    val proposedByAgent: Boolean = false,
    val then: List<Intent> = emptyList(),
) {
    fun render(): String = toolId + " " + args.render()
}

enum class ConfirmMode { COUNTDOWN, YES }

data class ConfirmationRequest(
    val toolId: String,
    val args: Args,
    val level: Int,
    val mode: ConfirmMode,
    val prompt: String,
    val windowMillis: Long,
)

enum class AskReason { UNKNOWN_TOOL, LOW_CONFIDENCE, AMBIGUOUS, MISSING_ARGUMENT, NOT_UNDERSTOOD }

enum class RefuseReason { LOCKED_SCREEN, NEEDS_NETWORK }

sealed class GateDecision {
    data class Act(val tool: Tool, val level: Int) : GateDecision()
    data class Confirm(val tool: Tool, val request: ConfirmationRequest) : GateDecision()
    data class AskAgain(
        val reason: AskReason,
        val message: String,
        val options: List<String> = emptyList(),
        val optionIds: List<Long> = emptyList(),
        val allowAll: Boolean = false,
    ) : GateDecision()
    data class Refuse(val reason: RefuseReason, val message: String) : GateDecision()
}

data class GateConfig(
    val minConfidence: Double = 0.75,
    val countdownMillis: Long = 3_000L,
    val yesWindowMillis: Long = 10_000L,
    /** Строгий режим: обратимое действие уровня 1 тоже спрашивает подтверждение. */
    /** Строгий режим включается настройкой на лету: гейт держит одну конфигурацию. */
    var strict: Boolean = false,
)

/**
 * Локальный гейт уровней 0–3 (spec §6). Работает без сети.
 * Уровень считает инструмент по аргументам и состоянию телефона.
 */
class Gate(
    private val registry: ToolRegistry,
    private val config: GateConfig = GateConfig(),
) {

    suspend fun decide(intent: Intent, device: DeviceState): GateDecision {
        val tool = registry.byId(intent.toolId)
            ?: return GateDecision.AskAgain(AskReason.UNKNOWN_TOOL, "Не понял команду. Повтори, пожалуйста.")

        if (intent.confidence < config.minConfidence) {
            return GateDecision.AskAgain(AskReason.LOW_CONFIDENCE, "Не уверен, что расслышал. Повтори ещё раз.")
        }

        val problems = tool.spec.args.validate(intent.args)
        if (problems.isNotEmpty()) {
            return GateDecision.AskAgain(
                AskReason.MISSING_ARGUMENT,
                "Не хватает данных: " + problems.joinToString(", ") + ".",
            )
        }

        if (tool is Clarifiable) {
            val clarification = tool.clarify(intent.args)
            if (clarification != null) {
                return GateDecision.AskAgain(
                    reason = AskReason.AMBIGUOUS,
                    message = clarification.question,
                    options = clarification.options,
                    optionIds = clarification.optionIds,
                    allowAll = clarification.allowAll,
                )
            }
        }

        if (device.locked && !tool.spec.allowedWhenLocked) {
            return GateDecision.Refuse(RefuseReason.LOCKED_SCREEN, "Экран заблокирован. Разблокируй, и я сделаю.")
        }

        if (!tool.spec.offline && device.offline) {
            return GateDecision.Refuse(RefuseReason.NEEDS_NETWORK, "Без сети эта команда не работает.")
        }

        val raw = tool.spec.level(intent.args, device).coerceIn(0, 3)
        val level = if (config.strict && raw == 1 && !tool.spec.exemptFromStrict) 2 else raw
        JarvisLog.d("gate", intent.toolId + ": уровень " + raw + (if (level != raw) " → строгий режим: " + level else ""))
        val description = tool.describe(intent.args)

        if (intent.proposedByAgent) {
            return GateDecision.Confirm(
                tool,
                ConfirmationRequest(
                    toolId = tool.spec.id,
                    args = intent.args,
                    level = level,
                    mode = ConfirmMode.YES,
                    prompt = "Предлагаю: " + description + ". Скажи «да», если согласен.",
                    windowMillis = config.yesWindowMillis,
                ),
            )
        }

        return when (level) {
            0, 1 -> GateDecision.Act(tool, level)
            2 -> GateDecision.Confirm(
                tool,
                ConfirmationRequest(
                    toolId = tool.spec.id,
                    args = intent.args,
                    level = level,
                    mode = ConfirmMode.COUNTDOWN,
                    prompt = description + ". Скажи «отмена», если передумал.",
                    windowMillis = config.countdownMillis,
                ),
            )
            else -> GateDecision.Confirm(
                tool,
                ConfirmationRequest(
                    toolId = tool.spec.id,
                    args = intent.args,
                    level = level,
                    mode = ConfirmMode.YES,
                    prompt = "Прочитаю: " + description + ". Скажи «да», если всё верно.",
                    windowMillis = config.yesWindowMillis,
                ),
            )
        }
    }
}
