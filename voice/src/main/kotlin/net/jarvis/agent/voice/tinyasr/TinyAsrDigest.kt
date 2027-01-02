package net.jarvis.agent.voice.tinyasr

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * SHA-256 файлов модели (блок 21, M3). Чистые функции без Android — проверяются
 * JVM-тестами.
 *
 * Ожидаемый хэш берётся из релиза модели: архив `.gz` сверяется с идентификатором
 * LFS (SHA-256 содержимого) из листинга HuggingFace, а хэш распакованного файла
 * записывается при скачивании и сверяется при каждой загрузке модели.
 */
object TinyAsrDigest {

    const val ALGORITHM = "SHA-256"

    private const val BUFFER_BYTES = 64 * 1024
    private val HEX = "0123456789abcdef".toCharArray()

    /** Хэш в шестнадцатеричном виде, строчными буквами. */
    fun hex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            out.append(HEX[value ushr 4])
            out.append(HEX[value and 0x0F])
        }
        return out.toString()
    }

    fun sha256Hex(bytes: ByteArray): String = hex(MessageDigest.getInstance(ALGORITHM).digest(bytes))

    /** Совпадает ли хэш с ожидаемым: регистр и пробелы не важны. */
    fun matches(actual: String, expected: String): Boolean =
        actual.trim().equals(expected.trim(), ignoreCase = true)

    /** Проверка содержимого: false — файл подменён или повреждён. */
    fun verify(bytes: ByteArray, expected: String): Boolean = matches(sha256Hex(bytes), expected)

    /** Хэш файла; null — файл не читается. */
    fun sha256Hex(file: File): String? = try {
        file.inputStream().use { stream -> hex(digest(stream)) }
    } catch (e: Exception) {
        null
    }

    /** Файл совпадает с ожидаемым хэшем; файл при этом не удаляется. */
    fun verifyFile(file: File, expected: String): Boolean {
        val actual = sha256Hex(file) ?: return false
        return matches(actual, expected)
    }

    fun digest(stream: InputStream): ByteArray {
        val digest = MessageDigest.getInstance(ALGORITHM)
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest()
    }
}