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

    suspend fun decide(intent: Intent, device: DeviceState): GateDecision =
        decideInternal(intent, device, levelFloor = null, explicitYes = false, promptPrefix = null)

    /**
     * Обратное действие «отмени последнее» (блок 21, B1). Проверки те же, что у
     * команды: инструмент, уверенность, аргументы, уточнение, блокировка экрана
     * и офлайн. Уровень — не ниже уровня исходного действия, а подтверждение
     * уровня 2 и 3 всегда явным «да»: по тишине отмена не выполняется.
     */
    suspend fun decideInverse(
        intent: Intent,
        device: DeviceState,
        originalLevel: Int,
        originalPhrase: String,
    ): GateDecision = decideInternal(
        intent,
        device,
        levelFloor = originalLevel,
        explicitYes = true,
        promptPrefix = "Отменить «" + originalPhrase + "»: ",
    )

    private suspend fun decideInternal(
        intent: Intent,
        device: DeviceState,
        levelFloor: Int?,
        explicitYes: Boolean,
        promptPrefix: String?,
    ): GateDecision {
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

        val raw = maxOf(tool.spec.level(intent.args, device), levelFloor ?: 0).coerceIn(0, 3)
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

        return when {
            level <= 1 -> GateDecision.Act(tool, level)
            level == 2 && !explicitYes -> GateDecision.Confirm(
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
                    prompt = (promptPrefix ?: "Прочитаю: ") + description + ". Скажи «да», если всё верно.",
                    windowMillis = config.yesWindowMillis,
                ),
            )
        }
    }
}
