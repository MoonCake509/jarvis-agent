package net.jarvis.agent.tools.server

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.Json
import net.jarvis.agent.core.JsonValue
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.server.JarvisServerClient
import net.jarvis.agent.server.MailMessage
import net.jarvis.agent.server.ServerResult
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** «Прочитай последние письма»: список и экран почты. */
class MailListTool(
    client: JarvisServerClient,
    private val opener: ScreenOpener,
) : ServerTool(
    ServerSpecs.read("mail.list", "последние письма", ToolCategory.MAIL, ArgField("limit", ArgType.NUMBER, required = false)),
    client,
) {

    override fun describe(args: Args): String = "показать последние письма"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val limit = args.number("limit") ?: 5L
        return speak(client.mailMessages(mapOf("limit" to limit.toString()))) { messages ->
            if (messages.isEmpty()) {
                ok("Писем нет.")
            } else {
                opener.open(ScreenOpener.MAIL)
                val text = messages.take(3).joinToString("; ") { "от " + it.from + " «" + it.subject + "»" }
                ok("Писем: " + messages.size + ". Последние: " + text + ".", mapOf("screen" to ScreenOpener.MAIL))
            }
        }
    }
}

/** «Сколько непрочитанных писем». */
class MailUnreadTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("mail.unread", "непрочитанные письма", ToolCategory.MAIL),
    client,
) {

    override fun describe(args: Args): String = "сколько непрочитанных писем"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult = readJson("/api/v1/mail/unread-count") { json ->
        val count = json.get("count")?.asNum()?.toInt() ?: 0
        ok("Непрочитанных писем: " + count + ".")
    }
}

/** «Найди письмо от банка за ноябрь». */
class MailSearchTool(
    client: JarvisServerClient,
    private val clock: Clock = SystemClock,
) : ServerTool(
    ServerSpecs.read(
        "mail.search",
        "найти письмо",
        ToolCategory.MAIL,
        ArgField("query", ArgType.TEXT),
        ArgField("month", ArgType.TEXT, required = false),
    ),
    client,
) {

    override fun describe(args: Args): String = "найти письмо: " + (args.text("query") ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val query = args.text("query")?.trim().orEmpty()
        if (query.isEmpty()) return refuse("Не понял, что искать в письмах.", "no_query")
        val month = args.text("month")?.trim().orEmpty()
        val prefix = monthPrefix(month)
        val params = mutableMapOf("query" to query)
        if (prefix != null) params["since"] = prefix + "-01"
        return speak(client.mailMessages(params)) { messages ->
            val filtered = if (prefix == null) messages else messages.filter { it.date.startsWith(prefix) }
            if (filtered.isEmpty()) {
                ok("Писем про «" + query + "»" + (if (prefix == null) "" else " за " + month) + " не нашёл.")
            } else {
                val text = filtered.take(3).joinToString("; ") { it.date + " от " + it.from + " «" + it.subject + "»" }
                ok("Нашёл писем: " + filtered.size + ". " + text + ".")
            }
        }
    }

    /** «ноябрь» → «2026-11»: год берём текущий, а если месяц ещё не наступил — прошлый. */
    private fun monthPrefix(month: String): String? {
        if (month.isEmpty()) return null
        val number = MONTHS[month.lowercase().replace('ё', 'е')] ?: return null
        val today = LocalDateTime.ofInstant(Instant.ofEpochMilli(clock.nowMillis()), ZoneId.systemDefault()).toLocalDate()
        var year = today.year
        if (number > today.monthValue) year -= 1
        return year.toString() + "-" + (if (number < 10) "0" + number else number.toString())
    }

    private companion object {
        val MONTHS = mapOf(
            "январь" to 1, "февраль" to 2, "март" to 3, "апрель" to 4, "май" to 5, "июнь" to 6,
            "июль" to 7, "август" to 8, "сентябрь" to 9, "октябрь" to 10, "ноябрь" to 11, "декабрь" to 12,
        )
    }
}

/** «Суммируй письма за неделю». */
class MailSummaryTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("mail.summary", "сводка по письмам", ToolCategory.MAIL, ArgField("period", ArgType.TEXT, required = false)),
    client,
) {

    override fun describe(args: Args): String = "сводка по письмам за " + Say.period(args.text("period") ?: "week")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val period = args.text("period") ?: "week"
        return readJson("/api/v1/mail/summary", mapOf("period" to period)) { json ->
            val total = json.get("total")?.asNum()?.toInt() ?: 0
            val unread = json.get("unread")?.asNum()?.toInt() ?: 0
            val text = json.getString("text")
            if (total == 0) {
                ok("За " + Say.period(period) + " писем нет.")
            } else {
                ok("За " + Say.period(period) + " писем " + total + ", непрочитанных " + unread + ". " + (text ?: ""))
            }
        }
    }
}

/** Общая часть: какое письмо имеем в виду. */
internal object MailResolver {

    suspend fun resolve(client: JarvisServerClient, id: String?): MailMessage? {
        if (!id.isNullOrBlank()) {
            return when (val result = client.mailMessages(mapOf("limit" to "1"))) {
                is ServerResult.Ok -> result.value.firstOrNull { it.id == id }
                is ServerResult.Failed -> null
            }
        }
        return when (val result = client.mailMessages(mapOf("limit" to "1"))) {
            is ServerResult.Ok -> result.value.firstOrNull()
            is ServerResult.Failed -> null
        }
    }
}

/** «Покажи вложения из письма». */
class MailAttachmentsTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("mail.attachments", "вложения письма", ToolCategory.MAIL, ArgField("id", ArgType.TEXT, required = false)),
    client,
) {

    override fun describe(args: Args): String = "показать вложения письма"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val message = MailResolver.resolve(client, args.text("id"))
            ?: return refuse("Писем нет: не из чего смотреть вложения.", "no_mail")
        return readJson("/api/v1/mail/messages/" + encode(message.id)) { json ->
            val attachments = json.getArray("attachments").orEmpty()
            if (attachments.isEmpty()) {
                ok("В письме «" + message.subject + "» вложений нет.")
            } else {
                val text = attachments.joinToString("; ") {
                    (it.getString("name") ?: "файл") + " (" + Say.number((it.get("size")?.asNum() ?: 0.0) / 1024.0) + " КБ)"
                }
                ok("В письме «" + message.subject + "» вложений: " + attachments.size + ". " + text + ".")
            }
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}

/** «Скачай файл из письма»: файл сохраняется в телефоне. */
class MailDownloadTool(
    client: JarvisServerClient,
    private val sink: AttachmentSink,
) : ServerTool(
    ServerSpecs.write(
        "mail.download_attachment",
        "скачать вложение",
        ToolCategory.MAIL,
        ArgField("id", ArgType.TEXT, required = false),
        ArgField("name", ArgType.TEXT, required = false),
    ),
    client,
) {

    override fun describe(args: Args): String = "скачать вложение из письма"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val message = MailResolver.resolve(client, args.text("id"))
            ?: return refuse("Писем нет: нечего скачивать.", "no_mail")
        val wanted = args.text("name")?.trim().orEmpty()
        val details = client.get("/api/v1/mail/messages/" + URLEncoder.encode(message.id, "UTF-8"))
        val attachments = (details as? ServerResult.Ok)?.value?.getArray("attachments").orEmpty()
        if (attachments.isEmpty()) return refuse("В письме «" + message.subject + "» вложений нет.", "no_attachments")
        val chosen = if (wanted.isEmpty()) {
            attachments.first()
        } else {
            attachments.firstOrNull { (it.getString("name") ?: "").contains(wanted, ignoreCase = true) }
        } ?: return refuse("Вложения «" + wanted + "» в письме нет.", "attachment_not_found")
        val name = chosen.getString("name") ?: "file"
        val path = "/api/v1/mail/messages/" + URLEncoder.encode(message.id, "UTF-8") +
            "/attachments/" + URLEncoder.encode(name, "UTF-8")
        return when (val result = client.download(path)) {
            is ServerResult.Failed -> failed(result)
            is ServerResult.Ok -> {
                val saved = sink.save(name, result.value)
                if (saved == null) {
                    refuse("Не смог сохранить файл в телефоне.", "save_failed")
                } else {
                    ok("Скачал «" + name + "» из письма «" + message.subject + "».", mapOf("path" to saved))
                }
            }
        }
    }
}

/** «Отправь письмо Елене: тема и текст такие-то»: внешнее действие, уровень 3. */
class MailSendTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.external(
        "mail.send",
        "отправить письмо",
        ToolCategory.MAIL,
        ArgField("to", ArgType.TEXT),
        ArgField("subject", ArgType.TEXT),
        ArgField("text", ArgType.TEXT),
    ),
    client,
) {

    override fun describe(args: Args): String =
        "отправить письмо на «" + (args.text("to") ?: "") + "», тема «" + (args.text("subject") ?: "") + "»: " + (args.text("text") ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val to = args.text("to")?.trim().orEmpty()
        val subject = args.text("subject")?.trim().orEmpty()
        val text = args.text("text")?.trim().orEmpty()
        if (to.isEmpty() || text.isEmpty()) {
            return refuse("Не понял, кому и что отправить.", "no_args")
        }
        val body = Json.obj(
            "to" to Json.str(to),
            "subject" to Json.str(subject),
            "text" to Json.str(text),
        )
        return speak(client.post("/api/v1/mail/send", body)) {
            ok("Письмо на «" + to + "» отправлено.")
        }
    }
}

/** «Ответь на последнее письмо»: внешнее действие, уровень 3. */
class MailReplyTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.external(
        "mail.reply",
        "ответить на письмо",
        ToolCategory.MAIL,
        ArgField("text", ArgType.TEXT),
        ArgField("id", ArgType.TEXT, required = false),
    ),
    client,
) {

    override fun describe(args: Args): String = "ответить на письмо: " + (args.text("text") ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val text = args.text("text")?.trim().orEmpty()
        if (text.isEmpty()) return refuse("Не понял, что ответить.", "no_text")
        val message = MailResolver.resolve(client, args.text("id"))
            ?: return refuse("Писем нет: отвечать не на что.", "no_mail")
        val body = Json.obj("text" to Json.str(text))
        return speak(client.post("/api/v1/mail/messages/" + URLEncoder.encode(message.id, "UTF-8") + "/reply", body)) {
            ok("Ответил на письмо «" + message.subject + "».")
        }
    }
}

/** Вспомогательное: строка письма для списков. */
internal fun mailLine(message: MailMessage): String =
    message.date + " от " + message.from + " «" + message.subject + "»"

/** Вспомогательное: разбор вложений без тела письма. */
internal fun attachmentNames(json: JsonValue): List<String> =
    json.getArray("attachments").orEmpty().map { it.getString("name") ?: "файл" }

/** Дата сегодняшнего дня для инструментов почты. */
internal fun todayOf(clock: Clock): LocalDate =
    LocalDateTime.ofInstant(Instant.ofEpochMilli(clock.nowMillis()), ZoneId.systemDefault()).toLocalDate()