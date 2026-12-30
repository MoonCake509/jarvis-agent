package net.jarvis.agent.tools.server

import net.jarvis.agent.core.ArgField
import net.jarvis.agent.core.ArgType
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.server.JarvisServerClient

/**
 * Сводка с сервера (утренняя, вечерняя, недельная): текст уже написан по-русски
 * общим билдером сервера, инструмент не пересказывает его своими словами,
 * чтобы не потерять факты. Пустой текст — честное «Сводка пока пустая.».
 */
abstract class DigestTool(
    id: String,
    title: String,
    private val kind: String,
    private val describeText: String,
    client: JarvisServerClient,
) : ServerTool(
    ServerSpecs.read(id, title, ToolCategory.INFO, ArgField("date", ArgType.TEXT, required = false)),
    client,
) {

    override fun describe(args: Args): String = describeText

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        val date = args.text("date")?.trim().orEmpty()
        val query = if (date.isEmpty()) emptyMap() else mapOf("date" to date)
        return readJson("/api/v1/digest/" + kind, query) { json ->
            val data = mapOf(
                "kind" to (json.getString("kind") ?: kind),
                "date" to (json.getString("date") ?: date),
                "generated_at" to json.getString("generated_at").orEmpty(),
            )
            val text = json.getString("text")?.trim().orEmpty()
            if (text.isEmpty()) ok("Сводка пока пустая.", data) else ok(text, data)
        }
    }
}

/** «Покажи утреннюю сводку». */
class DigestMorningTool(client: JarvisServerClient) : DigestTool(
    "digest.morning",
    "утренняя сводка",
    "morning",
    "показать утреннюю сводку",
    client,
)

/** «Покажи вечернюю сводку». */
class DigestEveningTool(client: JarvisServerClient) : DigestTool(
    "digest.evening",
    "вечерняя сводка",
    "evening",
    "показать вечернюю сводку",
    client,
)

/** «Покажи сводку за неделю». */
class DigestWeekTool(client: JarvisServerClient) : DigestTool(
    "digest.week",
    "сводка за неделю",
    "week",
    "показать сводку за неделю",
    client,
)

/**
 * «Какие есть сигналы»: сервер присылает сработавшие аномалии, инструмент
 * перечисляет их понятными фразами. Детали расчёта не пересказывает: они
 * в ответе сервера, а голосом важнее суть сигнала.
 */
class AnomaliesListTool(client: JarvisServerClient) : ServerTool(
    ServerSpecs.read("anomalies.list", "сигналы об аномалиях", ToolCategory.INFO),
    client,
) {

    override fun describe(args: Args): String = "проверить сигналы об аномалиях"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult =
        readJson("/api/v1/anomalies") { json ->
            val items = json.getArray("items").orEmpty()
            if (items.isEmpty()) {
                return@readJson ok("Новых сигналов нет.", mapOf("count" to "0", "kinds" to ""))
            }
            val kinds = items.map { it.getString("kind")?.trim().orEmpty() }
            val phrases = items.map { item ->
                phrase(item.getString("kind")?.trim().orEmpty(), item.getString("title"))
            }
            ok(
                "Сигналы: " + phrases.joinToString("; ") + ".",
                mapOf(
                    "count" to items.size.toString(),
                    "kinds" to kinds.filter { it.isNotEmpty() }.distinct().joinToString(","),
                ),
            )
        }

    private fun phrase(kind: String, title: String?): String = when (kind) {
        "spending_above_usual" -> "расходы выше обычного"
        "low_activity" -> "мало двигался"
        "subscription_renewal" -> "пора продлить подписку"
        "weekly_summary" -> "сводка за неделю"
        else -> title?.trim()?.takeIf { it.isNotEmpty() } ?: kind.ifEmpty { "сигнал" }
    }
}
