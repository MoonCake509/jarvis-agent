package net.jarvis.agent.tools.system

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
import java.util.Locale

/** «Сколько свободной памяти»: оперативная память и хранилище. */
class MemoryStatusTool(private val info: DeviceInfoReader) : Tool {

    override val spec = ToolSpec(
        id = "memory.status",
        title = "свободная память",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "свободная память"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val status = info.memory()
            ?: return ToolResult(ok = false, message = "Не смог прочитать память телефона.", failure = "unavailable")
        return ToolResult(
            ok = true,
            message = "Свободно памяти " + gb(status.freeRamBytes) + " из " + gb(status.totalRamBytes) +
                ", хранилища — " + gb(status.freeStorageBytes) + " из " + gb(status.totalStorageBytes) + ".",
            data = mapOf(
                "freeRam" to status.freeRamBytes.toString(),
                "totalRam" to status.totalRamBytes.toString(),
                "freeStorage" to status.freeStorageBytes.toString(),
                "totalStorage" to status.totalStorageBytes.toString(),
            ),
        )
    }

    override suspend fun verify(args: Args): Boolean = info.memory() != null

    private fun gb(bytes: Long): String =
        String.format(Locale.forLanguageTag("ru"), "%.1f ГБ", bytes / 1_073_741_824.0)
}

/** «Какая версия Android». */
class AndroidVersionTool(private val info: DeviceInfoReader) : Tool {

    override val spec = ToolSpec(
        id = "device.version",
        title = "версия Android",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "версия Android"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val version = info.androidVersion()
        if (version.isBlank()) {
            return ToolResult(ok = false, message = "Не смог прочитать версию Android.", failure = "unavailable")
        }
        return ToolResult(ok = true, message = "Android " + version + ".", data = mapOf("version" to version))
    }

    override suspend fun verify(args: Args): Boolean = info.androidVersion().isNotBlank()
}

/** «Покажи, какие разрешения у приложения». */
class PermissionsTool(private val inspector: PermissionInspector) : Tool {

    override val spec = ToolSpec(
        id = "permissions.show",
        title = "разрешения приложения",
        category = ToolCategory.SECURITY,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "разрешения приложения"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val states = inspector.runtime()
        if (states.isEmpty()) {
            return ToolResult(ok = false, message = "Не смог прочитать разрешения приложения.", failure = "unavailable")
        }
        val granted = states.filter { it.granted }.map { it.title }
        val missing = states.filter { !it.granted }.map { it.title }
        val message = StringBuilder("Выдано разрешений: " + granted.size + " из " + states.size + ".")
        if (granted.isNotEmpty()) message.append(" Есть: ").append(granted.joinToString(", ")).append(".")
        if (missing.isNotEmpty()) message.append(" Нет: ").append(missing.joinToString(", ")).append(".")
        return ToolResult(
            ok = true,
            message = message.toString(),
            data = mapOf("granted" to granted.size.toString(), "total" to states.size.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean = inspector.runtime().isNotEmpty()
}

/** «Открой настройки экрана», «подключи наушники» — открывает нужный экран настроек. */
class SettingsOpenTool(private val launcher: SettingsLauncher) : Tool, Clarifiable {

    private var opened: String? = null

    override val spec = ToolSpec(
        id = "settings.open",
        title = "открыть настройки",
        category = ToolCategory.DEVICE,
        args = ArgsSchema.of(
            ArgField("screen", ArgType.TEXT, required = false),
            ArgField("purpose", ArgType.TEXT, required = false),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "открыть настройки: " + SettingsScreens.title(screen(args))

    override suspend fun clarify(args: Args): Clarification? {
        val screen = args.text("screen")
        if (screen != null && !SettingsScreens.known(screen)) {
            return Clarification(
                "Не понял, какие настройки открыть.",
                listOf("экран", "Wi-Fi", "Bluetooth", "звук"),
            )
        }
        return null
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val screen = screen(args)
        val purpose = args.text("purpose")
        return when (val result = launcher.open(screen)) {
            is LaunchResult.Opened -> {
                opened = screen
                val message = if (purpose == "headphones") {
                    "Открыл настройки Bluetooth — выбери наушники в списке."
                } else {
                    "Открыл настройки: " + SettingsScreens.title(screen) + "."
                }
                ToolResult(ok = true, message = message, data = mapOf("screen" to screen))
            }
            is LaunchResult.Manual -> ToolResult(
                ok = false,
                message = "Сам открыть настройки не смог: " + result.reason + ".",
                failure = "manual",
            )
            is LaunchResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось открыть настройки: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Экран открыт и на нём есть что показать: проверяем, что открывали именно его. */
    override suspend fun verify(args: Args): Boolean = opened == screen(args)

    private fun screen(args: Args): String = args.text("screen") ?: SettingsScreens.MAIN
}

/** «Открой камеру», «открой калькулятор», «открой приложение Х». */
class AppOpenTool(private val launcher: AppLauncher) : Tool {

    private var opened: String? = null

    override val spec = ToolSpec(
        id = "app.open",
        title = "открыть приложение",
        category = ToolCategory.APPS,
        args = ArgsSchema.of(ArgField("target", ArgType.TEXT)),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "открыть " + (args.text("target") ?: "приложение")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val target = args.text("target")?.trim()
            ?: return ToolResult(ok = false, message = "Не понял, что открыть.", failure = "no_target")
        if (target.isEmpty()) {
            return ToolResult(ok = false, message = "Не понял, что открыть.", failure = "no_target")
        }
        return when (val result = launcher.open(target)) {
            is LaunchResult.Opened -> {
                opened = target
                ToolResult(ok = true, message = "Открыл: " + target + ".", data = mapOf("target" to target))
            }
            is LaunchResult.Manual -> ToolResult(
                ok = false,
                message = "Не нашёл приложение «" + target + "»: " + result.reason + ".",
                failure = "not_found",
            )
            is LaunchResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось открыть «" + target + "»: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean = opened != null && opened == args.text("target")?.trim()
}
