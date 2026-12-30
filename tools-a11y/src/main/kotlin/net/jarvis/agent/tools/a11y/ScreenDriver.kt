package net.jarvis.agent.tools.a11y

import kotlinx.coroutines.delay

/**
 * Драйвер экрана для навыков (spec §3, §8). Навык работает по тексту и
 * идентификаторам узлов, а не по координатам: клик по координатам ломается
 * от любой смены вёрстки. Android здесь нет: на телефоне порт реализует
 * адаптер службы доступности, в тестах — двойник.
 */

/** Узел экрана в том виде, в котором его отдаёт служба доступности. */
data class UiNode(
    val id: String = "",
    val text: String = "",
    val description: String = "",
    val className: String = "",
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
) {

    /** Что видит человек: текст узла или его описание. */
    val label: String get() = if (text.isNotEmpty()) text else description

    val centerX: Int get() = (left + right) / 2

    val centerY: Int get() = (top + bottom) / 2

    fun hasText(wanted: String): Boolean {
        val key = wanted.trim()
        if (key.isEmpty()) return false
        return text.contains(key, ignoreCase = true) || description.contains(key, ignoreCase = true)
    }
}

/** Снимок экрана: приложение и видимые узлы по порядку обхода. */
data class ScreenTree(
    val packageName: String,
    val appLabel: String,
    val nodes: List<UiNode>,
) {

    fun byId(id: String): UiNode? = nodes.firstOrNull { it.id.isNotEmpty() && it.id.equals(id, ignoreCase = true) }

    /** Сначала кликабельный узел: поле поиска и строка результата могут содержать одно слово. */
    fun byText(text: String): UiNode? =
        nodes.firstOrNull { it.hasText(text) && it.clickable } ?: nodes.firstOrNull { it.hasText(text) }

    fun hasText(text: String): Boolean = nodes.any { it.hasText(text) }

    fun texts(): List<String> = nodes.map { it.label }.filter { it.isNotEmpty() }

    fun editable(): UiNode? = nodes.firstOrNull { it.editable }

    fun scrollable(): UiNode? = nodes.firstOrNull { it.scrollable }
}

sealed class DumpResult {
    data class Tree(val tree: ScreenTree) : DumpResult()

    /** Служба доступности не подключена. */
    object ServiceUnavailable : DumpResult()

    /** На экране нет текста: защищённое окно или пустой экран. */
    object Protected : DumpResult()

    /** Приложение вне белого списка навыка. */
    data class NotAllowed(val packageName: String) : DumpResult()

    data class Failed(val reason: String) : DumpResult()
}

sealed class ActionResult {
    object Done : ActionResult()
    object ServiceUnavailable : ActionResult()

    /** Действие запрещено: навык не работает вне белого списка. */
    object NotAllowed : ActionResult()

    /** Элемента больше нет на экране. */
    object NotFound : ActionResult()

    data class Failed(val reason: String) : ActionResult()
}

interface ScreenDriver {

    suspend fun dump(): DumpResult

    suspend fun click(node: UiNode): ActionResult

    suspend fun longClick(node: UiNode): ActionResult

    suspend fun setText(node: UiNode, value: String): ActionResult

    /** Прокрутка вперёд по узлу; null — по первому прокручиваемому. */
    suspend fun scrollForward(node: UiNode?): ActionResult

    suspend fun back(): ActionResult

    suspend fun openApp(packageName: String): ActionResult
}

/** Пауза между шагами: на телефоне настоящая, в тестах её нет. */
interface Sleeper {
    suspend fun sleep(millis: Long)
}

object RealSleeper : Sleeper {
    override suspend fun sleep(millis: Long) {
        if (millis > 0L) delay(millis)
    }
}

/** Что сейчас разрешено навыку: ничего, только читать или действовать. */
enum class SessionMode { CLOSED, READ, ACT }

/**
 * Сессия доступа к экрану. Экран читается только внутри запущенного навыка
 * (spec §5): вне сессии драйвер отдаёт отказ, а не содержимое чужого окна.
 * В режиме ACT навык работает только с пакетами из своего белого списка.
 */
class SkillSession {

    @Volatile
    private var mode: SessionMode = SessionMode.CLOSED

    @Volatile
    private var allowed: Set<String> = emptySet()

    fun openRead() {
        mode = SessionMode.READ
        allowed = emptySet()
    }

    fun openAct(packages: Set<String>) {
        mode = SessionMode.ACT
        allowed = packages.toSet()
    }

    fun close() {
        mode = SessionMode.CLOSED
        allowed = emptySet()
    }

    fun mode(): SessionMode = mode

    fun allows(packageName: String): Boolean = when (mode) {
        SessionMode.CLOSED -> false
        SessionMode.READ -> true
        SessionMode.ACT -> allowed.contains(packageName)
    }

    fun allowsActions(): Boolean = mode == SessionMode.ACT
}

/**
 * Отмена навыка голосом: «Отмена» и «Стоп» останавливают шаги. Флаг
 * поднимается только пока навык идёт, иначе отмена без навыка отменила бы
 * следующий запуск.
 */
class SkillControl {

    private val lock = Any()
    private var running = false
    private var cancelled = false

    fun start() = synchronized(lock) {
        running = true
        cancelled = false
    }

    fun finish() = synchronized(lock) {
        running = false
        cancelled = false
    }

    /** true — навык шёл и остановлен; false — навыка не было. */
    fun cancel(): Boolean = synchronized(lock) {
        if (!running) return false
        cancelled = true
        true
    }

    fun isCancelled(): Boolean = synchronized(lock) { cancelled }

    fun isRunning(): Boolean = synchronized(lock) { running }
}

/** Драйвер с правилами доступа: без сессии экран не читается и не меняется. */
class GuardedScreenDriver(
    private val inner: ScreenDriver,
    private val session: SkillSession,
) : ScreenDriver {

    @Volatile
    private var lastPackage: String = ""

    override suspend fun dump(): DumpResult {
        if (session.mode() == SessionMode.CLOSED) {
            return DumpResult.Failed("экран читается только внутри навыка")
        }
        val result = inner.dump()
        if (result is DumpResult.Tree) {
            lastPackage = result.tree.packageName
            if (!session.allows(lastPackage)) return DumpResult.NotAllowed(lastPackage)
        }
        return result
    }

    override suspend fun click(node: UiNode): ActionResult = action { inner.click(node) }

    override suspend fun longClick(node: UiNode): ActionResult = action { inner.longClick(node) }

    override suspend fun setText(node: UiNode, value: String): ActionResult = action { inner.setText(node, value) }

    override suspend fun scrollForward(node: UiNode?): ActionResult = action { inner.scrollForward(node) }

    override suspend fun back(): ActionResult = action { inner.back() }

    override suspend fun openApp(packageName: String): ActionResult {
        if (!session.allowsActions()) return ActionResult.NotAllowed
        if (!session.allows(packageName)) return ActionResult.NotAllowed
        return inner.openApp(packageName)
    }

    private suspend fun action(block: suspend () -> ActionResult): ActionResult {
        if (!session.allowsActions()) return ActionResult.NotAllowed
        if (lastPackage.isNotEmpty() && !session.allows(lastPackage)) return ActionResult.NotAllowed
        return block()
    }
}
