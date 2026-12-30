package net.jarvis.agent.tools.a11y.android

import android.content.Context

/** Название приложения по пакету; если не нашли — сам пакет. */
internal fun appLabel(context: Context, packageName: String): String = try {
    val manager = context.packageManager
    manager.getApplicationLabel(manager.getApplicationInfo(packageName, 0)).toString()
} catch (e: Exception) {
    packageName
}
