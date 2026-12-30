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

/**
 * Результат поиска последнего исходящего звонка контакту.
 * Found несёт имя из журнала, время звонка и сколько дней прошло —
 * считает реализация журнала, потому что только она знает часовой пояс звонка.
 */
sealed class CallLookup {
    data class Found(val name: String, val lastCallMillis: Long, val daysAgo: Long) : CallLookup()
    object NoCalls : CallLookup()
    object NoPermission : CallLookup()
    data class Failed(val reason: String) : CallLookup()
}

/** Порт чтения истории исходящих звонков по имени контакта. */
interface CallHistoryReader {
    suspend fun lastCallTo(nameKey: String): CallLookup
}

/**
 * «Давно не звонил маме»: смотрит последний исходящий звонок в журнале.
 * Сам решение о «давно» принимает по порогу в днях, а не модель: так ответ
 * проверяем и не зависит от догадок.
 */
class ProactiveCallReminderTool(
    private val reader: CallHistoryReader,
    private val thresholdDays: Int = DEFAULT_THRESHOLD_DAYS,
) : Tool {

    private var answered: Boolean = false

    override val spec = ToolSpec(
        id = "proactive.call_reminder",
        title = "давно ли звонил",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("name", ArgType.TEXT),
            ArgField("nameKey", ArgType.TEXT),
        ),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String =
        "давно ли звонил " + (args.text("name")?.trim().orEmpty().ifEmpty { args.text("nameKey")?.trim().orEmpty() }.ifEmpty { "контакт" })

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        answered = false
        val display = args.text("name")?.trim().orEmpty()
            .ifEmpty { args.text("nameKey")?.trim().orEmpty() }
            .ifEmpty { "контакту" }
        val key = args.text("nameKey")?.trim().orEmpty()
            .ifEmpty { args.text("name")?.trim()?.lowercase(Locale.forLanguageTag("ru")).orEmpty() }
        if (key.isEmpty()) {
            return ToolResult(
                ok = false,
                message = "Не указано имя контакта для проверки журнала звонков.",
                failure = "no_name",
            )
        }
        return when (val result = reader.lastCallTo(key)) {
            is CallLookup.Found -> {
                answered = true
                val overdue = result.daysAgo > thresholdDays
                val tail = if (overdue) " Давно не звонил — позвони." else ""
                ToolResult(
                    ok = true,
                    message = "Последний раз звонил " + display + " " + agoText(result.daysAgo) +
                        " (" + dateText(result.lastCallMillis) + ")." + tail,
                    data = mapOf(
                        "name" to result.name,
                        "days_ago" to result.daysAgo.toString(),
                        "last_call" to isoDateText(result.lastCallMillis),
                        "threshold_days" to thresholdDays.toString(),
                        "overdue" to if (overdue) "да" else "нет",
                    ),
                )
            }
            is CallLookup.NoCalls -> {
                answered = true
                ToolResult(
                    ok = true,
                    message = "В журнале звонков нет исходящих звонков " + display + ".",
                    data = mapOf("count" to "0", "nameKey" to key),
                )
            }
            is CallLookup.NoPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на чтение журнала звонков. Выдай его в настройках Android: " +
                    "Настройки → Приложения → Jarvis → Разрешения → Телефон и звонки.",
                failure = "permission:call_log",
            )
            is CallLookup.Failed -> ToolResult(
                ok = false,
                message = "Не получилось прочитать журнал звонков: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Журнал ответил данными (звонок найден или звонков нет); отказ — false. */
    override suspend fun verify(args: Args): Boolean = answered

    private fun agoText(days: Long): String = when {
        days <= 0L -> "сегодня"
        days == 1L -> "вчера"
        else -> days.toString() + " " + dayWord(days) + " назад"
    }

    private fun dayWord(days: Long): String {
        val mod100 = days % 100
        val mod10 = days % 10
        return when {
            mod100 in 11..14 -> "дней"
            mod10 == 1L -> "день"
            mod10 in 2..4 -> "дня"
            else -> "дней"
        }
    }

    private fun dateText(millis: Long): String = try {
        DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.forLanguageTag("ru"))
            .format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
    } catch (e: Exception) {
        millis.toString()
    }

    private fun isoDateText(millis: Long): String = try {
        DateTimeFormatter.ISO_LOCAL_DATE
            .format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
    } catch (e: Exception) {
        millis.toString()
    }

    private companion object {
        const val DEFAULT_THRESHOLD_DAYS = 7
    }
}
