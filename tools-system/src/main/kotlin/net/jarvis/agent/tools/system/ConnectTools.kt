package net.jarvis.agent.tools.system

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import java.time.Instant
import java.time.ZoneId

/** «Покажи контакты с именем Елена». */
class ContactShowTool(private val contacts: ContactDirectory) : Tool {

    override val spec = ToolSpec(
        id = "contact.show",
        title = "показать контакты",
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

    override fun describe(args: Args): String = "контакты с именем «" + (args.text("name") ?: "") + "»"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val name = args.text("name") ?: ""
        val nameKey = args.text("nameKey") ?: name.lowercase()
        return when (val lookup = contacts.find(nameKey)) {
            is ContactLookup.NoPermission -> ToolResult(
                ok = false,
                message = "Нет доступа к контактам. Выдай разрешение в настройках приложения.",
                failure = "permission:contacts",
            )
            is ContactLookup.Failed -> ToolResult(
                ok = false,
                message = "Не смог посмотреть контакты: " + lookup.reason + ".",
                failure = "contacts_failed",
            )
            is ContactLookup.Found -> {
                if (lookup.contacts.isEmpty()) {
                    ToolResult(
                        ok = true,
                        message = "Контактов с именем «" + name + "» не нашёл.",
                        data = mapOf("count" to "0"),
                    )
                } else {
                    val text = lookup.contacts.take(5).joinToString("; ") { it.name + " " + it.number }
                    ToolResult(
                        ok = true,
                        message = "Контакты с именем «" + name + "»: " + text + ".",
                        data = mapOf("count" to lookup.contacts.size.toString()),
                    )
                }
            }
        }
    }

    override suspend fun verify(args: Args): Boolean = true
}

/** «Добавь контакт Елена, номер такой-то». */
class ContactAddTool(
    private val editor: ContactEditor,
    private val contacts: ContactDirectory,
) : Tool {

    override val spec = ToolSpec(
        id = "contact.add",
        title = "добавить контакт",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("name", ArgType.TEXT),
            ArgField("number", ArgType.TEXT),
            ArgField("nameKey", ArgType.TEXT, required = false),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = "contact.delete",
    )

    override fun describe(args: Args): String =
        "добавить контакт " + (args.text("name") ?: "") + ", номер " + (args.text("number") ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val name = args.text("name")?.trim()
        val number = args.text("number")?.trim()
        if (name.isNullOrEmpty() || number.isNullOrEmpty()) {
            return ToolResult(ok = false, message = "Не понял имя или номер контакта.", failure = "no_args")
        }
        return when (val result = editor.add(name, number)) {
            is ContactEditResult.Done -> ToolResult(
                ok = true,
                message = "Контакт добавлен: " + result.name + ", номер " + number + ".",
                data = mapOf("name" to result.name, "number" to number),
            )
            is ContactEditResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на запись контактов. Выдай его в настройках приложения.",
                failure = "permission:contacts",
            )
            is ContactEditResult.Ambiguous -> ToolResult(
                ok = false,
                message = "С таким именем уже есть контакты: " + result.names.joinToString(", ") + ".",
                failure = "ambiguous",
            )
            is ContactEditResult.NotFound -> ToolResult(
                ok = false,
                message = "Не получилось добавить контакт.",
                failure = "not_found",
            )
            is ContactEditResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось добавить контакт: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val nameKey = args.text("nameKey") ?: args.text("name")?.lowercase() ?: return false
        val number = args.text("number") ?: return false
        val lookup = contacts.find(nameKey)
        return lookup is ContactLookup.Found && lookup.contacts.any { it.number == number }
    }
}

/** «Удали контакт» — уровень 3. */
class ContactDeleteTool(
    private val editor: ContactEditor,
    private val contacts: ContactDirectory,
) : Tool {

    override val spec = ToolSpec(
        id = "contact.delete",
        title = "удалить контакт",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("name", ArgType.TEXT),
            ArgField("nameKey", ArgType.TEXT),
        ),
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "удалить контакт " + (args.text("name") ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val name = args.text("name") ?: ""
        val nameKey = args.text("nameKey") ?: name.lowercase()
        return when (val result = editor.delete(nameKey)) {
            is ContactEditResult.Done -> ToolResult(ok = true, message = "Контакт удалён: " + result.name + ".")
            is ContactEditResult.NoPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на запись контактов. Выдай его в настройках приложения.",
                failure = "permission:contacts",
            )
            is ContactEditResult.NotFound -> ToolResult(
                ok = false,
                message = "Контакт «" + result.name + "» не найден.",
                failure = "not_found",
            )
            is ContactEditResult.Ambiguous -> ToolResult(
                ok = false,
                message = "Подходит несколько контактов: " + result.names.joinToString(", ") + ". Скажи точнее.",
                failure = "ambiguous",
            )
            is ContactEditResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось удалить контакт: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val nameKey = args.text("nameKey") ?: return false
        val lookup = contacts.find(nameKey)
        return lookup is ContactLookup.Found && lookup.contacts.isEmpty()
    }
}

/** «Прочитай последние сообщения» и «кто мне писал сегодня» — по уведомлениям. */
class NotificationReadTool(
    private val center: NotificationCenter,
    private val clock: Clock = SystemClock,
) : Tool {

    override val spec = ToolSpec(
        id = "notification.read",
        title = "прочитать последние сообщения",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("today", ArgType.FLAG, required = false),
            ArgField("senders", ArgType.FLAG, required = false),
            ArgField("limit", ArgType.NUMBER, required = false),
        ),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String =
        if (args.flag("senders") == true) "кто писал сегодня" else "последние сообщения"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        if (!center.available()) {
            return ToolResult(
                ok = false,
                message = "Служба чтения уведомлений не включена. Включи её в настройках приложения.",
                failure = "listener_unavailable",
            )
        }
        val today = args.flag("today") == true || args.flag("senders") == true
        val since = if (today) startOfToday() else 0L
        val limit = (args.number("limit") ?: 5L).toInt().coerceIn(1, 20)
        val items = center.messages(limit, since)
        if (items.isEmpty()) {
            val message = if (today) "Сегодня сообщений не было." else "Новых сообщений нет."
            return ToolResult(ok = true, message = message, data = mapOf("count" to "0"))
        }
        if (args.flag("senders") == true) {
            val senders = items.map { it.sender }.distinct()
            return ToolResult(
                ok = true,
                message = "Сегодня писали: " + senders.joinToString(", ") + ".",
                data = mapOf("count" to senders.size.toString()),
            )
        }
        val text = items.joinToString("; ") { it.sender + ": " + shorten(it.text) }
        return ToolResult(
            ok = true,
            message = "Сообщений " + items.size + ": " + text + ".",
            data = mapOf("count" to items.size.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean = center.available()

    private fun startOfToday(): Long = Instant.ofEpochMilli(clock.nowMillis())
        .atZone(ZoneId.systemDefault())
        .toLocalDate()
        .atStartOfDay(ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()

    private fun shorten(text: String): String = if (text.length <= 80) text else text.take(77) + "..."
}
