package net.jarvis.agent.tools.system.android

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.tools.system.CompressedPhoto
import net.jarvis.agent.tools.system.FileEntry
import net.jarvis.agent.tools.system.FileStore
import net.jarvis.agent.tools.system.FilesResult
import net.jarvis.agent.tools.system.PhotosStats
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * Файлы через MediaStore: загрузки — MediaStore.Downloads, фото —
 * MediaStore.Images. Удаление — ContentResolver.delete, сжатие — BitmapFactory
 * и JPEG с понижением качества; результат пишется в MediaStore.Downloads.
 *
 * Загрузки чужих приложений: до Android 13 хватает READ_EXTERNAL_STORAGE,
 * начиная с Android 13 — только «доступ ко всем файлам»
 * (MANAGE_EXTERNAL_STORAGE), иначе честный FilesResult.NoPermission.
 */
class AndroidFileStore(context: Context) : FileStore {

    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver

    override suspend fun recent(limit: Int): FilesResult<List<FileEntry>> =
        withContext<FilesResult<List<FileEntry>>>(Dispatchers.IO) {
            if (!canReadDownloads()) return@withContext FilesResult.NoPermission
            try {
                FilesResult.Ok(queryDownloads(limit.coerceIn(1, MAX_QUERY_LIMIT), null))
            } catch (e: Exception) {
                FilesResult.Failed(reason(e))
            }
        }

    override suspend fun find(name: String): FilesResult<List<FileEntry>> =
        withContext<FilesResult<List<FileEntry>>>(Dispatchers.IO) {
            if (!canReadDownloads()) return@withContext FilesResult.NoPermission
            val query = name.trim()
            if (query.isEmpty()) return@withContext FilesResult.Ok(emptyList())
            try {
                FilesResult.Ok(queryDownloads(FIND_LIMIT, query))
            } catch (e: Exception) {
                FilesResult.Failed(reason(e))
            }
        }

    override suspend fun photosStats(): FilesResult<PhotosStats> =
        withContext<FilesResult<PhotosStats>>(Dispatchers.IO) {
            if (!canReadImages()) return@withContext FilesResult.NoPermission
            try {
                var count = 0
                var total = 0L
                resolver.query(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.SIZE),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
                    while (cursor.moveToNext()) {
                        count++
                        val size = if (cursor.isNull(sizeIdx)) 0L else cursor.getLong(sizeIdx)
                        if (size > 0L) total += size
                    }
                }
                FilesResult.Ok(PhotosStats(count, total))
            } catch (e: Exception) {
                FilesResult.Failed(reason(e))
            }
        }

    override suspend fun clearDownloads(): FilesResult<Int> =
        withContext<FilesResult<Int>>(Dispatchers.IO) {
            if (!canReadDownloads()) return@withContext FilesResult.NoPermission
            val collection = downloadsCollection()
            try {
                val ids = mutableListOf<Long>()
                resolver.query(collection, arrayOf(MediaStore.Downloads._ID), null, null, null)?.use { cursor ->
                    while (cursor.moveToNext()) ids += cursor.getLong(0)
                }
                var removed = 0
                var firstProblem: String? = null
                for (id in ids) {
                    try {
                        val rows = resolver.delete(ContentUris.withAppendedId(collection, id), null, null)
                        if (rows > 0) removed += rows
                    } catch (e: SecurityException) {
                        if (firstProblem == null) {
                            firstProblem = "система не разрешает удалять файлы других приложений"
                        }
                    } catch (e: Exception) {
                        if (firstProblem == null) firstProblem = reason(e)
                    }
                }
                if (removed == 0 && firstProblem != null) FilesResult.Failed(firstProblem) else FilesResult.Ok(removed)
            } catch (e: Exception) {
                FilesResult.Failed(reason(e))
            }
        }

    override suspend fun compressPhoto(name: String?): FilesResult<CompressedPhoto> =
        withContext<FilesResult<CompressedPhoto>>(Dispatchers.IO) {
            if (!canReadImages()) return@withContext FilesResult.NoPermission
            try {
                val photo = findPhoto(name)
                    ?: return@withContext FilesResult.Failed(
                        if (name.isNullOrBlank()) "в галерее нет фото" else "не нашёл фото «" + name.trim() + "»",
                    )
                compress(photo)
            } catch (e: Exception) {
                FilesResult.Failed(reason(e))
            }
        }

    private fun queryDownloads(limit: Int, nameLike: String?): List<FileEntry> {
        val collection = downloadsCollection()
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.SIZE,
            MediaStore.Downloads.DATE_MODIFIED,
            MediaStore.Downloads.MIME_TYPE,
            MediaStore.Downloads.RELATIVE_PATH,
        )
        val selection: String?
        val selectionArgs: Array<String>?
        if (nameLike != null) {
            selection = MediaStore.Downloads.DISPLAY_NAME + " LIKE ? ESCAPE '\\'"
            selectionArgs = arrayOf("%" + escapeLike(nameLike) + "%")
        } else {
            selection = null
            selectionArgs = null
        }
        val found = mutableListOf<FileEntry>()
        resolver.query(
            collection,
            projection,
            selection,
            selectionArgs,
            MediaStore.Downloads.DATE_MODIFIED + " DESC",
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)
            val modifiedIdx = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED)
            val mimeIdx = cursor.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE)
            val pathIdx = cursor.getColumnIndexOrThrow(MediaStore.Downloads.RELATIVE_PATH)
            while (cursor.moveToNext() && found.size < limit) {
                val name = cursor.getString(nameIdx) ?: continue
                val size = if (cursor.isNull(sizeIdx)) 0L else cursor.getLong(sizeIdx)
                val modified = cursor.getLong(modifiedIdx) * 1000L
                val mime = cursor.getString(mimeIdx) ?: ""
                val relative = cursor.getString(pathIdx) ?: ""
                found += FileEntry(
                    name = name,
                    path = relative + name,
                    sizeBytes = size,
                    modifiedMillis = modified,
                    mimeType = mime,
                )
            }
        }
        return found
    }

    private fun findPhoto(name: String?): PhotoRecord? {
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE,
        )
        val selection: String?
        val selectionArgs: Array<String>?
        if (name.isNullOrBlank()) {
            selection = null
            selectionArgs = null
        } else {
            selection = MediaStore.Images.Media.DISPLAY_NAME + " LIKE ? ESCAPE '\\'"
            selectionArgs = arrayOf("%" + escapeLike(name.trim()) + "%")
        }
        var found: PhotoRecord? = null
        resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            MediaStore.Images.Media.DATE_MODIFIED + " DESC",
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val id = cursor.getLong(0)
                val displayName = cursor.getString(1) ?: DEFAULT_PHOTO_NAME
                val size = if (cursor.isNull(2)) 0L else cursor.getLong(2)
                found = PhotoRecord(
                    uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id),
                    name = displayName,
                    sizeBytes = size,
                )
            }
        }
        return found
    }

    private fun compress(photo: PhotoRecord): FilesResult<CompressedPhoto> {
        val decoded = resolver.openInputStream(photo.uri)?.use { stream -> BitmapFactory.decodeStream(stream) }
            ?: return FilesResult.Failed("не смог прочитать изображение")
        val scaled = scaleDown(decoded)
        if (scaled !== decoded) decoded.recycle()
        try {
            val encoded = encodeJpeg(scaled, photo.sizeBytes)
                ?: return FilesResult.Failed("это фото уже сильно сжато: меньше сделать не получилось")
            val outName = outputName(photo.name)
            val uri = insertDownload(outName, encoded)
                ?: return FilesResult.Failed("не смог сохранить сжатое фото в загрузки")
            return FilesResult.Ok(
                CompressedPhoto(
                    path = Environment.DIRECTORY_DOWNLOADS + "/" + outName,
                    originalBytes = photo.sizeBytes,
                    compressedBytes = encoded.size.toLong(),
                ),
            )
        } finally {
            if (!scaled.isRecycled) scaled.recycle()
        }
    }

    /** Уменьшает слишком большой снимок до MAX_SIDE по длинной стороне; маленький возвращает как есть. */
    private fun scaleDown(bitmap: Bitmap): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= MAX_SIDE) return bitmap
        val ratio = MAX_SIDE.toFloat() / longest
        val width = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, width, height, true)
    }

    /**
     * Подбирает качество JPEG: останавливается на первом, что меньше исходника.
     * Если размер исходника неизвестен (0), берёт первое качество из списка.
     * Возвращает null, если даже самое сильное сжатие не меньше исходника.
     */
    private fun encodeJpeg(bitmap: Bitmap, originalBytes: Long): ByteArray? {
        var smallest: ByteArray? = null
        for (quality in QUALITIES) {
            val buffer = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, buffer)) continue
            val bytes = buffer.toByteArray()
            smallest = bytes
            if (originalBytes <= 0L) return bytes
            if (bytes.size.toLong() < originalBytes) return bytes
        }
        val result = smallest ?: return null
        return if (originalBytes > 0L && result.size.toLong() >= originalBytes) null else result
    }

    private fun insertDownload(name: String, bytes: ByteArray): Uri? {
        val collection = downloadsCollection()
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "image/jpeg")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = try {
            resolver.insert(collection, values)
        } catch (e: Exception) {
            null
        } ?: return null
        try {
            val stream = resolver.openOutputStream(uri)
            if (stream == null) {
                resolver.delete(uri, null, null)
                return null
            }
            stream.use { it.write(bytes) }
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            return uri
        } catch (e: Exception) {
            try {
                resolver.delete(uri, null, null)
            } catch (ignored: Exception) {
                // недописанный файл уберёт система при очистке
            }
            return null
        }
    }

    private fun outputName(source: String): String {
        val dot = source.lastIndexOf('.')
        val base = if (dot > 0) source.substring(0, dot) else source
        return base + "_small.jpg"
    }

    private fun downloadsCollection(): Uri =
        MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL)

    private fun canReadDownloads(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Environment.isExternalStorageManager()
        } else {
            hasPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

    private fun canReadImages(): Boolean =
        hasPermission(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_IMAGES
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            },
        )

    private fun hasPermission(permission: String): Boolean =
        appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun escapeLike(text: String): String =
        text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private fun reason(e: Exception): String = e.message ?: e.javaClass.simpleName

    private data class PhotoRecord(val uri: Uri, val name: String, val sizeBytes: Long)

    private companion object {
        const val MAX_QUERY_LIMIT = 50
        const val FIND_LIMIT = 20
        const val MAX_SIDE = 1600
        const val DEFAULT_PHOTO_NAME = "photo.jpg"
        val QUALITIES = intArrayOf(75, 60, 45, 30)
    }
}
