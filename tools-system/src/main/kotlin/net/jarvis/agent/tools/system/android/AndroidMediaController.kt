package net.jarvis.agent.tools.system.android

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import net.jarvis.agent.tools.system.MediaController
import net.jarvis.agent.tools.system.MediaResult

/**
 * Музыка: клавиши уходят текущему медиасеансу через AudioManager.
 * Состояние плеера агент не читает; «что играет» берётся из уведомления
 * плеера (NotificationListenerService).
 */
class AndroidMediaController(context: Context) : MediaController {

    private val audio: AudioManager? = context.applicationContext.getSystemService(AudioManager::class.java)

    override fun play(): MediaResult = key(KeyEvent.KEYCODE_MEDIA_PLAY)

    override fun pause(): MediaResult = key(KeyEvent.KEYCODE_MEDIA_PAUSE)

    override fun next(): MediaResult = key(KeyEvent.KEYCODE_MEDIA_NEXT)

    override fun previous(): MediaResult = key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)

    override fun nowPlaying(): String? = NotificationHub.store.nowPlaying

    private fun key(code: Int): MediaResult {
        val manager = audio ?: return MediaResult.Failed("звук недоступен")
        return try {
            manager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            manager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            MediaResult.Applied
        } catch (e: Exception) {
            MediaResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }
}
