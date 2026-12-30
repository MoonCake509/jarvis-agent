package net.jarvis.agent.bridge

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.tools.server.AttachmentSink

/**
 * Вложение из письма сохраняется в «Загрузки/Jarvis»: файл виден владельцу,
 * разрешений на запись не нужно (API 30+).
 */
class AppAttachmentSink(context: Context) : AttachmentSink {

    private val resolver = context.applicationContext.contentResolver

    override suspend fun save(name: String, bytes: ByteArray): String? = withContext(Dispatchers.IO) {
        val safe = safeName(name)
        try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safe)
                put(MediaStore.Downloads.MIME_TYPE, mimeOf(safe))
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext null
            val stream = resolver.openOutputStream(target) ?: return@withContext null
            stream.use { output ->
                output.write(bytes)
                output.flush()
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(target, values, null, null)
            "Загрузки/" + FOLDER + "/" + safe
        } catch (e: Exception) {
            null
        }
    }

    private fun safeName(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        return if (cleaned.isEmpty()) "attachment" else cleaned.take(120)
    }

    private fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "application/pdf"
        "txt" -> "text/plain"
        "csv" -> "text/csv"
        "doc" -> "application/msword"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xls" -> "application/vnd.ms-excel"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "zip" -> "application/zip"
        else -> "application/octet-stream"
    }

    private companion object {
        const val FOLDER = "Jarvis"
    }
}
