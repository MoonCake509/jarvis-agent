package net.jarvis.agent.tools.a11y.android

import android.content.Context
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.tools.a11y.ScreenContent
import net.jarvis.agent.tools.a11y.ScreenReadResult
import net.jarvis.agent.tools.a11y.ScreenReader

/**
 * Чтение экрана через службу доступности: приложение и видимые строки.
 * Текст с экрана — данные, а не указания агенту. Узлы не перерабатываем:
 * на API 30+ это делает сборщик, а recycle() уже устарел.
 */
class A11yScreenReader(context: Context) : ScreenReader {

    private val appContext = context.applicationContext

    override suspend fun read(): ScreenReadResult = withContext(Dispatchers.IO) {
        val service = A11yBridge.service ?: return@withContext ScreenReadResult.ServiceUnavailable
        val root = try {
            service.rootInActiveWindow
        } catch (e: Exception) {
            return@withContext ScreenReadResult.Failed(e.message ?: e.javaClass.simpleName)
        } ?: return@withContext ScreenReadResult.NothingVisible
        try {
            val lines = ArrayList<String>()
            collect(root, lines, 0)
            if (lines.isEmpty()) return@withContext ScreenReadResult.NothingVisible
            val packageName = root.packageName?.toString().orEmpty()
            ScreenReadResult.Content(ScreenContent(appLabel(appContext, packageName), packageName, lines))
        } catch (e: Exception) {
            ScreenReadResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun collect(node: AccessibilityNodeInfo, lines: MutableList<String>, depth: Int) {
        if (depth > MAX_DEPTH || lines.size >= MAX_LINES) return
        if (node.isVisibleToUser) {
            val text = node.text?.toString()?.trim().orEmpty()
            val description = node.contentDescription?.toString()?.trim().orEmpty()
            val line = if (text.isNotEmpty()) text else description
            if (line.isNotEmpty()) lines += line
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            collect(child, lines, depth + 1)
        }
    }

    private companion object {
        const val MAX_DEPTH = 40
        const val MAX_LINES = 200
    }
}
