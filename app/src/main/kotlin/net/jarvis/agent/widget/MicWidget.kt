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
    val ROOT_ID: Int = R.id.widget_root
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

/** Методы RemoteViews, которыми состояние виджета переносится на экран (блок 15). */
enum class MicWidgetViewMethod {
    SET_BACKGROUND_RESOURCE,
    SET_IMAGE_RESOURCE,
}

/** Один вызов RemoteViews: какой view, каким методом и какой ресурс (блок 15). */
data class MicWidgetViewCall(
    val viewId: Int,
    val method: MicWidgetViewMethod,
    val resourceRes: Int,
)

/** Внешний вид виджета в одном состоянии: фон плитки, фон кнопки, иконка и описание. */
data class MicWidgetVisual(
    val state: MicWidgetState,
    val rootBackgroundRes: Int,
    val buttonBackgroundRes: Int,
    val iconRes: Int,
    val contentDescriptionRes: Int,
)

/** Цвета и иконки состояний: обычное — тёмная плитка с микрофоном, слушаю — синяя с волной, ошибка — красная. */
object MicWidgetVisuals {
    val IDLE: MicWidgetVisual = MicWidgetVisual(
        state = MicWidgetState.IDLE,
        rootBackgroundRes = R.drawable.widget_background,
        buttonBackgroundRes = R.drawable.widget_mic_button,
        iconRes = R.drawable.ic_widget_mic,
        contentDescriptionRes = R.string.widget_mic_content_description,
    )
    val LISTENING: MicWidgetVisual = MicWidgetVisual(
        state = MicWidgetState.LISTENING,
        rootBackgroundRes = R.drawable.widget_background_listening,
        buttonBackgroundRes = R.drawable.widget_mic_button_listening,
        iconRes = R.drawable.ic_widget_mic_listening,
        contentDescriptionRes = R.string.widget_mic_content_description_listening,
    )
    val ERROR: MicWidgetVisual = MicWidgetVisual(
        state = MicWidgetState.ERROR,
        rootBackgroundRes = R.drawable.widget_background_error,
        buttonBackgroundRes = R.drawable.widget_mic_button_error,
        iconRes = R.drawable.ic_widget_mic,
        contentDescriptionRes = R.string.widget_mic_content_description_error,
    )

    fun of(state: MicWidgetState): MicWidgetVisual = when (state) {
        MicWidgetState.IDLE -> IDLE
        MicWidgetState.LISTENING -> LISTENING
        MicWidgetState.ERROR -> ERROR
    }
}

object MicWidgetViews {
    private const val METHOD_SET_BACKGROUND_RESOURCE = "setBackgroundResource"

    /** Какие именно вызовы RemoteViews нужны для состояния: id view, метод, ресурс. */
    fun calls(visual: MicWidgetVisual): List<MicWidgetViewCall> = listOf(
        MicWidgetViewCall(
            viewId = MicWidgetContract.ROOT_ID,
            method = MicWidgetViewMethod.SET_BACKGROUND_RESOURCE,
            resourceRes = visual.rootBackgroundRes,
        ),
        MicWidgetViewCall(
            viewId = MicWidgetContract.BUTTON_ID,
            method = MicWidgetViewMethod.SET_BACKGROUND_RESOURCE,
            resourceRes = visual.buttonBackgroundRes,
        ),
        MicWidgetViewCall(
            viewId = MicWidgetContract.BUTTON_ID,
            method = MicWidgetViewMethod.SET_IMAGE_RESOURCE,
            resourceRes = visual.iconRes,
        ),
    )

    fun build(context: Context, state: MicWidgetState = MicWidgetState.IDLE): RemoteViews {
        val visual = MicWidgetVisuals.of(state)
        val views = RemoteViews(context.packageName, MicWidgetContract.LAYOUT_RES)
        calls(visual).forEach { call ->
            when (call.method) {
                MicWidgetViewMethod.SET_BACKGROUND_RESOURCE ->
                    views.setInt(call.viewId, METHOD_SET_BACKGROUND_RESOURCE, call.resourceRes)
                MicWidgetViewMethod.SET_IMAGE_RESOURCE ->
                    views.setImageViewResource(call.viewId, call.resourceRes)
            }
        }
        views.setContentDescription(
            MicWidgetContract.BUTTON_ID,
            context.getString(visual.contentDescriptionRes),
        )
        views.setOnClickPendingIntent(
            MicWidgetContract.BUTTON_ID,
            MicWidgetIntents.clickPendingIntent(context),
        )
        return views
    }
}
