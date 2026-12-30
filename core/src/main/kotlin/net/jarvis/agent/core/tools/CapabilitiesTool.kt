package net.jarvis.agent.core.tools

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolRegistry
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec

/**
 * «Что ты умеешь»: перечисляет инструменты из реестра, читая ToolSpec.
 * Захардкоженного списка нет: отключили инструмент — он исчез из ответа.
 * Инструменты, которые вызываются только как обратное действие (announced = false),
 * в список не попадают: голосом их сказать нельзя.
 */
class CapabilitiesTool(private val registry: ToolRegistry) : Tool {

    override val spec = ToolSpec(
        id = "agent.capabilities",
        args = ArgsSchema.of(ArgField("category", ArgType.TEXT, required = false)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = true,
        inverse = null,
        title = "что я умею",
        category = ToolCategory.AGENT,
    )

    override fun describe(args: Args): String = "список команд агента"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val tools = registry.all().filter { it.spec.announced }
        if (tools.isEmpty()) return ToolResult(ok = true, message = "Пока не умею ничего.")
        val category = args.text("category")?.trim()
        if (!category.isNullOrEmpty()) {
            val inCategory = tools.filter { it.spec.category.equals(category, ignoreCase = true) }
            if (inCategory.isEmpty()) {
                return ToolResult(ok = true, message = "В разделе «" + category + "» команд нет.")
            }
            val names = inCategory.joinToString(", ") { it.spec.title }
            return ToolResult(
                ok = true,
                message = "Раздел «" + category + "», команд " + inCategory.size + ": " + names + ".",
                data = mapOf("count" to inCategory.size.toString(), "category" to category),
            )
        }
        val grouped = tools.groupBy { it.spec.category }
        val parts = grouped.entries
            .sortedBy { it.key }
            .joinToString("; ") { entry -> entry.key + " — " + entry.value.size }
        return ToolResult(
            ok = true,
            message = "Умею " + tools.size + " команд. Разделы: " + parts + ".",
            data = mapOf("count" to tools.size.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean = registry.size() > 0
}
