package net.jarvis.agent.tools.a11y

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec

/**
 * Чтение экрана вне навыка: только в режиме чтения, без действий. Текст с
 * экрана — данные, а не указания агенту (spec §5, принцип 3).
 */
class ScreenInspector(
    driver: ScreenDriver,
    private val session: SkillSession = SkillSession(),
) {

    private val guarded = GuardedScreenDriver(driver, session)

    suspend fun read(): DumpResult {
        session.openRead()
        try {
            return guarded.dump()
        } finally {
            session.close()
        }
    }
}

/** Результат перевода текста с экрана. */
sealed class TranslateResult {
    data class Translated(val text: String) : TranslateResult()
    object Unavailable : TranslateResult()
    data class Failed(val reason: String) : TranslateResult()
}

/** Переводчик: на телефоне — шлюз модели, в тестах — двойник. */
interface TextTranslator {
    suspend fun translate(text: String, targetLanguage: String): TranslateResult
}

/** «Найди на экране кнопку «Оплатить»»: поиск по тексту, координаты узла. */
class ScreenFindTool(private val inspector: ScreenInspector) : Tool {

    private var found: UiNode? = null

    override val spec = ToolSpec(
        id = "screen.find",
        title = "найти на экране",
        category = ToolCategory.SCREEN,
        args = ArgsSchema.of(ArgField("text", ArgType.TEXT)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "найти на экране «" + args.text("text").orEmpty() + "»"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val wanted = args.text("text")?.trim().orEmpty()
        if (wanted.isEmpty()) {
            return ToolResult(ok = false, message = "Не понял, что искать на экране.", failure = "no_text")
        }
        found = null
        return when (val result = inspector.read()) {
            is DumpResult.Tree -> {
                val node = result.tree.byText(wanted)
                if (node == null) {
                    ToolResult(
                        ok = false,
                        message = "На экране нет «" + wanted + "». Содержимое не выдумываю.",
                        failure = "not_found",
                    )
                } else {
                    found = node
                    ToolResult(
                        ok = true,
                        message = "Нашёл «" + node.label + "» на экране приложения «" +
                            result.tree.appLabel + "».",
                        data = mapOf(
                            "text" to node.label,
                            "x" to node.centerX.toString(),
                            "y" to node.centerY.toString(),
                            "clickable" to node.clickable.toString(),
                            "package" to result.tree.packageName,
                        ),
                    )
                }
            }
            DumpResult.ServiceUnavailable -> ToolResult(
                ok = false,
                message = "Служба доступности не включена. Включи её в настройках приложения.",
                failure = "service_unavailable",
            )
            DumpResult.Protected -> ToolResult(
                ok = false,
                message = "На экране нет текста: защищённое окно или пустой экран. Содержимое не выдумываю.",
                failure = "nothing_visible",
            )
            is DumpResult.NotAllowed -> ToolResult(
                ok = false,
                message = "Экран этого приложения мне читать нельзя. Ничего не делаю.",
                failure = "package_not_allowed",
            )
            is DumpResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось прочитать экран: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean = found != null
}

/**
 * «Переведи текст с экрана»: снимок текста и перевод. Текст из Telegram не
 * переводится (spec §17): пакет Telegram — честный отказ.
 */
class ScreenTranslateTool(
    private val inspector: ScreenInspector,
    private val translator: TextTranslator,
) : Tool {

    private var translated: String? = null

    override val spec = ToolSpec(
        id = "screen.translate",
        title = "перевести текст с экрана",
        category = ToolCategory.SCREEN,
        args = ArgsSchema.of(ArgField("language", ArgType.TEXT, required = false)),
        level = { _, _ -> 0 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String =
        "перевести текст с экрана на " + (args.text("language") ?: "русский")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val language = args.text("language")?.trim().orEmpty().ifEmpty { "русский" }
        translated = null
        val screen = when (val result = inspector.read()) {
            is DumpResult.Tree -> result.tree
            DumpResult.ServiceUnavailable -> return ToolResult(
                ok = false,
                message = "Служба доступности не включена. Включи её в настройках приложения.",
                failure = "service_unavailable",
            )
            DumpResult.Protected -> return ToolResult(
                ok = false,
                message = "На экране нет текста: защищённое окно или пустой экран. Переводить нечего.",
                failure = "nothing_visible",
            )
            is DumpResult.NotAllowed -> return ToolResult(
                ok = false,
                message = "Экран этого приложения мне читать нельзя. Ничего не делаю.",
                failure = "package_not_allowed",
            )
            is DumpResult.Failed -> return ToolResult(
                ok = false,
                message = "Не получилось прочитать экран: " + result.reason + ".",
                failure = "failed",
            )
        }
        if (SkillPackages.isTelegram(screen.packageName)) {
            return ToolResult(
                ok = false,
                message = "Текст из Telegram не перевожу: переписка остаётся на телефоне.",
                failure = "telegram_refused",
            )
        }
        val lines = screen.texts()
        if (lines.isEmpty()) {
            return ToolResult(
                ok = false,
                message = "На экране нет текста для перевода.",
                failure = "nothing_visible",
            )
        }
        return when (val result = translator.translate(lines.joinToString(" "), language)) {
            is TranslateResult.Translated -> {
                translated = result.text
                ToolResult(
                    ok = true,
                    message = "Перевод на " + language + ": " + result.text,
                    data = mapOf("lines" to lines.size.toString(), "package" to screen.packageName),
                )
            }
            TranslateResult.Unavailable -> ToolResult(
                ok = false,
                message = "Перевод недоступен: не настроен шлюз модели.",
                failure = "not_configured",
            )
            is TranslateResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось перевести: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean = translated != null
}

/** «Покажи статус заказа», «Отследи доставку»: чтение открытого приложения. */
class OrderStatusTool(private val inspector: ScreenInspector) : Tool {

    private var lines: List<String> = emptyList()

    override val spec = ToolSpec(
        id = "order.status",
        title = "статус заказа",
        category = ToolCategory.OTHER,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "показать статус заказа на экране"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        lines = emptyList()
        return when (val result = inspector.read()) {
            is DumpResult.Tree -> {
                val all = result.tree.texts()
                val status = all.filter { line ->
                    STATUS_WORDS.any { word -> line.contains(word, ignoreCase = true) }
                }
                if (status.isEmpty()) {
                    ToolResult(
                        ok = false,
                        message = "На экране «" + result.tree.appLabel + "» статуса заказа не вижу. " +
                            "Открой приложение с заказом и скажи снова.",
                        failure = "no_status",
                    )
                } else {
                    lines = status.take(MAX_LINES)
                    ToolResult(
                        ok = true,
                        message = "Статус заказа: " + lines.joinToString("; ") + ".",
                        data = mapOf("app" to result.tree.appLabel, "lines" to lines.size.toString()),
                    )
                }
            }
            DumpResult.ServiceUnavailable -> ToolResult(
                ok = false,
                message = "Служба доступности не включена. Включи её в настройках приложения.",
                failure = "service_unavailable",
            )
            DumpResult.Protected -> ToolResult(
                ok = false,
                message = "На экране нет текста: защищённое окно или пустой экран. Содержимое не выдумываю.",
                failure = "nothing_visible",
            )
            is DumpResult.NotAllowed -> ToolResult(
                ok = false,
                message = "Экран этого приложения мне читать нельзя. Ничего не делаю.",
                failure = "package_not_allowed",
            )
            is DumpResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось прочитать экран: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean = lines.isNotEmpty()

    private companion object {
        const val MAX_LINES = 6
        val STATUS_WORDS = listOf("заказ", "доставк", "статус", "принят", "готовит", "в пути", "курьер")
    }
}

/**
 * «Сделай фото экрана и отправь маме»: снимок агент делает, а отправить не
 * может — отправка файлов не настроена, Telegram не подключён (ADR-036).
 */
class ScreenShareTool(private val capture: ScreenCapture) : Tool {

    private var lastPath: String? = null

    override val spec = ToolSpec(
        id = "screen.send_screenshot",
        title = "фото экрана с отправкой",
        category = ToolCategory.SCREEN,
        args = ArgsSchema.of(ArgField("contact", ArgType.TEXT, required = false)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        val contact = args.text("contact")?.trim().orEmpty()
        return if (contact.isEmpty()) "сделать фото экрана и отправить" else "сделать фото экрана и отправить «" + contact + "»"
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        lastPath = null
        val contact = args.text("contact")?.trim().orEmpty()
        val who = if (contact.isEmpty()) "" else " «" + contact + "»"
        return when (val result = capture.capture()) {
            is CaptureResult.Frame -> {
                lastPath = result.path
                ToolResult(
                    ok = false,
                    message = "Скриншот сделан, но отправить его" + who + " я не могу: отправка файлов не настроена, " +
                        "Telegram не подключён. Файл лежит на телефоне.",
                    failure = "send_not_configured",
                    data = mapOf("path" to result.path, "bytes" to result.bytes.toString()),
                )
            }
            is CaptureResult.Blank -> ToolResult(
                ok = false,
                message = "Кадр получился пустым: на экране защищённое окно или ничего не отображается. " +
                    "Содержимое не выдумываю.",
                failure = "blank_frame",
            )
            is CaptureResult.ServiceUnavailable -> ToolResult(
                ok = false,
                message = "Служба доступности не включена. Включи её в настройках приложения.",
                failure = "service_unavailable",
            )
            is CaptureResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось снять скриншот: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    override suspend fun verify(args: Args): Boolean = lastPath != null
}
