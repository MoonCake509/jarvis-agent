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

/** Сценарий 7: «Запиши заметку». */
class NoteCreateTool(
    private val store: LocalStore,
    private val clock: Clock = SystemClock,
) : Tool {

    override val spec = ToolSpec(
        id = "note.create",
        title = "записать заметку",
        category = ToolCategory.NOTES,
        args = ArgsSchema.of(ArgField("text", ArgType.TEXT)),
        level = { _, _ -> 1 },
        offline = true,
        allowedWhenLocked = false,
        inverse = "note.delete",
    )

    override fun describe(args: Args): String = "заметка: " + (args.text("text") ?: "")

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val text = args.text("text")
            ?: return ToolResult(ok = false, message = "Не понял текст заметки.")
        if (text.isBlank()) return ToolResult(ok = false, message = "Не понял текст заметки.")
        val created = store.addNote(Note(text = text, createdAtMillis = clock.nowMillis()))
        return ToolResult(
            ok = true,
            message = "Записал заметку: " + shorten(text) + ".",
            inverse = InverseAction("note.delete", Args.of("id" to ArgValue.Number(created.id))),
        )
    }

    override suspend fun verify(args: Args): Boolean {
        val text = args.text("text") ?: return false
        return store.notes().any { it.text == text }
    }

    private fun shorten(text: String): String =
        if (text.length <= 60) text else text.take(57) + "..."
}

/** Сценарий 8: «Удали заметку» — уровень 3. */
class NoteDeleteTool(
    private val store: LocalStore,
    private val clock: Clock = SystemClock,
) : Tool, Clarifiable {

    override val spec = ToolSpec(
        id = "note.delete",
        title = "удалить заметку",
        category = ToolCategory.NOTES,
        args = ArgsSchema.of(
            ArgField("id", ArgType.NUMBER, required = false),
            ArgField("selector", ArgType.TEXT, required = false),
            ArgField("all", ArgType.FLAG, required = false),
        ),
        level = { _, _ -> 3 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String {
        if (args.flag("all") == true) return "удалить все заметки"
        val selector = args.text("selector")
        return if (selector != null) "удалить заметку про " + selector else "удалить заметку"
    }

    override suspend fun clarify(args: Args): Clarification? {
        if (args.has("id") || args.flag("all") == true) return null
        val candidates = resolve(args)
        if (candidates.size <= 1) return null
        val shown = candidates.take(3)
        val options = ChoiceLabels.distinct(shown.map { optionLabel(it) })
        return Clarification(
            question = "Какую заметку удалить? Их " + candidates.size + ": " + options.joinToString("; ") + ".",
            options = options,
            optionIds = shown.map { it.id },
            allowAll = true,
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
        val targets = resolve(args)
        if (targets.isEmpty()) {
            val selector = args.text("selector")
            val message = if (selector != null) {
                "Не нашёл заметку про " + selector + "."
            } else {
                "Заметок нет."
            }
            return ToolResult(ok = false, message = message)
        }
        for (note in targets) {
            store.removeNote(note.id)
        }
        val message = if (targets.size == 1) {
            "Удалил заметку: " + shorten(targets[0].text) + "."
        } else {
            "Удалил заметок: " + targets.size + "."
        }
        return ToolResult(ok = true, message = message)
    }

    override suspend fun verify(args: Args): Boolean = resolve(args).isEmpty()

    private suspend fun resolve(args: Args): List<Note> {
        val id = args.number("id")
        if (id != null) return listOfNotNull(store.note(id))
        val all = store.notes()
        if (args.flag("all") == true) return all
        val selector = args.text("selector")
        if (selector != null) {
            val key = selector.lowercase()
            return all.filter { it.text.lowercase().contains(key) }
        }
        return all
    }

    private fun shorten(text: String): String =
        if (text.length <= 60) text else text.take(57) + "..."
}
