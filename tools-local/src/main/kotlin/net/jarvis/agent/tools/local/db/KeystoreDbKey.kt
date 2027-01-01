package net.jarvis.agent.tools.local.db

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Ключ локальной базы (блок 18): 32 случайных байта, зашифрованные ключом
 * AES-256-GCM из AndroidKeyStore (алиас jarvis-db-key). Сырой ключ в
 * SharedPreferences не хранится.
 *
 * Блок 19: ключ только читается либо создаётся явно. Молча создавать новый
 * ключ рядом с уже зашифрованным файлом нельзя — с чужим ключом SQLCipher не
 * откроет базу, а Room принял бы файл за повреждённый и создал пустую.
 */
object KeystoreDbKey {

    const val ALIAS = "jarvis-db-key"
    private const val PREFS = "jarvis-db"
    private const val KEY_WRAPPED = "wrapped_db_key"

    /**
     * Ключ из хранилища. null — обёртки нет, она не расшифровывается или
     * хранилище ещё недоступно (до разблокировки телефона).
     */
    fun load(context: Context): ByteArray? = try {
        val app = context.applicationContext
        val stored = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_WRAPPED, null)
        val key = existingKeystoreKey()
        val raw = if (stored == null || key == null) null else DbKeyEnvelope.unwrap(stored, key)
        raw?.takeIf { it.size == DbKeyEnvelope.KEY_BYTES }
    } catch (e: Exception) {
        null
    }

    /**
     * Новый ключ: обёртка перезаписывается и сразу пишется на диск. Вызывать
     * только когда файла базы нет или он не зашифрован.
     */
    fun create(context: Context): ByteArray {
        val app = context.applicationContext
        val raw = DbKeyEnvelope.randomKey()
        val wrapped = DbKeyEnvelope.wrap(raw, keystoreKey())
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        check(prefs.edit().putString(KEY_WRAPPED, wrapped).commit()) {
            "не удалось сохранить обёртку ключа базы"
        }
        return raw
    }

    private fun existingKeystoreKey(): SecretKey? = try {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey(ALIAS, null) as? SecretKey
    } catch (e: Exception) {
        null
    }

    private fun keystoreKey(): SecretKey {
        existingKeystoreKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }
}
