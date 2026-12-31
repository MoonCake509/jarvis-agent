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
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** «Добавь задачу купить хлеб». */
class TaskAddTool(
    private val store: LocalStore,
    private val clock: Clock = SystemClock,
) : Tool {

    override val spec = ToolSpec(
        id = "task.add",
        args = ArgsSchema.of(
            ArgField("text", ArgType.TEXT),
            ArgField("dueAtMillis", ArgType.NUMBER, required = false),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = "task.delete",
        title = "добавить задачу",
        category = ToolCategory.NOTES,
    )

    override fun describe(args: Args): String = "задача: " + (args.text("text") ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val text = args.text("text")?.trim()
            ?: return ToolResult(ok = false, message = "Не понял текст задачи.", failure = "no_text")
        if (text.isEmpty()) return ToolResult(ok = false, message = "Не понял текст задачи.", failure = "no_text")
        val created = store.addTask(
            TaskItem(text = text, dueAtMillis = args.number("dueAtMillis"), createdAtMillis = clock.nowMillis()),
        )
        val due = created.dueAtMillis
        val tail = if (due == null) "" else " на " + TimeFormat.dateTime(at(due), now())
        return ToolResult(
            ok = true,
            message = "Задача добавлена: " + text + tail + ".",
            inverse = InverseAction("task.delete", Args.of("id" to ArgValue.Number(created.id))),
            data = mapOf("id" to created.id.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean {
        val text = args.text("text") ?: return false
        return store.tasks().any { it.text == text && !it.done }
    }

    private fun at(millis: Long): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())

    private fun now(): LocalDateTime = at(clock.nowMillis())
}

/** «Отметь задачу выполненной». */
class TaskDoneTool(private val store: LocalStore) : Tool, Clarifiable {

    override val spec = ToolSpec(
        id = "task.done",
        args = ArgsSchema.of(
            ArgField("id", ArgType.NUMBER, required = false),
            ArgField("ids", ArgType.TEXT_LIST, required = false),
            ArgField("selector", ArgType.TEXT, required = false),
            ArgField("done", ArgType.FLAG, required = false),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = "task.done",
        title = "отметить задачу",
        category = ToolCategory.NOTES,
    )

    override fun describe(args: Args): String {
        val done = args.flag("done") ?: true
        val verb = if (done) "отметить выполненной" else "вернуть в невыполненные"
        val selector = args.text("selector")
        return if (selector != null) verb + " задачу «" + selector + "»" else verb + " задачу"
    }

    override suspend fun clarify(args: Args): Clarification? {
        if (args.has("id") || args.has("ids")) return null
        val targets = resolve(args)
        if (targets.size <= 1) return null
        val shown = targets.take(4)
        val options = ChoiceLabels.distinct(shown.map { it.text })
        return Clarification(
            question = "Какую задачу отметить? Их " + targets.size + ": " + options.joinToString("; ") + ".",
            options = options,
            optionIds = shown.map { it.id },
        )
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val done = args.flag("done") ?: true
        val targets = resolve(args)
        if (targets.isEmpty()) {
            return ToolResult(ok = false, message = "Подходящих задач нет.", failure = "not_found")
        }
        val ids = mutableListOf<String>()
        for (task in targets) {
            if (store.updateTask(task.copy(done = done))) ids += task.id.toString()
        }
        val message = if (targets.size == 1) {
            (if (done) "Задача выполнена: " else "Задача снова открыта: ") + targets[0].text + "."
        } else {
            (if (done) "Отметил задач: " else "Вернул задач: ") + ids.size + "."
        }
        return ToolResult(
            ok = true,
            message = message,
            inverse = InverseAction(
                "task.done",
                Args.of("ids" to ArgValue.TextList(ids), "done" to ArgValue.Flag(!done)),
            ),
            data = mapOf("count" to ids.size.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean = resolve(args).isEmpty()

    private suspend fun resolve(args: Args): List<TaskItem> {
        val done = args.flag("done") ?: true
        val id = args.number("id")
        if (id != null) return listOfNotNull(store.task(id)?.takeIf { it.done != done })
        val ids = args.textList("ids")
        if (ids != null) {
            return ids.mapNotNull { it.toLongOrNull() }
                .mapNotNull { store.task(it) }
                .filter { it.done != done }
        }
        val all = store.tasks()
        val selector = args.text("selector")
        if (selector != null) {
            val key = selector.lowercase()
            return all.filter { it.done != done && it.text.lowercase().contains(key) }
        }
        return all.filter { it.done != done }
    }
}

/** «Покажи задачи на сегодня». */
class TaskListTool(
    private val store: LocalStore,
    private val clock: Clock = SystemClock,
) : Tool {

    override val spec = ToolSpec(
        id = "task.list",
        args = ArgsSchema.of(ArgField("scope", ArgType.TEXT, required = false)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
        title = "показать задачи",
        category = ToolCategory.NOTES,
    )

    override fun describe(args: Args): String = "список задач"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val scope = (args.text("scope") ?: "pending").lowercase()
        val all = store.tasks()
        val today = now().toLocalDate()
        val tasks = when (scope) {
            "today" -> all.filter { task ->
                val due = task.dueAtMillis
                !task.done && due != null && at(due).toLocalDate() == today
            }
            "tomorrow" -> all.filter { task ->
                val due = task.dueAtMillis
                !task.done && due != null && at(due).toLocalDate() == today.plusDays(1)
            }
            "all" -> all
            else -> all.filter { !it.done }
        }
        if (tasks.isEmpty()) {
            return ToolResult(ok = true, message = emptyTitle(scope), data = mapOf("count" to "0"))
        }
        val text = tasks.take(10).joinToString("; ") { it.text + (if (it.done) " (готово)" else "") }
        return ToolResult(
            ok = true,
            message = title(scope) + ": " + tasks.size + ". " + text + ".",
            data = mapOf("count" to tasks.size.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean = try {
        store.tasks()
        true
    } catch (e: Exception) {
        false
    }

    private fun title(scope: String): String = when (scope) {
        "today" -> "Задачи на сегодня"
        "tomorrow" -> "Задачи на завтра"
        "all" -> "Все задачи"
        else -> "Невыполненные задачи"
    }

    private fun emptyTitle(scope: String): String = when (scope) {
        "today" -> "Задач на сегодня нет."
        "tomorrow" -> "Задач на завтра нет."
        "all" -> "Задач нет."
        else -> "Невыполненных задач нет."
    }

    private fun at(millis: Long): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())

    private fun now(): LocalDateTime = at(clock.nowMillis())
}

/** «Перенеси задачу на завтра». */
class TaskRescheduleTool(private val store: LocalStore) : Tool, Clarifiable {

    override val spec = ToolSpec(
        id = "task.reschedule",
        args = ArgsSchema.of(
            ArgField("dueAtMillis", ArgType.NUMBER),
            ArgField("id", ArgType.NUMBER, required = false),
            ArgField("ids", ArgType.TEXT_LIST, required = false),
            ArgField("selector", ArgType.TEXT, required = false),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = "task.reschedule",
        title = "перенести задачу",
        category = ToolCategory.NOTES,
    )

    override fun describe(args: Args): String {
        val selector = args.text("selector")
        val tail = if (selector != null) " «" + selector + "»" else ""
        return "перенести задачу" + tail
    }

    override suspend fun clarify(args: Args): Clarification? {
        if (args.has("id") || args.has("ids")) return null
        val targets = resolve(args)
        if (targets.size <= 1) return null
        val shown = targets.take(4)
        val options = ChoiceLabels.distinct(shown.map { it.text })
        return Clarification(
            question = "Какую задачу перенести? Их " + targets.size + ": " + options.joinToString("; ") + ".",
            options = options,
            optionIds = shown.map { it.id },
        )
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val target = args.number("dueAtMillis")
            ?: return ToolResult(ok = false, message = "Не понял, на когда перенести.", failure = "no_date")
        val targets = resolve(args)
        if (targets.isEmpty()) {
            return ToolResult(ok = false, message = "Подходящих задач нет.", failure = "not_found")
        }
        val ids = mutableListOf<String>()
        var previous: Long? = null
        for (task in targets) {
            if (store.updateTask(task.copy(dueAtMillis = target))) {
                ids += task.id.toString()
                if (previous == null) previous = task.dueAtMillis
            }
        }
        val inverse = if (targets.size == 1 && previous != null) {
            InverseAction(
                "task.reschedule",
                Args.of("ids" to ArgValue.TextList(ids), "dueAtMillis" to ArgValue.Number(previous)),
            )
        } else {
            null
        }
        val message = if (targets.size == 1) {
            "Задача перенесена: " + targets[0].text + "."
        } else {
            "Перенёс задач: " + ids.size + "."
        }
        return ToolResult(ok = true, message = message, inverse = inverse, data = mapOf("count" to ids.size.toString()))
    }

    override suspend fun verify(args: Args): Boolean {
        val target = args.number("dueAtMillis") ?: return false
        val targets = resolve(args)
        return targets.isNotEmpty() && targets.all { it.dueAtMillis == target }
    }

    private suspend fun resolve(args: Args): List<TaskItem> {
        val id = args.number("id")
        if (id != null) return listOfNotNull(store.task(id))
        val ids = args.textList("ids")
        if (ids != null) {
            return ids.mapNotNull { it.toLongOrNull() }.mapNotNull { store.task(it) }
        }
        val all = store.tasks()
        val selector = args.text("selector")
        if (selector != null) {
            val key = selector.lowercase()
            return all.filter { !it.done && it.text.lowercase().contains(key) }
        }
        return all.filter { !it.done }
    }
}

/** Удаление задачи: уровень 3, обратное действие для создания. */
class TaskDeleteTool(private val store: LocalStore) : Tool, Clarifiable {

    private var deletedId: Long? = null

    override val spec = ToolSpec(
        id = "task.delete",
        args = ArgsSchema.of(
            ArgField("id", ArgType.NUMBER, required = false),
            ArgField("selector", ArgType.TEXT, required = false),
        ),
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
        title = "удалить задачу",
        category = ToolCategory.NOTES,
    )

    override fun describe(args: Args): String {
        val selector = args.text("selector")
        return if (selector != null) "удалить задачу «" + selector + "»" else "удалить задачу"
    }

    override suspend fun clarify(args: Args): Clarification? {
        if (args.has("id")) return null
        val targets = resolve(args)
        return when {
            targets.isEmpty() -> Clarification("Задач нет: удалять нечего.")
            targets.size > 1 -> {
                val shown = targets.take(4)
                val options = ChoiceLabels.distinct(shown.map { it.text })
                Clarification(
                    question = "Какую задачу удалить? Их " + targets.size + ": " + options.joinToString("; ") + ".",
                    options = options,
                    optionIds = shown.map { it.id },
                )
            }
            else -> null
        }
    }

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val id = args.number("id")
        val task: TaskItem
        if (id != null) {
            task = store.task(id)
                ?: return ToolResult(ok = false, message = "Такой задачи нет.", failure = "not_found")
        } else {
            val targets = resolve(args)
            if (targets.size != 1) {
                return ToolResult(ok = false, message = "Не понял, какую задачу удалить.", failure = "no_id")
            }
            task = targets[0]
        }
        store.removeTask(task.id)
        deletedId = task.id
        return ToolResult(ok = true, message = "Задача удалена: " + task.text + ".")
    }

    override suspend fun verify(args: Args): Boolean {
        val id = args.number("id") ?: deletedId ?: return false
        return store.task(id) == null
    }

    /** Задачи, подходящие под название; без названия — все невыполненные. */
    private suspend fun resolve(args: Args): List<TaskItem> {
        val id = args.number("id")
        if (id != null) return listOfNotNull(store.task(id))
        val open = store.tasks().filter { !it.done }
        val selector = args.text("selector")
        if (selector != null) {
            val key = selector.lowercase()
            return open.filter { it.text.lowercase().contains(key) }
        }
        return open
    }
}
