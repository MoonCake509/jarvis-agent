package net.jarvis.agent.tools.local.db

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
}
