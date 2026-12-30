package net.jarvis.agent.tools.system

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Неизвестный номер из журнала звонков: время последнего звонка и сколько раз звонил. */
data class UnknownCall(val number: String, val timeMillis: Long, val count: Int)

/** Ответ журнала звонков: номера, нет разрешения или честный сбой. */
sealed class CallLogResult {
    data class Entries(val calls: List<UnknownCall>) : CallLogResult()
    object NoPermission : CallLogResult()
    data class Failed(val reason: String) : CallLogResult()
}

/** Чтение журнала звонков со сверкой с контактами. */
interface CallLogReader {
    suspend fun unknownCallers(limit: Int): CallLogResult
}

/**
 * «Кто звонил с неизвестного номера»: только факты из журнала звонков.
 * Модель не вызывается: про номера агент ничего не выдумывает.
 */
class UnknownCallersTool(private val reader: CallLogReader) : Tool {

    private var answered: Boolean = false

    override val spec = ToolSpec(
        id = "call.unknown_callers",
        title = "неизвестные звонящие",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(ArgField("limit", ArgType.NUMBER, required = false)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "кто звонил с неизвестных номеров"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        answered = false
        val limit = (args.number("limit") ?: DEFAULT_LIMIT).toInt().coerceIn(1, MAX_LIMIT)
        return when (val result = reader.unknownCallers(limit)) {
            is CallLogResult.Entries -> {
                answered = true
                if (result.calls.isEmpty()) {
                    ToolResult(
                        ok = true,
                        message = "Неизвестных номеров в журнале нет.",
                        data = mapOf("count" to "0"),
                    )
                } else {
                    val text = result.calls.joinToString("; ") { call -> describeCall(call) }
                    ToolResult(
                        ok = true,
                        message = "Неизвестные номера в журнале: " + text + ".",
                        data = mapOf("count" to result.calls.size.toString()),
                    )
                }
            }
            is CallLogResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на чтение журнала звонков и контактов. Выдай его в настройках приложения.",
                failure = "permission:call_log",
            )
            is CallLogResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось прочитать журнал звонков: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Журнал ответил списком (пустой список — честное «нет»); отказ — false. */
    override suspend fun verify(args: Args): Boolean = answered

    private fun describeCall(call: UnknownCall): String {
        val times = when {
            call.count == 1 -> "1 раз"
            call.count in 2..4 -> call.count.toString() + " раза"
            else -> call.count.toString() + " раз"
        }
        return call.number + " (" + times + ", " + timeText(call.timeMillis) + ")"
    }

    private fun timeText(millis: Long): String = try {
        DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.forLanguageTag("ru"))
            .format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
    } catch (e: Exception) {
        millis.toString()
    }

    private companion object {
        const val DEFAULT_LIMIT = 5L
        const val MAX_LIMIT = 20
    }
}
