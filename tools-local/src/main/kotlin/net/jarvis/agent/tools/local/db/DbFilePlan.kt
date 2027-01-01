package net.jarvis.agent.tools.local.db

import java.io.File

/**
 * Что делать с файлом базы при открытии (блок 18). Решение чистое: по наличию
 * файла и его первым байтам. Незашифрованная база — с заголовком SQLite;
 * зашифрованная SQLCipher начинается со случайных байт.
 */
enum class DbOpenPlan { CREATE_ENCRYPTED, OPEN_ENCRYPTED, MIGRATE_PLAINTEXT }

object DbFilePlan {

    val SQLITE_MAGIC: ByteArray = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    fun isPlaintextHeader(header: ByteArray): Boolean =
        header.size >= SQLITE_MAGIC.size &&
            header.copyOfRange(0, SQLITE_MAGIC.size).contentEquals(SQLITE_MAGIC)

    fun plan(exists: Boolean, header: ByteArray?): DbOpenPlan = when {
        !exists -> DbOpenPlan.CREATE_ENCRYPTED
        header != null && isPlaintextHeader(header) -> DbOpenPlan.MIGRATE_PLAINTEXT
        else -> DbOpenPlan.OPEN_ENCRYPTED
    }

    /** Первые байты файла; null — файла нет или он пуст. */
    fun headerOf(bytes: ByteArray?): ByteArray? = bytes?.takeIf { it.size >= SQLITE_MAGIC.size }

    /** Первые байты файла базы; null — файла нет, он пуст или не читается. */
    fun headerOf(file: File): ByteArray? {
        if (!file.exists() || file.length() == 0L) return null
        return runCatching {
            file.inputStream().use { stream ->
                val buffer = ByteArray(SQLITE_MAGIC.size)
                val read = stream.read(buffer)
                if (read <= 0) null else buffer.copyOf(read)
            }
        }.getOrNull()
    }

    /**
     * Файл существует и не начинается с заголовка SQLite — значит, он зашифрован
     * SQLCipher. Открывать его без ключа нельзя (блок 19): Android считает такой
     * файл повреждённым и создаёт пустую базу, данные теряются.
     */
    fun isEncryptedFile(file: File): Boolean {
        if (!file.exists() || file.length() == 0L) return false
        val header = headerOf(file) ?: return false
        return !isPlaintextHeader(header)
    }
}
