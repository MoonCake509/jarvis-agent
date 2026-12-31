package net.jarvis.agent.tools.system

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Clarifiable
import net.jarvis.agent.core.Clarification
import net.jarvis.agent.core.InverseAction
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import kotlin.math.abs

/** Сценарий 10: «Включи / выключи фонарик». */
class FlashlightTool(private val controller: FlashlightController) : Tool {

    override val spec = ToolSpec(
        id = "flashlight.set",
        title = "фонарик",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(ArgField("on", ArgType.FLAG)),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = true,
        inverse = "flashlight.set",
    )

    override fun describe(args: Args): String =
        if (args.flag("on") == true) "включить фонарик" else "выключить фонарик"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val on = args.flag("on")
            ?: return ToolResult(ok = false, message = "Не понял, включить или выключить фонарик.")
        if (controller.isOn() == on) {
            return ToolResult(ok = true, message = if (on) "Фонарик уже включён." else "Фонарик уже выключен.")
        }
        return when (val result = controller.setOn(on)) {
            is SystemResult.Applied -> ToolResult(
                ok = true,
                message = if (on) "Фонарик включён." else "Фонарик выключен.",
                inverse = InverseAction("flashlight.set", Args.of("on" to ArgValue.Flag(!on))),
            )
            is SystemResult.NeedsPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на камеру, без него фонарик не переключить.",
                failure = "permission:" + result.permission,
            )
            is SystemResult.Manual -> ToolResult(
                ok = false,
                message = "Не смог переключить фонарик: " + result.reason + ".",
                failure = "manual",
            )
            is SystemResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось переключить фонарик: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val on = args.flag("on") ?: return false
        return controller.isOn() == on
    }
}

/** Сценарий 11: «Сколько заряда осталось». */
class BatteryStatusTool(private val reader: BatteryReader) : Tool {

    override val spec = ToolSpec(
        id = "battery.status",
        title = "заряд батареи",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "заряд батареи"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val status = reader.read()
            ?: return ToolResult(ok = false, message = "Не смог прочитать заряд батареи.", failure = "unavailable")
        val tail = if (status.charging) ", заряжается" else ""
        return ToolResult(
            ok = true,
            message = "Заряд " + status.level + " " + Plural.percent(status.level) + tail + ".",
            data = mapOf("level" to status.level.toString(), "charging" to status.charging.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean {
        val status = reader.read() ?: return false
        return status.level in 0..100
    }
}

/** Громкость: процент, шаг вверх или вниз, «выключи звук». */
class VolumeTool(private val controller: VolumeController) : Tool, Clarifiable {

    private val expected = mutableMapOf<String, Int>()

    override val spec = ToolSpec(
        id = "volume.set",
        title = "громкость",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(
            ArgField("percent", ArgType.NUMBER, required = false),
            ArgField("delta", ArgType.NUMBER, required = false),
            ArgField("mute", ArgType.FLAG, required = false),
            ArgField("stream", ArgType.TEXT, required = false),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = true,
        inverse = "volume.set",
    )

    override fun describe(args: Args): String {
        val stream = VolumeStreams.title(args.text("stream") ?: VolumeStreams.RING)
        return when {
            args.flag("mute") == true -> "выключить звук"
            args.number("percent") != null -> "громкость " + stream + " на " + args.number("percent") + " процентов"
            args.number("delta") != null -> {
                val delta = args.number("delta") ?: 0L
                if (delta >= 0) "прибавить громкость " + stream else "убавить громкость " + stream
            }
            else -> "громкость " + stream
        }
    }

    override suspend fun clarify(args: Args): Clarification? {
        val stream = args.text("stream")
        if (stream != null && !VolumeStreams.known(stream)) {
            return Clarification(
                "Не понял, громкость чего. Скажи: звонка, музыки или будильника.",
                listOf("звонка", "музыки", "будильника"),
            )
        }
        val hasMode = args.number("percent") != null ||
            args.number("delta") != null ||
            args.flag("mute") == true
        if (!hasMode) {
            return Clarification(
                "Что сделать с громкостью: прибавить, убавить или выключить звук?",
                listOf("прибавь", "убавь", "выключи звук"),
            )
        }
        return null
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val stream = args.text("stream") ?: VolumeStreams.RING
        if (!VolumeStreams.known(stream)) {
            return ToolResult(ok = false, message = "Не понял, громкость чего менять.", failure = "unknown_stream")
        }
        val before = controller.percent(stream)
        val target = when {
            args.flag("mute") == true -> 0
            args.number("percent") != null -> (args.number("percent") ?: 0L).toInt().coerceIn(0, 100)
            args.number("delta") != null -> (before + (args.number("delta") ?: 0L).toInt()).coerceIn(0, 100)
            else -> return ToolResult(ok = false, message = "Не понял, что сделать с громкостью.", failure = "no_mode")
        }
        val title = VolumeStreams.title(stream)
        if (before == target) {
            expected[stream] = target
            return ToolResult(
                ok = true,
                message = "Громкость " + title + " уже " + target + " " + Plural.percent(target) + ".",
            )
        }
        return when (val result = controller.setPercent(stream, target)) {
            is SystemResult.Applied -> {
                expected[stream] = target
                val message = if (target == 0) {
                    "Звук выключен."
                } else {
                    "Громкость " + title + " — " + target + " " + Plural.percent(target) + "."
                }
                ToolResult(
                    ok = true,
                    message = message,
                    inverse = InverseAction(
                        "volume.set",
                        Args.of(
                            "percent" to ArgValue.Number(before.toLong()),
                            "stream" to ArgValue.Text(stream),
                        ),
                    ),
                    data = mapOf("stream" to stream, "percent" to target.toString()),
                )
            }
            is SystemResult.NeedsPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на громкость: " + result.permission + ".",
                failure = "permission:" + result.permission,
            )
            is SystemResult.Manual -> ToolResult(
                ok = false,
                message = "Не смог поменять громкость: " + result.reason + ".",
                failure = "manual",
            )
            is SystemResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось поменять громкость: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val stream = args.text("stream") ?: VolumeStreams.RING
        val target = expected[stream] ?: return false
        // Система округляет процент до шагов потока (например, 50% звонка — это 4 из 7,
        // то есть 57%): сверяем с тем, что реально получится после такого округления.
        val actual = controller.quantized(stream, target)
        return abs(controller.percent(stream) - actual) <= 1
    }
}

/** Сценарий 12: «Включи или выключи Wi-Fi». */
class WifiTool(private val controller: WifiController) : Tool {

    override val spec = ToolSpec(
        id = "wifi.set",
        title = "Wi-Fi",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(ArgField("on", ArgType.FLAG)),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = "wifi.set",
    )

    override fun describe(args: Args): String =
        if (args.flag("on") == true) "включить Wi-Fi" else "выключить Wi-Fi"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val on = args.flag("on")
            ?: return ToolResult(ok = false, message = "Не понял, включить или выключить Wi-Fi.")
        if (controller.isEnabled() == on) {
            return ToolResult(ok = true, message = if (on) "Wi-Fi уже включён." else "Wi-Fi уже выключен.")
        }
        return when (val result = controller.setEnabled(on)) {
            is SystemResult.Applied -> ToolResult(
                ok = true,
                message = if (on) "Wi-Fi включён." else "Wi-Fi выключен.",
                inverse = InverseAction("wifi.set", Args.of("on" to ArgValue.Flag(!on))),
            )
            is SystemResult.Manual -> ToolResult(
                ok = false,
                message = "Сам переключить Wi-Fi не смог (" + result.reason + "). " +
                    "Открыл панель Wi-Fi — переключи вручную.",
                failure = "manual",
            )
            is SystemResult.NeedsPermission -> ToolResult(
                ok = false,
                message = "Нет прав на управление Wi-Fi: " + result.permission + ".",
                failure = "permission:" + result.permission,
            )
            is SystemResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось переключить Wi-Fi: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val on = args.flag("on") ?: return false
        return controller.isEnabled() == on
    }
}

/** Яркость экрана: процент или шаг. */
class BrightnessTool(private val controller: BrightnessController) : Tool, Clarifiable {

    private var expected: Int? = null

    override val spec = ToolSpec(
        id = "brightness.set",
        title = "яркость",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(
            ArgField("percent", ArgType.NUMBER, required = false),
            ArgField("delta", ArgType.NUMBER, required = false),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = "brightness.set",
    )

    override fun describe(args: Args): String = when {
        args.number("percent") != null -> "яркость на " + args.number("percent") + " процентов"
        args.number("delta") != null -> {
            val delta = args.number("delta") ?: 0L
            if (delta >= 0) "прибавить яркость" else "убавить яркость"
        }
        else -> "яркость"
    }

    override suspend fun clarify(args: Args): Clarification? {
        if (args.number("percent") != null || args.number("delta") != null) return null
        return Clarification(
            "Что сделать с яркостью: прибавить, убавить или назвать процент?",
            listOf("прибавь", "убавь", "30 процентов"),
        )
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val before = controller.percent()
        val target = when {
            args.number("percent") != null -> (args.number("percent") ?: 0L).toInt().coerceIn(0, 100)
            args.number("delta") != null -> (before + (args.number("delta") ?: 0L).toInt()).coerceIn(0, 100)
            else -> return ToolResult(ok = false, message = "Не понял, что сделать с яркостью.", failure = "no_mode")
        }
        if (before == target) {
            expected = target
            return ToolResult(
                ok = true,
                message = "Яркость уже " + target + " " + Plural.percent(target) + ".",
            )
        }
        return when (val result = controller.setPercent(target)) {
            is SystemResult.Applied -> {
                expected = target
                ToolResult(
                    ok = true,
                    message = "Яркость — " + target + " " + Plural.percent(target) + ".",
                    inverse = InverseAction(
                        "brightness.set",
                        Args.of("percent" to ArgValue.Number(before.toLong())),
                    ),
                    data = mapOf("percent" to target.toString()),
                )
            }
            is SystemResult.NeedsPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на изменение настроек экрана. " +
                    "Открыл настройки приложения — выдай разрешение и повтори.",
                failure = "permission:" + result.permission,
            )
            is SystemResult.Manual -> ToolResult(
                ok = false,
                message = "Не смог поменять яркость: " + result.reason + ".",
                failure = "manual",
            )
            is SystemResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось поменять яркость: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val target = expected ?: return false
        return abs(controller.percent() - target) <= 2
    }
}

/** Автоповорот экрана. */
class RotationTool(private val controller: RotationController) : Tool {

    override val spec = ToolSpec(
        id = "rotation.set",
        title = "автоповорот",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(ArgField("on", ArgType.FLAG)),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = "rotation.set",
    )

    override fun describe(args: Args): String =
        if (args.flag("on") == true) "включить автоповорот" else "выключить автоповорот"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val on = args.flag("on")
            ?: return ToolResult(ok = false, message = "Не понял, включить или выключить автоповорот.")
        if (controller.isEnabled() == on) {
            return ToolResult(ok = true, message = if (on) "Автоповорот уже включён." else "Автоповорот уже выключен.")
        }
        return when (val result = controller.setEnabled(on)) {
            is SystemResult.Applied -> ToolResult(
                ok = true,
                message = if (on) "Автоповорот включён." else "Автоповорот выключен.",
                inverse = InverseAction("rotation.set", Args.of("on" to ArgValue.Flag(!on))),
            )
            is SystemResult.NeedsPermission -> ToolResult(
                ok = false,
                message = "Нет разрешения на изменение настроек экрана. " +
                    "Открыл настройки приложения — выдай разрешение и повтори.",
                failure = "permission:" + result.permission,
            )
            is SystemResult.Manual -> ToolResult(
                ok = false,
                message = "Не смог переключить автоповорот: " + result.reason + ".",
                failure = "manual",
            )
            is SystemResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось переключить автоповорот: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean {
        val on = args.flag("on") ?: return false
        return controller.isEnabled() == on
    }
}
