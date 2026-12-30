package net.jarvis.agent.tools.system.android

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.view.KeyEvent
import net.jarvis.agent.tools.system.MediaController
import net.jarvis.agent.tools.system.MediaResult

/**
 * Музыка: клавиши уходят текущему медиасеансу через AudioManager.
 * Состояние плеера агент не читает; «что играет» берётся из уведомления
 * плеера (NotificationListenerService). Выбранный в медиатеке трек
 * играет собственный MediaPlayer по content-uri.
 */
class AndroidMediaController(context: Context) : MediaController {

    private val appContext = context.applicationContext
    private val audio: AudioManager? = appContext.getSystemService(AudioManager::class.java)
    private var player: MediaPlayer? = null

    override fun play(): MediaResult = key(KeyEvent.KEYCODE_MEDIA_PLAY)

    override fun pause(): MediaResult = key(KeyEvent.KEYCODE_MEDIA_PAUSE)

    override fun next(): MediaResult = key(KeyEvent.KEYCODE_MEDIA_NEXT)

    override fun previous(): MediaResult = key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)

    override fun nowPlaying(): String? = NotificationHub.store.nowPlaying

    override fun playTrack(uri: String): MediaResult {
        return try {
            releasePlayer()
            val mediaPlayer = MediaPlayer()
            mediaPlayer.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            mediaPlayer.setDataSource(appContext, Uri.parse(uri))
            mediaPlayer.prepare()
            mediaPlayer.start()
            player = mediaPlayer
            MediaResult.Applied
        } catch (e: Exception) {
            releasePlayer()
            MediaResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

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

    private fun releasePlayer() {
        try {
            player?.release()
        } catch (e: Exception) {
            // плеер уже освобождён
        }
        player = null
    }
}
