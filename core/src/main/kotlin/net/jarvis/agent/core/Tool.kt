package net.jarvis.agent.core

/**
 * Описание инструмента (spec §5): идентификатор, схема аргументов,
 * уровень, который считается по аргументам и состоянию телефона,
 * работа без сети, доступ на заблокированном экране и инструмент отмены.
 */
data class ToolSpec(
    val id: String,
    val args: ArgsSchema,
    val level: (Args, DeviceState) -> Int,
    val offline: Boolean = true,
    val allowedWhenLocked: Boolean = false,
    val inverse: String? = null,
)

/** Что нужно выполнить, чтобы отменить действие. */
data class InverseAction(val toolId: String, val args: Args)

data class ToolResult(
    val ok: Boolean,
    val message: String,
    val inverse: InverseAction? = null,
    val data: Map<String, String> = emptyMap(),
    val failure: String? = null,
)

interface Tool {
    val spec: ToolSpec

    /** Что прочитать вслух перед подтверждением. */
    fun describe(args: Args): String

    /** Повтор с тем же utteranceId не создаёт дубликат. */
    suspend fun execute(args: Args, utteranceId: String): ToolResult

    /** Проверка результата по данным, а не по факту вызова. */
    suspend fun verify(args: Args): Boolean
}

data class Clarification(val question: String, val options: List<String> = emptyList())

/** Инструмент, который отказывается выполняться без уточнения. */
interface Clarifiable {
    suspend fun clarify(args: Args): Clarification?
}
