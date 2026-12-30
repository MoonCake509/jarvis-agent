package net.jarvis.agent.bridge

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jarvis.agent.tools.server.StatementSource
import java.nio.charset.Charset

/**
 * CSV-выписка, которую владелец выбрал в настройках: читаем через Storage
 * Access Framework. Без выбранного файла — null, и инструмент честно просит
 * выбрать выписку.
 */
class SafStatementSource(
    context: Context,
    private val uri: () -> String?,
) : StatementSource {

    private val resolver = context.applicationContext.contentResolver

    override suspend fun read(): String? = withContext(Dispatchers.IO) {
        val raw = uri() ?: return@withContext null
        try {
            val bytes = resolver.openInputStream(Uri.parse(raw))?.use { input -> input.readBytes() }
                ?: return@withContext null
            decode(bytes)
        } catch (e: Exception) {
            null
        }
    }

    /** UTF-8, а если банк отдал windows-1251 — по нему. */
    private fun decode(bytes: ByteArray): String {
        val utf8 = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
        if (!utf8.contains('\uFFFD')) return utf8
        return String(bytes, Charset.forName("windows-1251")).removePrefix("\uFEFF")
    }
}
