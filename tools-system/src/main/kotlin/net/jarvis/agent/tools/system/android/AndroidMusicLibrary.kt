package net.jarvis.agent.tools.system.android

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.tools.system.MusicLibrary
import net.jarvis.agent.tools.system.MusicSearchResult
import net.jarvis.agent.tools.system.MusicTrack
import java.util.Locale

/**
 * Поиск в локальной медиатеке по названию, исполнителю или альбому без учёта
 * регистра. Разрешение на аудио проверяется до запроса, поэтому без него
 * инструмент честно говорит, что доступа нет.
 */
class AndroidMusicLibrary(context: Context) : MusicLibrary {

    private val appContext = context.applicationContext

    override suspend fun search(query: String): MusicSearchResult = withContext(Dispatchers.IO) {
        val permission = requiredPermission()
        if (appContext.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            return@withContext MusicSearchResult.NeedsPermission(permission)
        }
        val key = query.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return@withContext MusicSearchResult.Found(emptyList())
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
        )
        val found = mutableListOf<MusicTrack>()
        try {
            appContext.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                MediaStore.Audio.Media.TITLE + " ASC",
            )?.use { cursor ->
                while (cursor.moveToNext() && found.size < MAX_RESULTS) {
                    val title = cursor.getString(1).orEmpty()
                    val artist = cursor.getString(2).orEmpty()
                    val album = cursor.getString(3).orEmpty()
                    val matches = title.lowercase(Locale.ROOT).contains(key) ||
                        artist.lowercase(Locale.ROOT).contains(key) ||
                        album.lowercase(Locale.ROOT).contains(key)
                    if (!matches) continue
                    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cursor.getLong(0))
                    found += MusicTrack(title, artist, album, uri.toString())
                }
            }
        } catch (e: Exception) {
            return@withContext MusicSearchResult.Failed(e.message ?: e.javaClass.simpleName)
        }
        MusicSearchResult.Found(found)
    }

    private fun requiredPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private companion object {
        const val MAX_RESULTS = 20
    }
}
