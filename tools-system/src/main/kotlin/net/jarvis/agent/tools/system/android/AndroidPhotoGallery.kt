package net.jarvis.agent.tools.system.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import net.jarvis.agent.tools.system.PhotoGallery
import net.jarvis.agent.tools.system.PhotoItem

/** Последние снимки из медиатеки: только чтение, без записи и без отправки. */
class AndroidPhotoGallery(context: Context) : PhotoGallery {

    private val appContext = context.applicationContext

    override fun available(): Boolean =
        appContext.checkSelfPermission(permission()) == PackageManager.PERMISSION_GRANTED

    override fun recent(limit: Int): List<PhotoItem> {
        if (!available()) return emptyList()
        val projection = arrayOf(
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_MODIFIED,
        )
        val found = mutableListOf<PhotoItem>()
        try {
            appContext.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                MediaStore.Images.Media.DATE_MODIFIED + " DESC",
            )?.use { cursor ->
                while (cursor.moveToNext() && found.size < limit) {
                    val name = cursor.getString(0) ?: continue
                    val taken = if (cursor.isNull(1)) cursor.getLong(2) * 1000L else cursor.getLong(1)
                    found += PhotoItem(name, taken)
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return found
    }

    private fun permission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
}
