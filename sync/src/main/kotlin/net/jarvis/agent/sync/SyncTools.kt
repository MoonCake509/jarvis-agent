package net.jarvis.agent.sync

import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec

/**
 * «Синхронизируй»: разовый обмен с сервером. Слотов нет, уровень 1 —
 * синхронизация не меняет смысл данных, а лишь переносит их; без сети не
 * работает (offline = false). verify смотрит на последний отчёт: успех только
 * если обмен прошёл без отказа.
 */
class SyncNowTool(private val engine: SyncEngine) : Tool {

    override val spec = ToolSpec(
        id = "sync.now",
        title = "синхронизировать данные с сервером",
        category = ToolCategory.SECURITY,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 1 },
        offline = false,
        allowedWhenLocked = false,
        inverse = null,
    )

    @Volatile
    private var lastReport: SyncReport? = null

    override fun describe(args: Args): String = "синхронизация с сервером"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val report = engine.syncNow()
        lastReport = report
        if (report.disabled) {
            return ToolResult(
                ok = false,
                message = DISABLED_MESSAGE,
                data = mapOf("disabled" to "true"),
                failure = "disabled",
            )
        }
        val failure = report.failure
        if (failure != null) {
            val sent = if (report.pushed > 0) " Успел отправить записей: " + report.pushed + "." else ""
            return ToolResult(
                ok = false,
                message = "Синхронизация не удалась. " + failure.message() + sent,
                data = mapOf(
                    "failure" to failure.code(),
                    "pushed" to report.pushed.toString(),
                    "cursor" to (report.cursor ?: ""),
                ),
                failure = failure.code(),
            )
        }
        val message = "Синхронизация: отправлено " + report.pushed +
            ", принято " + report.applied +
            ", конфликтов " + report.conflicts + "."
        return ToolResult(
            ok = true,
            message = message,
            data = mapOf(
                "pushed" to report.pushed.toString(),
                "server_applied" to report.serverApplied.toString(),
                "pulled" to report.pulled.toString(),
                "applied" to report.applied.toString(),
                "skipped" to report.skipped.toString(),
                "conflicts" to report.conflicts.toString(),
                "cursor" to (report.cursor ?: ""),
            ),
        )
    }

    override suspend fun verify(args: Args): Boolean = lastReport?.ok == true

    companion object {
        const val DISABLED_MESSAGE = "Синхронизация выключена в настройках."
    }
}

/** Инструменты синхронизации для реестра приложения. */
fun syncTools(engine: SyncEngine): List<Tool> = listOf(SyncNowTool(engine))
