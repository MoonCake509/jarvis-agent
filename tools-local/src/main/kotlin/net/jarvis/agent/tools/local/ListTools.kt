package net.jarvis.agent.tools.local

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Clarifiable
import net.jarvis.agent.core.Clarification
import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.InverseAction
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec

/** «Добавь в список покупок молоко». */
class ListAddTool(
    private val store: LocalStore,
    private val clock: Clock = SystemClock,
) : Tool {

    override val spec = ToolSpec(
        id = "list.add",
        args = ArgsSchema.of(
            ArgField("listName", ArgType.TEXT),
            ArgField("text", ArgType.TEXT),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = "list.remove",
        title = "добавить в список",
        category = ToolCategory.NOTES,
    )

    override fun describe(args: Args): String =
        "добавить «" + (args.text("text") ?: "") + "» в список «" + (args.text("listName") ?: "") + "»"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val listName = args.text("listName")?.trim()
            ?: return ToolResult(ok = false, message = "Не понял, в какой список добавить.", failure = "no_list")
        val text = args.text("text")?.trim()
            ?: return ToolResult(ok = false, message = "Не понял, что добавить в список.", failure = "no_text")
        if (listName.isEmpty() || text.isEmpty()) {
            return ToolResult(ok = false, message = "Не понял, что и в какой список добавить.", failure = "no_args")
        }
        val created = store.addListItem(
            ListItem(listName = listName, text = text, createdAtMillis = clock.nowMillis()),
        )
        return ToolResult(
            ok = true,
            message = "Добавил в список «" + listName + "»: " + text + ".",
            inverse = InverseAction("list.remove", Args.of("id" to ArgValue.Number(created.id))),
            data = mapOf("id" to created.id.toString(), "list" to listName),
        )
    }

    override suspend fun verify(args: Args): Boolean {
        val listName = args.text("listName") ?: return false
        val text = args.text("text") ?: return false
        return store.listItems(listName).any { it.text == text }
    }
}

/** «Покажи список покупок». */
class ListShowTool(private val store: LocalStore) : Tool {

    override val spec = ToolSpec(
        id = "list.show",
        args = ArgsSchema.of(ArgField("listName", ArgType.TEXT)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
        title = "показать список",
        category = ToolCategory.NOTES,
    )

    override fun describe(args: Args): String = "список «" + (args.text("listName") ?: "") + "»"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val listName = args.text("listName")?.trim()
            ?: return ToolResult(ok = false, message = "Не понял, какой список показать.", failure = "no_list")
        val items = store.listItems(listName)
        if (items.isEmpty()) {
            return ToolResult(ok = true, message = "Список «" + listName + "» пуст.", data = mapOf("count" to "0"))
        }
        val text = items.take(20).joinToString("; ") { it.text + (if (it.checked) " (взято)" else "") }
        return ToolResult(
            ok = true,
            message = "Список «" + listName + "», пунктов " + items.size + ": " + text + ".",
            data = mapOf("count" to items.size.toString(), "list" to listName),
        )
    }

    override suspend fun verify(args: Args): Boolean = try {
        store.listNames()
        true
    } catch (e: Exception) {
        false
    }
}

/** «Очисти список покупок» — уровень 3. */
class ListClearTool(private val store: LocalStore) : Tool {

    override val spec = ToolSpec(
        id = "list.clear",
        args = ArgsSchema.of(ArgField("listName", ArgType.TEXT)),
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
        title = "очистить список",
        category = ToolCategory.NOTES,
    )

    override fun describe(args: Args): String = "очистить список «" + (args.text("listName") ?: "") + "»"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val listName = args.text("listName")?.trim()
            ?: return ToolResult(ok = false, message = "Не понял, какой список очистить.", failure = "no_list")
        val removed = store.clearList(listName)
        val message = if (removed == 0) {
            "Список «" + listName + "» и так пуст."
        } else {
            "Список «" + listName + "» очищен: удалено пунктов " + removed + "."
        }
        return ToolResult(ok = true, message = message, data = mapOf("count" to removed.toString()))
    }

    override suspend fun verify(args: Args): Boolean {
        val listName = args.text("listName") ?: return false
        return store.listItems(listName).isEmpty()
    }
}

/** «Создай список Отпуск». */
class ListCreateTool(private val store: LocalStore) : Tool {

    override val spec = ToolSpec(
        id = "list.create",
        args = ArgsSchema.of(ArgField("listName", ArgType.TEXT)),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
        title = "создать список",
        category = ToolCategory.NOTES,
    )

    override fun describe(args: Args): String = "создать список «" + (args.text("listName") ?: "") + "»"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val listName = args.text("listName")?.trim()
            ?: return ToolResult(ok = false, message = "Не понял, как назвать список.", failure = "no_list")
        if (listName.isEmpty()) {
            return ToolResult(ok = false, message = "Не понял, как назвать список.", failure = "no_list")
        }
        val created = store.createList(listName)
        val message = if (created) {
            "Список «" + listName + "» создан."
        } else {
            "Список «" + listName + "» уже есть."
        }
        return ToolResult(ok = true, message = message, data = mapOf("list" to listName))
    }

    override suspend fun verify(args: Args): Boolean {
        val listName = args.text("listName") ?: return false
        return store.listNames().contains(listName)
    }
}

/** Обратное действие для добавления пункта. Голосом не вызывается: в «что ты умеешь» не показывается. */
class ListRemoveTool(private val store: LocalStore) : Tool {

    override val spec = ToolSpec(
        id = "list.remove",
        args = ArgsSchema.of(ArgField("id", ArgType.NUMBER)),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
        title = "убрать пункт из списка",
        category = ToolCategory.NOTES,
        announced = false,
    )

    override fun describe(args: Args): String = "убрать пункт из списка"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val id = args.number("id")
            ?: return ToolResult(ok = false, message = "Не понял, какой пункт убрать.", failure = "no_id")
        val item = store.listItem(id)
            ?: return ToolResult(ok = false, message = "Такого пункта нет.", failure = "not_found")
        store.removeListItem(id)
        return ToolResult(ok = true, message = "Убрал из списка «" + item.listName + "»: " + item.text + ".")
    }

    override suspend fun verify(args: Args): Boolean {
        val id = args.number("id") ?: return false
        return store.listItem(id) == null
    }
}
