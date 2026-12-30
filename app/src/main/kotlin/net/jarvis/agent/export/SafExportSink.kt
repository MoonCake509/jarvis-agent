package net.jarvis.agent.export

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.settings.SettingsStore
import net.jarvis.agent.tools.local.ExportResult
import net.jarvis.agent.tools.local.ExportSink
import java.io.FileNotFoundException

/**
 * Экспорт через Storage Access Framework: папку выбирает владелец один раз,
 * дальше агент сам создаёт в ней файлы. Без выбранной папки инструмент честно
 * просит разрешение, а не пишет в обход.
 */
class SafExportSink(
    context: Context,
    private val settings: SettingsStore,
) : ExportSink {

    private val appContext = context.applicationContext
    private var last: Uri? = null

    fun folder(): String? = settings.load().exportFolder

    override suspend fun write(name: String, bytes: ByteArray): ExportResult = withContext(Dispatchers.IO) {
        val folder = folder() ?: return@withContext ExportResult.NeedsPermission
        val resolver = appContext.contentResolver
        try {
            val tree = Uri.parse(folder)
            val parent = DocumentsContract.buildDocumentUriUsingTree(
                tree,
                DocumentsContract.getTreeDocumentId(tree),
            )
            val document = DocumentsContract.createDocument(resolver, parent, MIME, name)
                ?: return@withContext ExportResult.Failed("не удалось создать файл")
            val stream = resolver.openOutputStream(document)
                ?: return@withContext ExportResult.Failed("нет доступа на запись")
            stream.use { output ->
                output.write(bytes)
                output.flush()
            }
            last = document
            ExportResult.Written(name, bytes.size.toLong())
        } catch (e: SecurityException) {
            ExportResult.NeedsPermission
        } catch (e: FileNotFoundException) {
            ExportResult.Failed("папка экспорта недоступна")
        } catch (e: Exception) {
            ExportResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override suspend fun readLast(): ByteArray? = withContext(Dispatchers.IO) {
        val document = last ?: return@withContext null
        try {
            appContext.contentResolver.openInputStream(document)?.use { input -> input.readBytes() }
        } catch (e: Exception) {
            null
        }
    }

    private companion object {
        const val MIME = "application/zip"
    }
}
