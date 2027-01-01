package net.jarvis.agent.telegram

import android.content.Context
import android.provider.MediaStore

/** Файлы телефона для отправки: по имени или последний изменённый. */
class MediaStoreFileSource(context: Context) : TelegramFileSource {

    private val appContext = context.applicationContext

    override fun resolve(name: String?): String? {
        val projection = arrayOf(MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.DISPLAY_NAME)
        val wanted = name?.trim().orEmpty()
        val selection = if (wanted.isEmpty()) null else MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?"
        val arguments = if (wanted.isEmpty()) null else arrayOf("%" + wanted + "%")
        val order = MediaStore.MediaColumns.DATE_MODIFIED + " DESC"
        return try {
            appContext.contentResolver
                .query(MediaStore.Files.getContentUri("external"), projection, selection, arguments, order)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        } catch (e: Exception) {
            null
        }
    }
}
