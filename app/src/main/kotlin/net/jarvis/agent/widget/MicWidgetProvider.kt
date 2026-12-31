package net.jarvis.agent.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent

/**
 * Провайдер виджета 1x1: onUpdate/onEnabled всегда возвращают обычный цвет (добавление,
 * перезагрузка, обновление приложения), а onReceive принимает страховочный таймаут нажатия.
 */
class MicWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        MicWidgetController.resetOnUpdate(context)
    }

    override fun onEnabled(context: Context) {
        MicWidgetController.resetOnUpdate(context)
    }

    override fun onDisabled(context: Context) {
        MicWidgetController.onDisabled(context)
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == MicWidgetController.ACTION_SAFETY_TIMEOUT) {
            MicWidgetController.onSafetyTimeout(context)
            return
        }
        super.onReceive(context, intent)
    }
}
