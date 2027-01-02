package net.jarvis.agent.tools.a11y.android

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.tools.a11y.ActionResult
import net.jarvis.agent.tools.a11y.DumpResult
import net.jarvis.agent.tools.a11y.LiveNode
import net.jarvis.agent.tools.a11y.NodeMatch
import net.jarvis.agent.tools.a11y.ScreenDriver
import net.jarvis.agent.tools.a11y.ScreenTree
import net.jarvis.agent.tools.a11y.UiNode

/**
 * Драйвер экрана на службе доступности: снимок узлов и действия по узлу.
 * Действия выполняются только через найденный на экране узел: клик по
 * координатам не используется (spec §8).
 */
class A11yScreenDriver(context: Context) : ScreenDriver {

    private val appContext = context.applicationContext

    override suspend fun dump(): DumpResult = withContext(Dispatchers.IO) {
        val service = A11yBridge.service ?: return@withContext DumpResult.ServiceUnavailable
        val root = try {
            service.rootInActiveWindow
        } catch (e: Exception) {
            return@withContext DumpResult.Failed(e.message ?: e.javaClass.simpleName)
        } ?: return@withContext DumpResult.Protected
        try {
            val nodes = ArrayList<UiNode>()
            collect(root, nodes, 0)
            if (nodes.isEmpty()) return@withContext DumpResult.Protected
            val packageName = root.packageName?.toString().orEmpty()
            DumpResult.Tree(ScreenTree(packageName, appLabel(appContext, packageName), nodes))
        } catch (e: Exception) {
            DumpResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override suspend fun click(node: UiNode): ActionResult = withContext(Dispatchers.IO) {
        perform(node, AccessibilityNodeInfo.ACTION_CLICK)
    }

    override suspend fun longClick(node: UiNode): ActionResult = withContext(Dispatchers.IO) {
        perform(node, AccessibilityNodeInfo.ACTION_LONG_CLICK)
    }

    override suspend fun setText(node: UiNode, value: String): ActionResult = withContext(Dispatchers.IO) {
        if (A11yBridge.service == null) return@withContext ActionResult.ServiceUnavailable
        val live = find(node) ?: return@withContext ActionResult.NotFound
        try {
            val arguments = Bundle()
            arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            if (live.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) {
                ActionResult.Done
            } else {
                ActionResult.Failed("система не приняла текст")
            }
        } catch (e: Exception) {
            ActionResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override suspend fun scrollForward(node: UiNode?): ActionResult = withContext(Dispatchers.IO) {
        val service = A11yBridge.service ?: return@withContext ActionResult.ServiceUnavailable
        val root = try {
            service.rootInActiveWindow
        } catch (e: Exception) {
            return@withContext ActionResult.Failed(e.message ?: e.javaClass.simpleName)
        } ?: return@withContext ActionResult.NotFound
        val live = (if (node == null) findScrollable(root) else find(node))
            ?: return@withContext ActionResult.NotFound
        if (live.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
            ActionResult.Done
        } else {
            ActionResult.Failed("прокрутить не получилось")
        }
    }

    override suspend fun back(): ActionResult = withContext(Dispatchers.IO) {
        val service = A11yBridge.service ?: return@withContext ActionResult.ServiceUnavailable
        try {
            if (service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)) {
                ActionResult.Done
            } else {
                ActionResult.Failed("система не отреагировала")
            }
        } catch (e: Exception) {
            ActionResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override suspend fun openApp(packageName: String): ActionResult = withContext(Dispatchers.IO) {
        if (A11yBridge.service == null) return@withContext ActionResult.ServiceUnavailable
        val intent = try {
            appContext.packageManager.getLaunchIntentForPackage(packageName)
        } catch (e: Exception) {
            null
        } ?: return@withContext ActionResult.NotFound
        try {
            appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ActionResult.Done
        } catch (e: Exception) {
            ActionResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun perform(node: UiNode, action: Int): ActionResult {
        if (A11yBridge.service == null) return ActionResult.ServiceUnavailable
        val live = find(node) ?: return ActionResult.NotFound
        return try {
            if (live.performAction(action)) {
                ActionResult.Done
            } else {
                ActionResult.Failed("система не отреагировала")
            }
        } catch (e: Exception) {
            ActionResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * Живой узел для действия. У строк списка один id на все строки, поэтому
     * сначала ищем узел, совпадающий ещё и по границам, затем — по подписи и
     * id, и только в крайнем случае — по любому из полей, как раньше.
     */
    private fun find(wanted: UiNode): AccessibilityNodeInfo? {
        val root = try {
            A11yBridge.service?.rootInActiveWindow
        } catch (e: Exception) {
            null
        } ?: return null
        search(root, wanted, 0, Match.BOUNDS)?.let { return it }
        search(root, wanted, 0, Match.IDENTITY)?.let { return it }
        return search(root, wanted, 0, Match.ANY)
    }

    private enum class Match { BOUNDS, IDENTITY, ANY }

    private fun search(node: AccessibilityNodeInfo, wanted: UiNode, depth: Int, mode: Match): AccessibilityNodeInfo? {
        if (depth > MAX_DEPTH) return null
        if (matches(node, wanted, mode)) return node
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val found = search(child, wanted, depth + 1, mode)
            if (found != null) return found
        }
        return null
    }

    private fun matches(node: AccessibilityNodeInfo, wanted: UiNode, mode: Match): Boolean {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val live = LiveNode(
            id = node.viewIdResourceName?.toString().orEmpty(),
            text = node.text?.toString()?.trim().orEmpty(),
            description = node.contentDescription?.toString()?.trim().orEmpty(),
            left = bounds.left,
            top = bounds.top,
            right = bounds.right,
            bottom = bounds.bottom,
        )
        return when (mode) {
            Match.BOUNDS -> NodeMatch.withBounds(wanted, live)
            Match.IDENTITY -> NodeMatch.identity(wanted, live)
            Match.ANY -> NodeMatch.any(wanted, live)
        }
    }

    private fun findScrollable(node: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > MAX_DEPTH) return null
        if (node.isScrollable) return node
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val found = findScrollable(child, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun collect(node: AccessibilityNodeInfo, nodes: MutableList<UiNode>, depth: Int) {
        if (depth > MAX_DEPTH || nodes.size >= MAX_NODES) return
        if (node.isVisibleToUser) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            val text = node.text?.toString()?.trim().orEmpty()
            val description = node.contentDescription?.toString()?.trim().orEmpty()
            val id = node.viewIdResourceName?.toString().orEmpty()
            if (text.isNotEmpty() || description.isNotEmpty() || id.isNotEmpty()) {
                nodes += UiNode(
                    id = id,
                    text = text,
                    description = description,
                    className = node.className?.toString().orEmpty(),
                    clickable = node.isClickable,
                    editable = node.isEditable,
                    scrollable = node.isScrollable,
                    left = bounds.left,
                    top = bounds.top,
                    right = bounds.right,
                    bottom = bounds.bottom,
                )
            }
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            collect(child, nodes, depth + 1)
        }
    }

    private companion object {
        const val MAX_DEPTH = 40
        const val MAX_NODES = 400
    }
}
