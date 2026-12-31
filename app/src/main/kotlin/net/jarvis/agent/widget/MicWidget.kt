package net.jarvis.agent.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import net.jarvis.agent.R

/** Контракт виджета: один layout, одна кнопка, один explicit intent на захват голоса. */
object MicWidgetContract {
    const val APPWIDGET_UPDATE = "android.appwidget.action.APPWIDGET_UPDATE"
    const val CAPTURE_ACTION = "net.jarvis.agent.action.WIDGET_VOICE_CAPTURE"
    const val REQUEST_CODE_CAPTURE = 4201
    const val CAPTURE_ACTIVITY_NAME = "net.jarvis.agent.widget.VoiceCaptureActivity"
    const val CAPTURE_TIMEOUT_MILLIS = 20_000L
    val LAYOUT_RES: Int = R.layout.mic_widget
    val BUTTON_ID: Int = R.id.widget_mic
    val MIC_CONTENT_DESCRIPTION_RES: Int = R.string.widget_mic_content_description
}

data class MicWidgetClickSpec(
    val action: String,
    val activityClassName: String,
    val requestCode: Int,
    val pendingIntentFlags: Int,
)

object MicWidgetIntents {
    val pendingFlags: Int = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    fun clickSpec(): MicWidgetClickSpec = MicWidgetClickSpec(
        action = MicWidgetContract.CAPTURE_ACTION,
        activityClassName = VoiceCaptureActivity::class.java.name,
        requestCode = MicWidgetContract.REQUEST_CODE_CAPTURE,
        pendingIntentFlags = pendingFlags,
    )

    fun captureIntent(context: Context): Intent =
        Intent(context, VoiceCaptureActivity::class.java).apply {
            action = MicWidgetContract.CAPTURE_ACTION
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }

    fun clickPendingIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            MicWidgetContract.REQUEST_CODE_CAPTURE,
            captureIntent(context),
            pendingFlags,
        )
}

object MicWidgetViews {
    fun build(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, MicWidgetContract.LAYOUT_RES)
        views.setContentDescription(
            MicWidgetContract.BUTTON_ID,
            context.getString(MicWidgetContract.MIC_CONTENT_DESCRIPTION_RES),
        )
        views.setOnClickPendingIntent(
            MicWidgetContract.BUTTON_ID,
            MicWidgetIntents.clickPendingIntent(context),
        )
        return views
    }
}
