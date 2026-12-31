package net.jarvis.agent.core.tools

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.InverseAction
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import kotlin.math.abs

/**
 * Что агент умеет сделать со своим голосом. Реализует контроллер голосовой
 * петли; в тестах — двойник.
 */
interface VoiceControl {
    fun stopListening(): String
    fun isListening(): Boolean

    /** Последняя фраза, которую агент сказал вслух; null — говорить нечего. */
    fun repeatLast(): String?

    /** Громкость синтеза в процентах; null — синтезатор недоступен. */
    fun volumeLevel(): Int?

    /** Сдвинуть громкость синтеза; возвращает новый уровень или null. */
    fun setVolumeDelta(delta: Int): Int?
}

/** «Повтори» и «Скажи ещё раз». */
class AgentRepeatTool(private val voice: VoiceControl) : Tool {

    override val spec = ToolSpec(
        id = "agent.repeat",
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = true,
        inverse = null,
        title = "повторить последний ответ",
        category = ToolCategory.AGENT,
    )

    override fun describe(args: Args): String = "повторить последний ответ"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val last = voice.repeatLast()
            ?: return ToolResult(ok = false, message = "Нечего повторять: я ещё ничего не говорил.", failure = "nothing_to_repeat")
        return ToolResult(ok = true, message = last)
    }

    override suspend fun verify(args: Args): Boolean = voice.repeatLast() != null
}

/** «Громче» и «Тише»: громкость синтеза агента, а не динамика телефона. */
class AgentTtsVolumeTool(private val voice: VoiceControl) : Tool {

    private var expected: Int? = null

    override val spec = ToolSpec(
        id = "agent.tts_volume",
        args = ArgsSchema.of(ArgField("delta", ArgType.NUMBER)),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = true,
        inverse = "agent.tts_volume",
        title = "громче или тише",
        category = ToolCategory.AGENT,
    )

    override fun describe(args: Args): String =
        if ((args.number("delta") ?: 0L) >= 0L) "говорить громче" else "говорить тише"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val delta = args.number("delta")?.toInt()
            ?: return ToolResult(ok = false, message = "Не понял, громче или тише.", failure = "no_delta")
        val before = voice.volumeLevel()
            ?: return ToolResult(ok = false, message = "Синтезатор речи недоступен.", failure = "unavailable")
        val after = voice.setVolumeDelta(delta)
            ?: return ToolResult(ok = false, message = "Не получилось поменять громкость речи.", failure = "failed")
        expected = after
        val message = if (after == before) {
            "Громкость речи уже " + after + " процентов."
        } else if (delta >= 0) {
            "Говорю громче: " + after + " процентов."
        } else {
            "Говорю тише: " + after + " процентов."
        }
        return ToolResult(
            ok = true,
            message = message,
            inverse = InverseAction("agent.tts_volume", Args.of("delta" to ArgValue.Number(-delta.toLong()))),
            data = mapOf("percent" to after.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean {
        val target = expected ?: return false
        val current = voice.volumeLevel() ?: return false
        return abs(current - target) <= 1
    }
}

/** «Перестань слушать»: микрофон выключается, агент ждёт нажатия. */
class AgentStopListeningTool(private val voice: VoiceControl) : Tool {

    override val spec = ToolSpec(
        id = "agent.stop_listening",
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = true,
        inverse = null,
        title = "перестать слушать",
        category = ToolCategory.AGENT,
        exemptFromStrict = true,
    )

    override fun describe(args: Args): String = "перестать слушать"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        if (!voice.isListening()) {
            return ToolResult(ok = true, message = "Я и так не слушаю.")
        }
        return ToolResult(ok = true, message = voice.stopListening())
    }

    override suspend fun verify(args: Args): Boolean = !voice.isListening()
}
