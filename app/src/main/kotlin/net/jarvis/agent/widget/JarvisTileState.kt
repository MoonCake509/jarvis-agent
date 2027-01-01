package net.jarvis.agent.widget

import net.jarvis.agent.R

/**
 * Состояние плитки быстрых настроек по состоянию голосового захвата.
 * Чистая логика: плитка «активна», пока идёт слушание, иначе «неактивна».
 */
object JarvisTileState {
    const val STATE_INACTIVE = 0
    const val STATE_ACTIVE = 1

    fun tileState(state: MicWidgetState): Int = when (state) {
        MicWidgetState.LISTENING -> STATE_ACTIVE
        MicWidgetState.IDLE, MicWidgetState.ERROR -> STATE_INACTIVE
    }

    fun contentDescription(state: MicWidgetState): Int = when (state) {
        MicWidgetState.LISTENING -> R.string.widget_mic_content_description_listening
        MicWidgetState.ERROR -> R.string.widget_mic_content_description_error
        MicWidgetState.IDLE -> R.string.widget_mic_content_description
    }
}
