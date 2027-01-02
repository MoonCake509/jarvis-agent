package net.jarvis.agent.tools.a11y

import net.jarvis.agent.core.FixedClock

/** Узел для тестов: по умолчанию кликабельный. */
fun uiNode(
    id: String = "",
    text: String = "",
    description: String = "",
    clickable: Boolean = true,
    editable: Boolean = false,
    scrollable: Boolean = false,
): UiNode = UiNode(
    id = id,
    text = text,
    description = description,
    clickable = clickable,
    editable = editable,
    scrollable = scrollable,
)

fun screenTree(packageName: String, appLabel: String, vararg nodes: UiNode): ScreenTree =
    ScreenTree(packageName, appLabel, nodes.toList())

/** Ключ границ узла: по нему двойник различает строки списка с одинаковым id. */
fun boundsKey(node: UiNode): String =
    node.left.toString() + "," + node.top + "," + node.right + "," + node.bottom

/** Пауза без ожидания: сдвигает часы, чтобы тайм-ауты навыка были настоящими. */
class FakeSleeper(private val clock: FixedClock) : Sleeper {

    var slept: Long = 0L

    override suspend fun sleep(millis: Long) {
        slept += millis
        clock.advance(millis)
    }
}

/**
 * Двойник экрана: последовательность «до/после». Клик по узлу переводит
 * драйвер на следующий экран, ввод текста меняет текст узла на месте.
 */
class ScriptedDriver(
    start: ScreenTree,
    private val onOpenApp: Map<String, ScreenTree> = emptyMap(),
    private val onClickById: Map<String, ScreenTree> = emptyMap(),
    private val onClickByText: Map<String, ScreenTree> = emptyMap(),
    private val onLongClickById: Map<String, ScreenTree> = emptyMap(),
    private val onBack: ScreenTree? = null,
    private val onScroll: ScreenTree? = null,
    /** Экраны по границам узла: строки списка с одинаковым id различаются только ими. */
    private val onClickByBounds: Map<String, ScreenTree> = emptyMap(),
) : ScreenDriver {

    var current: ScreenTree = start
    var dumpOverride: DumpResult? = null
    var clickResult: ActionResult = ActionResult.Done
    var longClickResult: ActionResult = ActionResult.Done
    var setTextResult: ActionResult = ActionResult.Done
    var openAppResult: ActionResult? = null
    var backResult: ActionResult = ActionResult.Done
    var scrollResult: ActionResult = ActionResult.Done
    var ignoreSetText: Boolean = false
    var onDump: (() -> Unit)? = null
    val failOnce: MutableSet<String> = mutableSetOf()
    val actions: MutableList<String> = mutableListOf()
    val clicked: MutableList<UiNode> = mutableListOf()
    val typed: MutableList<Pair<String, String>> = mutableListOf()
    val opened: MutableList<String> = mutableListOf()
    var dumps: Int = 0

    override suspend fun dump(): DumpResult {
        dumps++
        onDump?.invoke()
        val override = dumpOverride
        if (override != null) return override
        return DumpResult.Tree(current)
    }

    override suspend fun click(node: UiNode): ActionResult {
        val key = if (node.id.isNotEmpty()) node.id else node.text
        actions += "click:" + key
        clicked += node
        if (failOnce.remove(key)) return ActionResult.NotFound
        if (clickResult !is ActionResult.Done) return clickResult
        val next = onClickByBounds[boundsKey(node)]
            ?: onClickById[node.id]
            ?: onClickByText[node.text]
            ?: onClickByText[node.label]
        if (next != null) current = next
        return ActionResult.Done
    }

    override suspend fun longClick(node: UiNode): ActionResult {
        val key = if (node.id.isNotEmpty()) node.id else node.text
        actions += "long:" + key
        if (longClickResult !is ActionResult.Done) return longClickResult
        val next = onLongClickById[node.id] ?: onClickByText[node.text]
        if (next != null) current = next
        return ActionResult.Done
    }

    override suspend fun setText(node: UiNode, value: String): ActionResult {
        val key = if (node.id.isNotEmpty()) node.id else node.text
        actions += "text:" + key + "=" + value
        typed += key to value
        if (setTextResult !is ActionResult.Done) return setTextResult
        if (ignoreSetText) return ActionResult.Done
        val index = current.nodes.indexOf(node)
        if (index >= 0) {
            val nodes = current.nodes.toMutableList()
            nodes[index] = nodes[index].copy(text = value)
            current = current.copy(nodes = nodes)
        }
        return ActionResult.Done
    }

    override suspend fun scrollForward(node: UiNode?): ActionResult {
        actions += "scroll:" + (node?.id ?: "")
        if (scrollResult !is ActionResult.Done) return scrollResult
        val next = onScroll
        if (next != null) current = next
        return ActionResult.Done
    }

    override suspend fun back(): ActionResult {
        actions += "back"
        if (backResult !is ActionResult.Done) return backResult
        val next = onBack
        if (next != null) current = next
        return ActionResult.Done
    }

    override suspend fun openApp(packageName: String): ActionResult {
        opened += packageName
        actions += "open:" + packageName
        val override = openAppResult
        if (override != null) return override
        val next = onOpenApp[packageName] ?: return ActionResult.NotFound
        current = next
        return ActionResult.Done
    }
}

class FakeTranslator(
    var result: TranslateResult = TranslateResult.Translated("перевод"),
) : TextTranslator {

    var asked: String? = null
    var language: String? = null
    var calls: Int = 0

    override suspend fun translate(text: String, targetLanguage: String): TranslateResult {
        calls++
        asked = text
        language = targetLanguage
        return result
    }
}

