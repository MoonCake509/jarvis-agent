package net.jarvis.agent.tools.system

import kotlinx.coroutines.delay
import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Clarifiable
import net.jarvis.agent.core.Clarification
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec

/** Сценарий 9: «Позвони маме» — уровень 2, видеозвонок — уровень 3. */
class CallDialTool(
    private val contacts: ContactDirectory,
    private val dialer: Dialer,
    private val callControl: CallControl,
    private val verifyWindowMillis: Long = 5_000L,
    private val verifyStepMillis: Long = 200L,
) : Tool, Clarifiable {

    private var dialed: String? = null

    override val spec = ToolSpec(
        id = "call.dial",
        title = "позвонить",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.of(
            ArgField("name", ArgType.TEXT, required = false),
            ArgField("nameKey", ArgType.TEXT, required = false),
            ArgField("number", ArgType.TEXT, required = false),
            ArgField("video", ArgType.FLAG, required = false),
            ArgField("lastNumber", ArgType.FLAG, required = false),
        ),
        level = { args, _ -> if (args.flag("video") == true) 3 else 2 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val video = if (args.flag("video") == true) " по видеосвязи" else ""
        val number = args.text("number")
        return when {
            number != null -> "позвонить на номер " + number + video
            args.flag("lastNumber") == true -> "позвонить на последний номер" + video
            else -> "позвонить " + (args.text("name") ?: "по имени") + video
        }
    }

    override suspend fun clarify(args: Args): Clarification? {
        if (args.text("number") != null || args.flag("lastNumber") == true) return null
        val name = args.text("name")
        val nameKey = args.text("nameKey")
        if (name == null || nameKey == null) {
            return Clarification("Кому позвонить?", listOf("маме", "последний номер"))
        }
        return when (val lookup = contacts.find(nameKey)) {
            is ContactLookup.NoPermission -> Clarification(
                "Нет доступа к контактам. Выдай разрешение в настройках приложения и повтори.",
            )
            is ContactLookup.Failed -> Clarification(
                "Не смог посмотреть контакты (" + lookup.reason + "). Повтори, пожалуйста.",
            )
            is ContactLookup.Found -> when {
                lookup.contacts.isEmpty() -> Clarification(
                    "Не нашёл контакт «" + name + "». Скажи, кому позвонить, или назови номер.",
                )
                lookup.contacts.size > 1 -> {
                    val options = lookup.contacts.take(4).map { it.name + " " + it.number }
                    Clarification("Кому позвонить: " + options.joinToString("; ") + "?", options)
                }
                else -> null
            }
        }
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val video = args.flag("video") == true
        val explicit = args.text("number")
        val target: String
        val label: String
        if (explicit != null) {
            target = explicit
            label = "номер " + explicit
        } else if (args.flag("lastNumber") == true) {
            val last = dialer.lastNumber()
                ?: return ToolResult(
                    ok = false,
                    message = "Не смог узнать последний номер: нет доступа к журналу звонков.",
                    failure = "last_number_unavailable",
                )
            target = last
            label = "последний номер " + last
        } else {
            val name = args.text("name")
            val nameKey = args.text("nameKey")
            if (name == null || nameKey == null) {
                return ToolResult(ok = false, message = "Не понял, кому позвонить.", failure = "no_target")
            }
            val lookup = contacts.find(nameKey)
            if (lookup is ContactLookup.NoPermission) {
                return ToolResult(
                    ok = false,
                    message = "Нет доступа к контактам. Выдай разрешение в настройках приложения.",
                    failure = "permission:contacts",
                )
            }
            if (lookup is ContactLookup.Failed) {
                return ToolResult(
                    ok = false,
                    message = "Не смог посмотреть контакты: " + lookup.reason + ".",
                    failure = "contacts_failed",
                )
            }
            val found = (lookup as ContactLookup.Found).contacts
            if (found.isEmpty()) {
                return ToolResult(ok = false, message = "Не нашёл контакт «" + name + "».", failure = "contact_not_found")
            }
            if (found.size > 1) {
                return ToolResult(
                    ok = false,
                    message = "Подходит несколько контактов — скажи точнее.",
                    failure = "ambiguous",
                )
            }
            target = found[0].number
            label = found[0].name
        }

        return when (val result = dialer.dial(target, video)) {
            is DialResult.Placed -> {
                dialed = target
                ToolResult(
                    ok = true,
                    message = "Звоню: " + label + ".",
                    data = mapOf("number" to target),
                )
            }
            is DialResult.Manual -> ToolResult(
                ok = false,
                message = "Сам набрать не смог (" + result.reason + "). " +
                    "Открыл набор номера " + target + " — нажми вызов.",
                failure = "manual",
            )
            is DialResult.NeedsPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на звонки: " + result.permission + ".",
                failure = "permission:" + result.permission,
            )
            is DialResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось позвонить: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        if (dialed == null) return false
        if (callControl.state() == CallState.OFFHOOK) return true
        // Трубка поднимается не мгновенно: на медленном устройстве между
        // ACTION_CALL и OFFHOOK проходит несколько секунд.
        var waited = 0L
        while (verifyStepMillis > 0 && waited < verifyWindowMillis) {
            delay(verifyStepMillis)
            waited += verifyStepMillis
            if (callControl.state() == CallState.OFFHOOK) return true
        }
        return false
    }
}

/** «Ответь на звонок»: при входящем звонке фраза и есть подтверждение. */
class CallAnswerTool(private val callControl: CallControl) : Tool {

    override val spec = ToolSpec(
        id = "call.answer",
        title = "ответить на звонок",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.EMPTY,
        level = { _, device -> if (device.incomingCall) 0 else 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "ответить на звонок"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        return when (callControl.state()) {
            CallState.UNKNOWN -> ToolResult(
                ok = false,
                message = "Не могу определить, есть ли звонок: нет доступа к состоянию вызова.",
                failure = "state_unknown",
            )
            CallState.RINGING -> if (callControl.answer()) {
                ToolResult(ok = true, message = "Ответил на звонок.")
            } else {
                ToolResult(
                    ok = false,
                    message = "Не смог ответить: нет прав на управление вызовами.",
                    failure = "failed",
                )
            }
            else -> ToolResult(ok = true, message = "Звонка нет.")
        }
    }

    override suspend fun verify(args: Args): Boolean = callControl.state() != CallState.RINGING
}

/** «Сбрось звонок»: при входящем звонке фраза и есть подтверждение. */
class CallRejectTool(private val callControl: CallControl) : Tool {

    override val spec = ToolSpec(
        id = "call.reject",
        title = "сбросить звонок",
        category = ToolCategory.CONNECT,
        args = ArgsSchema.EMPTY,
        level = { _, device -> if (device.incomingCall) 0 else 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "сбросить звонок"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        return when (callControl.state()) {
            CallState.UNKNOWN -> ToolResult(
                ok = false,
                message = "Не могу определить, есть ли звонок: нет доступа к состоянию вызова.",
                failure = "state_unknown",
            )
            CallState.RINGING -> if (callControl.reject()) {
                ToolResult(ok = true, message = "Звонок сброшен.")
            } else {
                ToolResult(
                    ok = false,
                    message = "Не смог сбросить: нет прав на управление вызовами.",
                    failure = "failed",
                )
            }
            else -> ToolResult(ok = true, message = "Звонка нет.")
        }
    }

    override suspend fun verify(args: Args): Boolean = callControl.state() != CallState.RINGING
}
