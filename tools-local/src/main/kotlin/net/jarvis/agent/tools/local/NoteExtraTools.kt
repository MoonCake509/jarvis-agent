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

/** «Покажи заметки за неделю». */
class NoteListTool(
    private val store: LocalStore,
    private val clock: Clock = SystemClock,
) : Tool {

    override val spec = ToolSpec(
        id = "note.list",
        args = ArgsSchema.of(ArgField("period", ArgType.TEXT, required = false)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
        title = "показать заметки",
        category = ToolCategory.NOTES,
    )

    override fun describe(args: Args): String = "список заметок"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val period = (args.text("period") ?: "all").lowercase()
        val now = now()
        val all = store.notes()
        val notes = when (period) {
            "week" -> all.filter { at(it.createdAtMillis).isAfter(now.minusDays(7)) }
            "today" -> all.filter { at(it.createdAtMillis).toLocalDate() == now.toLocalDate() }
            else -> all
        }
        if (notes.isEmpty()) {
            return ToolResult(ok = true, message = emptyTitle(period), data = mapOf("count" to "0"))
        }
        val last = notes.takeLast(3).reversed().joinToString("; ") { "«" + shorten(it.text) + "»" }
        return ToolResult(
            ok = true,
            message = title(period) + ": " + notes.size + ". Последние: " + last + ".",
            data = mapOf("count" to notes.size.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean = try {
        store.notes()
        true
    } catch (e: Exception) {
        false
    }

    private fun title(period: String): String = when (period) {
        "week" -> "Заметки за неделю"
        "today" -> "Заметки за сегодня"
        else -> "Все заметки"
    }

    private fun emptyTitle(period: String): String = when (period) {
        "week" -> "Заметок за неделю нет."
        "today" -> "Заметок за сегодня нет."
        else -> "Заметок нет."
    }

    private fun shorten(text: String): String = if (text.length <= 60) text else text.take(57) + "..."

    private fun at(millis: Long): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())

    private fun now(): LocalDateTime = at(clock.nowMillis())
}

/** «Дополни заметку …». */
class NoteAppendTool(
    private val store: LocalStore,
    private val clock: Clock = SystemClock,
) : Tool, Clarifiable {

    override val spec = ToolSpec(
        id = "note.append",
        args = ArgsSchema.of(
            ArgField("text", ArgType.TEXT),
            ArgField("selector", ArgType.TEXT, required = false),
            ArgField("id", ArgType.NUMBER, required = false),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = "note.restore",
        title = "дополнить заметку",
        category = ToolCategory.NOTES,
    )

    override fun describe(args: Args): String = "дополнить заметку: " + (args.text("text") ?: "")

    override suspend fun clarify(args: Args): Clarification? {
        if (args.has("id")) return null
        val candidates = resolve(args)
        if (candidates.size <= 1) return null
        val shown = candidates.take(3)
        val options = ChoiceLabels.distinct(shown.map { optionLabel(it) })
        return Clarification(
            question = "Какую заметку дополнить? Их " + candidates.size + ": " + options.joinToString("; ") + ".",
            options = options,
            optionIds = shown.map { it.id },
        )
    }

    private fun optionLabel(note: Note): String {
        val text = shorten(note.text)
        if (note.createdAtMillis <= 0L) return text
        val moment = at(note.createdAtMillis)
        return text + " — " + TimeFormat.dateTime(moment, at(clock.nowMillis()))
    }

    private fun at(millis: Long): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val text = args.text("text")?.trim()
            ?: return ToolResult(ok = false, message = "Не понял, чем дополнить заметку.", failure = "no_text")
        if (text.isEmpty()) {
            return ToolResult(ok = false, message = "Не понял, чем дополнить заметку.", failure = "no_text")
        }
        val targets = resolve(args)
        if (targets.isEmpty()) {
            val selector = args.text("selector")
            val message = if (selector != null) "Не нашёл заметку про " + selector + "." else "Заметок нет."
            return ToolResult(ok = false, message = message, failure = "not_found")
        }
        val note = targets.last()
        val previous = note.text
        val updated = note.copy(text = previous + " " + text)
        store.updateNote(updated)
        return ToolResult(
            ok = true,
            message = "Дополнил заметку: " + shorten(updated.text) + ".",
            inverse = InverseAction(
                "note.restore",
                Args.of("id" to ArgValue.Number(note.id), "text" to ArgValue.Text(previous)),
            ),
            data = mapOf("id" to note.id.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean {
        val text = args.text("text") ?: return false
        return store.notes().any { it.text.contains(text) }
    }

    private suspend fun resolve(args: Args): List<Note> {
        val id = args.number("id")
        if (id != null) return listOfNotNull(store.note(id))
        val all = store.notes()
        val selector = args.text("selector")
        if (selector != null) {
            val key = selector.lowercase()
            return all.filter { it.text.lowercase().contains(key) }
        }
        return all.takeLast(1)
    }

    private fun shorten(text: String): String = if (text.length <= 60) text else text.take(57) + "..."
}

/**
 * Обратное действие для дополнения заметки: вернуть прежний текст.
 * Голосом не вызывается: в «что ты умеешь» не показывается.
 */
class NoteRestoreTool(private val store: LocalStore) : Tool {

    override val spec = ToolSpec(
        id = "note.restore",
        args = ArgsSchema.of(
            ArgField("id", ArgType.NUMBER),
            ArgField("text", ArgType.TEXT),
        ),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
        title = "вернуть текст заметки",
        category = ToolCategory.NOTES,
        announced = false,
    )

    override fun describe(args: Args): String = "вернуть текст заметки"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val id = args.number("id")
            ?: return ToolResult(ok = false, message = "Не понял, какую заметку вернуть.", failure = "no_id")
        val text = args.text("text")
            ?: return ToolResult(ok = false, message = "Не понял текст заметки.", failure = "no_text")
        val note = store.note(id)
            ?: return ToolResult(ok = false, message = "Такой заметки нет.", failure = "not_found")
        store.updateNote(note.copy(text = text))
        return ToolResult(ok = true, message = "Вернул заметку: " + text + ".")
    }

    override suspend fun verify(args: Args): Boolean {
        val id = args.number("id") ?: return false
        val text = args.text("text") ?: return false
        return store.note(id)?.text == text
    }
}

/** «Найди заметку про ремонт». */
class NoteSearchTool(private val store: LocalStore) : Tool {

    override val spec = ToolSpec(
        id = "note.search",
        args = ArgsSchema.of(ArgField("query", ArgType.TEXT)),
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
        title = "найти заметку",
        category = ToolCategory.NOTES,
    )

    override fun describe(args: Args): String = "поиск заметки про " + (args.text("query") ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val query = args.text("query")?.trim()
            ?: return ToolResult(ok = false, message = "Не понял, что искать.", failure = "no_query")
        if (query.isEmpty()) {
            return ToolResult(ok = false, message = "Не понял, что искать.", failure = "no_query")
        }
        val key = query.lowercase()
        val found = store.notes().filter { it.text.lowercase().contains(key) }
        if (found.isEmpty()) {
            return ToolResult(ok = true, message = "Заметок про «" + query + "» не нашёл.", data = mapOf("count" to "0"))
        }
        val text = found.takeLast(3).reversed().joinToString("; ") { "«" + shorten(it.text) + "»" }
        return ToolResult(
            ok = true,
            message = "Нашёл заметок про «" + query + "»: " + found.size + ". " + text + ".",
            data = mapOf("count" to found.size.toString()),
        )
    }

    override suspend fun verify(args: Args): Boolean = try {
        store.notes()
        true
    } catch (e: Exception) {
        false
    }

    private fun shorten(text: String): String = if (text.length <= 60) text else text.take(57) + "..."
}
