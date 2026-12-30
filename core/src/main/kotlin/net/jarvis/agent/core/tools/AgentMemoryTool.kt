package net.jarvis.agent.core.tools

import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec

/**
 * Один факт, который агент хранит о владельце: откуда он взят и что известно.
 * Факты собирает порт: на телефоне это журнал, запомненные места и геозоны,
 * в тестах — двойник.
 */
data class MemoryFact(val source: String, val text: String)

/**
 * Что агент хранит о владельце. Профиль агент не ведёт: только то, что записал
 * сам по командам владельца.
 */
interface AgentMemory {
    suspend fun facts(): List<MemoryFact>
}

/**
 * «Покажи, что ты обо мне знаешь» (spec-commands §19): агент перечисляет то,
 * что реально хранит, и прямо говорит, чего не хранит. Уровень 0: чтение,
 * без сети и без подтверждения.
 */
class AgentMemoryTool(private val memory: AgentMemory) : Tool {

    private var answered: List<MemoryFact>? = null

    override val spec = ToolSpec(
        id = "agent.memory",
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = true,
        inverse = null,
        title = "показать, что известно о владельце",
        category = ToolCategory.SECURITY,
    )

    override fun describe(args: Args): String = "показать, что я о тебе знаю"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val facts = try {
            memory.facts()
        } catch (e: Exception) {
            answered = null
            return ToolResult(
                ok = false,
                message = "Не получилось прочитать, что я о тебе знаю: " +
                    (e.message ?: e.javaClass.simpleName) + ".",
                failure = "failed",
            )
        }
        answered = facts
        if (facts.isEmpty()) {
            return ToolResult(
                ok = true,
                message = EMPTY_MESSAGE,
                data = mapOf("facts" to "0"),
            )
        }
        val shown = facts.take(MAX_FACTS)
        val rest = facts.size - shown.size
        val tail = if (rest > 0) " И ещё " + rest + "." else ""
        val message = "Знаю о тебе вот что. " +
            shown.joinToString(" ") { it.source + ": " + it.text + "." } +
            tail + " Профиль не веду: это всё, что я храню."
        return ToolResult(
            ok = true,
            message = message,
            data = mapOf("facts" to facts.size.toString()),
        )
    }

    /** Факты прочитаны из порта; если порт не ответил — проверка не проходит. */
    override suspend fun verify(args: Args): Boolean = answered != null

    private companion object {
        const val MAX_FACTS = 8
        const val EMPTY_MESSAGE =
            "О тебе я ничего не храню: ни записей журнала, ни запомненных мест, " +
                "ни напоминаний по геозонам. Профиль не веду."
    }
}
