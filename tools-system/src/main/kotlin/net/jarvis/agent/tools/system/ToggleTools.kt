package net.jarvis.agent.tools.system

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

/**
 * Переключатель системы: Bluetooth, полётный режим, точка доступа, NFC,
 * геолокация, энергосбережение, тёмная тема (spec-commands §4).
 */
class ToggleTool(
    private val port: SystemTogglePort,
    private val toggle: SystemToggle,
) : Tool {

    override val spec = ToolSpec(
        id = toggle.id + ".set",
        title = toggle.label.lowercase(),
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(ArgField("on", ArgType.FLAG)),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = toggle.id + ".set",
    )

    override fun describe(args: Args): String =
        (if (args.flag("on") == true) "включить " else "выключить ") + toggle.accusative

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val on = args.flag("on")
            ?: return ToolResult(
                ok = false,
                message = "Не понял, включить или выключить " + toggle.accusative + ".",
                failure = "no_flag",
            )
        if (port.isEnabled(toggle) == on) {
            return ToolResult(ok = true, message = toggle.label + " уже " + state(on) + ".")
        }
        return when (val result = port.setEnabled(toggle, on)) {
            is SystemResult.Applied -> ToolResult(
                ok = true,
                message = toggle.label + " " + state(on) + ".",
                inverse = InverseAction(spec.id, Args.of("on" to ArgValue.Flag(!on))),
            )
            is SystemResult.NeedsPermission -> ToolResult(
                ok = false,
                message = "Нет прав на переключение: " + result.permission + ".",
                failure = "permission:" + result.permission,
            )
            is SystemResult.Manual -> ToolResult(
                ok = false,
                message = "Сам переключить " + toggle.accusative + " не смог (" + result.reason + "). " +
                    "Открыл настройки — переключи вручную.",
                failure = "manual",
            )
            is SystemResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось переключить " + toggle.accusative + ": " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val on = args.flag("on") ?: return false
        return port.isEnabled(toggle) == on
    }

    private fun state(on: Boolean): String = when {
        toggle.feminine -> if (on) "включена" else "выключена"
        else -> if (on) "включён" else "выключен"
    }
}

/** Режим «не беспокоить»: включить на час или выключить (spec-commands §1). */
class DndTool(private val controller: DndController) : Tool {

    override val spec = ToolSpec(
        id = "dnd.set",
        title = "режим «не беспокоить»",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(
            ArgField("on", ArgType.FLAG),
            ArgField("minutes", ArgType.NUMBER, required = false),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = "dnd.set",
    )

    override fun describe(args: Args): String {
        if (args.flag("on") != true) return "выключить режим «не беспокоить»"
        val minutes = args.number("minutes") ?: 0L
        return if (minutes > 0L) {
            "включить режим «не беспокоить» на " + minutes + " минут"
        } else {
            "включить режим «не беспокоить»"
        }
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val on = args.flag("on")
            ?: return ToolResult(ok = false, message = "Не понял, включить или выключить режим.", failure = "no_flag")
        val minutes = if (on) (args.number("minutes") ?: 0L) else 0L
        if (controller.isEnabled() == on) {
            return ToolResult(
                ok = true,
                message = "Режим «не беспокоить» уже " + (if (on) "включён" else "выключен") + ".",
            )
        }
        return when (val result = controller.setEnabled(on, minutes)) {
            is SystemResult.Applied -> ToolResult(
                ok = true,
                message = if (on) {
                    "Режим «не беспокоить» включён" +
                        (if (minutes > 0L) " на " + minutes + " минут" else "") + "."
                } else {
                    "Режим «не беспокоить» выключен."
                },
                inverse = InverseAction("dnd.set", Args.of("on" to ArgValue.Flag(!on))),
            )
            is SystemResult.NeedsPermission -> ToolResult(
                ok = false,
                message = "Нет доступа к настройке «не беспокоить». " +
                    "Открыл настройки — выдай доступ и повтори.",
                failure = "permission:" + result.permission,
            )
            is SystemResult.Manual -> ToolResult(
                ok = false,
                message = "Не смог переключить режим «не беспокоить»: " + result.reason + ".",
                failure = "manual",
            )
            is SystemResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось переключить режим «не беспокоить»: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val on = args.flag("on") ?: return false
        return controller.isEnabled() == on
    }
}
