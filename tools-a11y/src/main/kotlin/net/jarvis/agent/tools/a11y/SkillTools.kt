package net.jarvis.agent.tools.a11y

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Clarification
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec

/**
 * Инструменты навыков. Общий контракт: навык собирается из аргументов,
 * запускается движком, а результат переводится в честный ответ — с шагом,
 * на котором навык сломался, и с запасным выходом для владельца.
 */
abstract class SkillTool(protected val runner: SkillRunner) : Tool {

    @Volatile
    protected var lastFinished: SkillResult.Finished? = null

    /** Варианты чатов из последнего вопроса-выбора: id варианта — его номер с 1. */
    @Volatile
    protected var lastChoices: List<String> = emptyList()

    /** Название варианта, выбранного владельцем (аргумент id), или пусто. */
    protected fun chosen(args: Args): String {
        val id = args.number("id") ?: return ""
        return lastChoices.getOrNull(id.toInt() - 1).orEmpty()
    }

    /** Навык по аргументам; null — аргументов не хватает, навык не запускается. */
    protected abstract fun build(args: Args): Skill?

    /** Ответ, когда навык собрать не удалось. */
    protected open fun refusal(args: Args): ToolResult =
        ToolResult(ok = false, message = "Не понял команду.", failure = "bad_args")

    /** Ключ для поиска на экране: каноническая форма имени, если разбор её прислал. */
    protected fun searchKey(args: Args, name: String): String {
        val key = args.text("nameKey")?.trim().orEmpty()
        return if (key.isEmpty()) name else key
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val skill = build(args) ?: return refusal(args)
        val outcome = runner.run(skill)
        if (outcome is SkillResult.Finished) lastFinished = outcome
        if (outcome is SkillResult.Ambiguous) lastChoices = outcome.options
        return toToolResult(skill, outcome)
    }

    override suspend fun verify(args: Args): Boolean = lastFinished != null

    protected fun toToolResult(skill: Skill, outcome: SkillResult): ToolResult = when (outcome) {
        is SkillResult.Finished -> ToolResult(
            ok = true,
            message = if (skill.success.isEmpty()) "Готово: " + skill.title + "." else skill.success,
            data = mapOf(
                "skill" to skill.id,
                "steps" to outcome.log.size.toString(),
                "package" to (outcome.tree?.packageName ?: ""),
            ),
        )
        is SkillResult.Failed -> ToolResult(
            ok = false,
            message = "Не удалось: " + outcome.step + " — " + outcome.reason + "." + fallback(skill),
            failure = "skill_failed",
            data = mapOf("step" to outcome.step),
        )
        is SkillResult.Cancelled -> ToolResult(
            ok = false,
            message = "Отменил навык «" + skill.title + "». Дальше ничего не делаю.",
            failure = "cancelled",
        )
        is SkillResult.Timeout -> ToolResult(
            ok = false,
            message = "Не успел: " + outcome.step + ". Навык «" + skill.title + "» не закончен." + fallback(skill),
            failure = "timeout",
        )
        is SkillResult.Ambiguous -> ToolResult(
            ok = false,
            message = outcome.question,
            failure = "ambiguous",
            clarification = Clarification(outcome.question, outcome.options, outcome.optionIds),
        )
        SkillResult.ServiceUnavailable -> ToolResult(
            ok = false,
            message = "Служба доступности не включена. Включи её в настройках приложения.",
            failure = "service_unavailable",
        )
        is SkillResult.NotAllowed -> ToolResult(
            ok = false,
            message = "Приложение «" + outcome.packageName + "» не входит в список навыка. Ничего не делаю.",
            failure = "package_not_allowed",
        )
    }

    private fun fallback(skill: Skill): String =
        if (skill.fallback.isEmpty()) "" else " " + skill.fallback
}

/** «Отправь сообщение в WhatsApp Елене: …» — уровень 3. */
class WhatsAppSendTool(runner: SkillRunner) : SkillTool(runner) {

    override val spec = ToolSpec(
        id = "skill.whatsapp_send",
        title = "отправить сообщение в WhatsApp",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("name", ArgType.TEXT),
            ArgField("text", ArgType.TEXT),
            ArgField("nameKey", ArgType.TEXT, required = false),
            ArgField("id", ArgType.NUMBER, required = false),
        ),
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val name = chosen(args).ifEmpty { args.text("name").orEmpty() }
        return "отправить в WhatsApp «" + name + "»: «" + args.text("text").orEmpty() + "»"
    }

    override fun build(args: Args): Skill? {
        val name = args.text("name")?.trim().orEmpty()
        val text = args.text("text")?.trim().orEmpty()
        if (name.isEmpty() || text.isEmpty()) return null
        return Skills.whatsappSend(name, text, searchKey(args, name), chosen(args))
    }

    override fun refusal(args: Args): ToolResult = when {
        args.text("name").isNullOrBlank() -> ToolResult(
            ok = false,
            message = "Не понял, кому написать в WhatsApp.",
            failure = "no_contact",
        )
        else -> ToolResult(ok = false, message = "Не понял, что написать в WhatsApp.", failure = "no_text")
    }
}

/** «Ответь на последнее сообщение в WhatsApp» — уровень 3. */
class WhatsAppReplyTool(runner: SkillRunner) : SkillTool(runner) {

    override val spec = ToolSpec(
        id = "skill.whatsapp_reply",
        title = "ответить в WhatsApp",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("text", ArgType.TEXT),
            ArgField("name", ArgType.TEXT, required = false),
            ArgField("nameKey", ArgType.TEXT, required = false),
            ArgField("id", ArgType.NUMBER, required = false),
        ),
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val name = chosen(args).ifEmpty { args.text("name")?.trim().orEmpty() }
        val where = if (name.isEmpty()) "в открытом чате" else "в чате с " + name
        return "ответить " + where + ": «" + args.text("text").orEmpty() + "»"
    }

    override fun build(args: Args): Skill? {
        val text = args.text("text")?.trim().orEmpty()
        if (text.isEmpty()) return null
        val name = args.text("name")?.trim()?.takeIf { it.isNotEmpty() }
        return Skills.whatsappReply(name, text, name?.let { searchKey(args, it) }, chosen(args))
    }

    override fun refusal(args: Args): ToolResult =
        ToolResult(ok = false, message = "Не понял, что ответить в WhatsApp.", failure = "no_text")
}

/** «Отправь голосовое сообщение» — уровень 3. */
class VoiceMessageTool(runner: SkillRunner) : SkillTool(runner) {

    override val spec = ToolSpec(
        id = "skill.voice_message",
        title = "отправить голосовое сообщение",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("name", ArgType.TEXT),
            ArgField("nameKey", ArgType.TEXT, required = false),
            ArgField("id", ArgType.NUMBER, required = false),
        ),
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val name = chosen(args).ifEmpty { args.text("name").orEmpty() }
        return "отправить голосовое сообщение «" + name + "»"
    }

    override fun build(args: Args): Skill? {
        val name = args.text("name")?.trim().orEmpty()
        if (name.isEmpty()) return null
        return Skills.voiceMessage(name, searchKey(args, name), chosen(args))
    }

    override fun refusal(args: Args): ToolResult =
        ToolResult(ok = false, message = "Не понял, кому отправить голосовое сообщение.", failure = "no_contact")
}

/** «Позвони по видеосвязи» через приложение — уровень 3. */
class VideoCallTool(runner: SkillRunner) : SkillTool(runner) {

    override val spec = ToolSpec(
        id = "skill.video_call",
        title = "видеозвонок",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("name", ArgType.TEXT),
            ArgField("nameKey", ArgType.TEXT, required = false),
            ArgField("id", ArgType.NUMBER, required = false),
        ),
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val name = chosen(args).ifEmpty { args.text("name").orEmpty() }
        return "видеозвонок «" + name + "»"
    }

    override fun build(args: Args): Skill? {
        val name = args.text("name")?.trim().orEmpty()
        if (name.isEmpty()) return null
        return Skills.videoCall(name, searchKey(args, name), chosen(args))
    }

    override fun refusal(args: Args): ToolResult =
        ToolResult(ok = false, message = "Не понял, кому позвонить по видеосвязи.", failure = "no_contact")
}

/** Режимы настроек: «режим сна», «режим Работа», «режим чтения», «шрифт». */
class SettingsModeTool(runner: SkillRunner) : SkillTool(runner) {

    override val spec = ToolSpec(
        id = "skill.settings_mode",
        title = "переключить режим в настройках",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(ArgField("mode", ArgType.TEXT), ArgField("on", ArgType.FLAG)),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val mode = SettingsMode.byKey(args.text("mode").orEmpty())
        val title = mode?.title ?: args.text("mode").orEmpty()
        return if (args.flag("on") == true) "включить " + title else "выключить " + title
    }

    override fun build(args: Args): Skill? {
        val mode = SettingsMode.byKey(args.text("mode").orEmpty()) ?: return null
        val on = args.flag("on") ?: return null
        return Skills.settingsMode(mode, on)
    }

    override fun refusal(args: Args): ToolResult = ToolResult(
        ok = false,
        message = "Такого режима я не знаю: " + args.text("mode").orEmpty() + ". Ничего не делаю.",
        failure = "unknown_mode",
    )
}

/** Магазин приложений: установка, обновление, удаление, очистка кэша, поиск. */
class StoreTool(runner: SkillRunner) : SkillTool(runner) {

    override val spec = ToolSpec(
        id = "skill.store",
        title = "приложение в магазине",
        category = ToolCategory.APPS,
        args = ArgsSchema.of(ArgField("action", ArgType.TEXT), ArgField("app", ArgType.TEXT)),
        level = { args, _ -> if (args.text("action")?.trim()?.lowercase() == ACTION_SEARCH) 1 else 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val app = args.text("app").orEmpty()
        return when (args.text("action")?.trim()?.lowercase()) {
            ACTION_INSTALL -> "установить приложение «" + app + "»"
            ACTION_UPDATE -> "обновить приложение «" + app + "»"
            ACTION_UNINSTALL -> "удалить приложение «" + app + "»"
            ACTION_CLEAR_CACHE -> "очистить кэш приложения «" + app + "»"
            ACTION_SEARCH -> "найти в магазине приложение «" + app + "»"
            else -> "действие с приложением «" + app + "»"
        }
    }

    override fun build(args: Args): Skill? {
        val app = args.text("app")?.trim().orEmpty()
        if (app.isEmpty()) return null
        return when (args.text("action")?.trim()?.lowercase()) {
            ACTION_INSTALL -> Skills.storeInstall(app)
            ACTION_UPDATE -> Skills.storeUpdate(app)
            ACTION_UNINSTALL -> Skills.storeUninstall(app)
            ACTION_CLEAR_CACHE -> Skills.storeClearCache(app)
            ACTION_SEARCH -> Skills.storeSearchOnly(app)
            else -> null
        }
    }

    override fun refusal(args: Args): ToolResult = when {
        args.text("app").isNullOrBlank() -> ToolResult(
            ok = false,
            message = "Не понял, с каким приложением работать.",
            failure = "no_app",
        )
        else -> ToolResult(
            ok = false,
            message = "Такого действия с приложением я не знаю: " + args.text("action").orEmpty() + ".",
            failure = "unknown_action",
        )
    }

    companion object {
        const val ACTION_INSTALL = "install"
        const val ACTION_UPDATE = "update"
        const val ACTION_UNINSTALL = "uninstall"
        const val ACTION_CLEAR_CACHE = "clear_cache"
        const val ACTION_SEARCH = "search"
    }
}

/**
 * Заказы: такси, доставка, пицца, столик, билеты, корзина, оформление, отмена.
 * Настроен только сценарий такси; остальное — честный отказ без подтверждения.
 */
class OrderTool(runner: SkillRunner) : SkillTool(runner) {

    override val spec = ToolSpec(
        id = "skill.order",
        title = "заказ в приложении",
        category = ToolCategory.OTHER,
        args = ArgsSchema.of(
            ArgField("kind", ArgType.TEXT),
            ArgField("target", ArgType.TEXT, required = false),
        ),
        level = { args, _ ->
            val kind = OrderKind.byKey(args.text("kind").orEmpty())
            if (kind != null && OrderKind.CONFIGURED.contains(kind)) 3 else 0
        },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val kind = OrderKind.byKey(args.text("kind").orEmpty())
        val title = kind?.title ?: args.text("kind").orEmpty()
        val target = args.text("target")?.trim().orEmpty()
        return if (target.isEmpty()) "заказать: " + title else "заказать: " + title + " — " + target
    }

    override fun build(args: Args): Skill? {
        val kind = OrderKind.byKey(args.text("kind").orEmpty()) ?: return null
        if (!OrderKind.CONFIGURED.contains(kind)) return null
        val target = args.text("target")?.trim().orEmpty()
        return Skills.orderTaxi(if (target.isEmpty()) "домой" else target)
    }

    override fun refusal(args: Args): ToolResult {
        val kind = OrderKind.byKey(args.text("kind").orEmpty())
            ?: return ToolResult(
                ok = false,
                message = "Такого заказа я не знаю: " + args.text("kind").orEmpty() + ". Ничего не делаю.",
                failure = "unknown_kind",
            )
        return ToolResult(
            ok = false,
            message = "Заказ «" + kind.title + "» не настроен: нет приложения и сценария. " +
                "Настроен только заказ такси.",
            failure = "not_configured",
        )
    }
}

/** «Обнови систему»: открыть экран обновления, обновляет владелец. */
class SystemUpdateTool(runner: SkillRunner) : SkillTool(runner) {

    override val spec = ToolSpec(
        id = "skill.system_update",
        title = "обновление системы",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "открыть экран обновления системы"

    override fun build(args: Args): Skill = Skills.systemUpdate()
}

/** «Какие приложения тратят батарею»: навык открывает экран, агент читает его. */
class BatteryUsageTool(runner: SkillRunner) : SkillTool(runner) {

    override val spec = ToolSpec(
        id = "skill.battery_usage",
        title = "расход батареи приложениями",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "показать расход батареи приложениями"

    override fun build(args: Args): Skill = Skills.batteryUsage()

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val skill = build(args)
        val outcome = runner.run(skill)
        if (outcome is SkillResult.Finished) {
            lastFinished = outcome
            val lines = outcome.tree?.texts().orEmpty().take(MAX_LINES)
            val spoken = if (lines.isEmpty()) {
                "Открыл расход заряда, но список приложений на экране не вижу."
            } else {
                "Расход заряда: " + lines.joinToString("; ") + "."
            }
            return ToolResult(
                ok = true,
                message = spoken,
                data = mapOf("lines" to lines.size.toString()),
            )
        }
        return toToolResult(skill, outcome)
    }

    private companion object {
        const val MAX_LINES = 8
    }
}
