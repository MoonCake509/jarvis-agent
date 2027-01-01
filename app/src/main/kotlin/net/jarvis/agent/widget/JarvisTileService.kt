package net.jarvis.agent.widget

import android.app.PendingIntent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import net.jarvis.agent.R

/**
 * Плитка быстрых настроек «Джарвис» (блок 18): нажатие запускает тот же
 * голосовой захват, что и виджет (VoiceCaptureActivity), а состояние плитки
 * показывает, слушает ли агент.
 */
class JarvisTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    override fun onClick() {
        super.onClick()
        val intent = MicWidgetIntents.captureIntent(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this,
                    MicWidgetContract.REQUEST_CODE_CAPTURE,
                    intent,
                    MicWidgetIntents.pendingFlags,
                ),
            )
        } else {
            // Android 11–13: startActivityAndCollapse(PendingIntent) есть только с API 34,
            // а вариант с Intent у приложений с targetSdk 34+ бросает
            // UnsupportedOperationException (lint: StartActivityAndCollapseDeprecated).
            // Поэтому здесь захват открывается обычным запуском активности из службы
            // (FLAG_ACTIVITY_NEW_TASK уже в captureIntent); шторка может остаться открытой.
            startActivity(intent)
        }
    }

    private fun refresh() {
        val tile: Tile = qsTile ?: return
        val state = MicWidgetController.read(this).state
        tile.state = JarvisTileState.tileState(state)
        tile.label = getString(R.string.widget_label)
        tile.contentDescription = getString(JarvisTileState.contentDescription(state))
        tile.updateTile()
    }
}
