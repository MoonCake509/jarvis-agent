package net.jarvis.agent.core

/**
 * Описание инструмента (spec §5): идентификатор, схема аргументов,
 * уровень, который считается по аргументам и состоянию телефона,
 * работа без сети, доступ на заблокированном экране и инструмент отмены.
 *
 * title и category нужны команде «что ты умеешь»: она читает реестр,
 * а не захардкоженный текст. announced = false у инструментов, которые
 * вызываются только как обратное действие: голосом их сказать нельзя,
 * поэтому в список команд они не попадают.
 */
data class ToolSpec(
    val id: String,
    val args: ArgsSchema,
    val level: (Args, DeviceState) -> Int,
    val offline: Boolean = true,
    val allowedWhenLocked: Boolean = false,
    val inverse: String? = null,
    val title: String = id,
    val category: String = ToolCategory.OTHER,
    val announced: Boolean = true,
    /**
     * Отмена и стоп всегда безопасны: в строгом режиме их уровень 1 не
     * поднимается до подтверждения, иначе «отмена» сама просит подтверждения.
     */
    val exemptFromStrict: Boolean = false,
)

/** Что нужно выполнить, чтобы отменить действие. */
data class InverseAction(val toolId: String, val args: Args)

data class ToolResult(
    val ok: Boolean,
    val message: String,
    val inverse: InverseAction? = null,
    val data: Map<String, String> = emptyMap(),
    val failure: String? = null,
    /** Вопрос-выбор по ходу выполнения: без него действие не продолжить. */
    val clarification: Clarification? = null,
    /** Действие уже было сделано раньше: повторное выполнение ничего не меняло. */
    val alreadyDone: Boolean = false,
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

/**
 * Вопрос-уточнение от инструмента. options — подписи вариантов выбора;
 * optionIds — id записей для каждого варианта (если инструмент выбирает
 * запись по id); allowAll — можно ответить «оба»/«все», инструмент умеет all.
 */
data class Clarification(
    val question: String,
    val options: List<String> = emptyList(),
    val optionIds: List<Long> = emptyList(),
    val allowAll: Boolean = false,
)

/** Инструмент, который отказывается выполняться без уточнения. */
interface Clarifiable {
    suspend fun clarify(args: Args): Clarification?
}

/** Разделы каталога команд (spec-commands.md) для ответа «что ты умеешь». */
object ToolCategory {
    const val TIME = "время и календарь"
    const val CONNECT = "связь"
    const val DEVICE = "устройство"
    const val SCREEN = "экран"
    const val APPS = "приложения"
    const val MEDIA = "медиа"
    const val NAVIGATION = "навигация"
    const val INFO = "информация"
    const val NOTES = "заметки и задачи"
    const val SECURITY = "безопасность"
    const val AGENT = "управление агентом"
    const val FINANCE = "финансы"
    const val HEALTH = "здоровье"
    const val MAIL = "почта и документы"
    const val TRAVEL = "путешествия"
    const val OTHER = "прочее"
}
