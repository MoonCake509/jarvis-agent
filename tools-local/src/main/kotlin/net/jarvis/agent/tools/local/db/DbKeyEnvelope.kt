package net.jarvis.agent.tools.local.db

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Обёртка сырого ключа базы (32 байта) ключом AES-GCM: в хранилище лежит
 * только зашифрованный ключ, сам ключ шифрования — в AndroidKeyStore.
 * Чистый кодек без Android: тестируется на JVM.
 */
object DbKeyEnvelope {

    const val KEY_BYTES = 32
    private const val TAG_BITS = 128

    fun randomKey(): ByteArray = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }

    fun wrap(raw: ByteArray, key: SecretKey): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val sealed = cipher.doFinal(raw)
        val blob = ByteArray(1 + iv.size + sealed.size)
        blob[0] = iv.size.toByte()
        System.arraycopy(iv, 0, blob, 1, iv.size)
        System.arraycopy(sealed, 0, blob, 1 + iv.size, sealed.size)
        return Base64.getEncoder().encodeToString(blob)
    }

    /** null — обёртка повреждена, подменена или ключ не тот. */
    fun unwrap(blob: String, key: SecretKey): ByteArray? = try {
        val bytes = Base64.getDecoder().decode(blob)
        val ivLength = bytes[0].toInt() and 0xFF
        val iv = bytes.copyOfRange(1, 1 + ivLength)
        val sealed = bytes.copyOfRange(1 + ivLength, bytes.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.doFinal(sealed)
    } catch (e: Exception) {
        null
    }
}
