package net.jarvis.agent.tools.local

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Шифр файла экспорта: AES-256-GCM со случайным nonce на файл (как серверные копии v2). */
interface ExportCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(sealed: ByteArray): ByteArray?
}

/**
 * Контейнер зашифрованного экспорта: «JRVX» + версия + nonce + шифртекст с тегом.
 * Открытый ZIP такого заголовка не имеет; старые незашифрованные экспорты
 * определяются по сигнатуре ZIP и зашифрованными не считаются.
 */
object ExportEnvelope {

    val MAGIC: ByteArray = byteArrayOf(0x4A, 0x52, 0x56, 0x58) // JRVX
    const val VERSION = 2
    const val NONCE_BYTES = 12
    private const val TAG_BITS = 128

    fun isSealed(bytes: ByteArray): Boolean =
        bytes.size > MAGIC.size + 1 + NONCE_BYTES && MAGIC.indices.all { bytes[it] == MAGIC[it] }

    fun isPlainZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()

    fun seal(plain: ByteArray, key: ByteArray): ByteArray {
        val nonce = ByteArray(NONCE_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.copyOf(), "AES"), GCMParameterSpec(TAG_BITS, nonce))
        val sealed = cipher.doFinal(plain)
        val out = ByteArray(MAGIC.size + 1 + nonce.size + sealed.size)
        System.arraycopy(MAGIC, 0, out, 0, MAGIC.size)
        out[MAGIC.size] = VERSION.toByte()
        System.arraycopy(nonce, 0, out, MAGIC.size + 1, nonce.size)
        System.arraycopy(sealed, 0, out, MAGIC.size + 1 + nonce.size, sealed.size)
        return out
    }

    /** null — не наш контейнер, подмена, обрезка или неверный ключ. */
    fun open(sealed: ByteArray, key: ByteArray): ByteArray? {
        if (!isSealed(sealed)) return null
        if (sealed[MAGIC.size].toInt() and 0xFF != VERSION) return null
        return try {
            val nonce = sealed.copyOfRange(MAGIC.size + 1, MAGIC.size + 1 + NONCE_BYTES)
            val body = sealed.copyOfRange(MAGIC.size + 1 + NONCE_BYTES, sealed.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key.copyOf(), "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.doFinal(body)
        } catch (e: Exception) {
            null
        }
    }
}

/** Шифр экспорта на сыром 32-байтном ключе (ключ базы из Keystore). */
class AesGcmExportCipher(key: ByteArray) : ExportCipher {

    private val secret = key.copyOf()

    override fun encrypt(plain: ByteArray): ByteArray = ExportEnvelope.seal(plain, secret)

    override fun decrypt(sealed: ByteArray): ByteArray? = ExportEnvelope.open(sealed, secret)
}

/**
 * Приёмник экспорта с шифрованием (блок 18): наружу пишется только контейнер
 * AES-256-GCM (.jrvx), проверка читает и расшифровывает последний файл. Если
 * шифрование не удалось, файл не пишется — открытая выгрузка молча не создаётся.
 */
class EncryptingExportSink(
    private val inner: ExportSink,
    private val cipher: ExportCipher,
) : ExportSink {

    override suspend fun write(name: String, bytes: ByteArray): ExportResult {
        val sealed = runCatching { cipher.encrypt(bytes) }.getOrNull()
            ?: return ExportResult.Failed("не удалось зашифровать выгрузку")
        val sealedName = name.removeSuffix(".zip") + ".jrvx"
        return inner.write(sealedName, sealed)
    }

    override suspend fun readLast(): ByteArray? {
        val sealed = inner.readLast() ?: return null
        if (!ExportEnvelope.isSealed(sealed)) return null
        return cipher.decrypt(sealed)
    }
}
