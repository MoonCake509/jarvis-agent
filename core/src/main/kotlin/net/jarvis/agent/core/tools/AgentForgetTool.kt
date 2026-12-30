package net.jarvis.agent.core.tools

import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Journal
import net.jarvis.agent.core.JournalEntry
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec

/**
 * «Забудь это» (spec-commands §19): агент удаляет из журнала все записи
 * последней чужой фразы. Необратимо, поэтому уровень 3 с подтверждением «да».
 * Записи самой команды «забудь это» остаются: по ним видно, что агент забыл.
 */
class AgentForgetTool(private val journal: Journal) : Tool {

    private var forgotten: List<JournalEntry>? = null
    private var currentUtteranceId: String? = null

    override val spec = ToolSpec(
        id = "agent.forget",
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
        title = "забыть последнюю фразу",
        category = ToolCategory.SECURITY,
    )

    override fun describe(args: Args): String = "забыть последнюю фразу из журнала: вернуть её будет нельзя"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        currentUtteranceId = utteranceId
        val removed = journal.forgetLast(utteranceId)
        forgotten = removed
        if (removed.isEmpty()) {
            return ToolResult(ok = true, message = "В журнале нечего забывать.")
        }
        val phrase = removed.first().phrase
        return ToolResult(
            ok = true,
            message = "Забыл последнюю фразу: «" + phrase + "». Удалено записей: " + removed.size + ".",
            data = mapOf("phrase" to phrase, "count" to removed.size.toString()),
        )
    }

    /** Проверяем по данным журнала, а не по факту вызова. */
    override suspend fun verify(args: Args): Boolean {
        val removed = forgotten ?: return false
        val size = journal.size()
        val all = if (size > 0) journal.recent(size) else emptyList()
        if (removed.isEmpty()) return all.none { it.utteranceId != currentUtteranceId }
        val ids = removed.map { it.id }.toSet()
        return all.none { it.id in ids }
    }
}
