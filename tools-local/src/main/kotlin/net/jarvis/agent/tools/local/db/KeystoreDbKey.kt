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
 */
object KeystoreDbKey {

    const val ALIAS = "jarvis-db-key"
    private const val PREFS = "jarvis-db"
    private const val KEY_WRAPPED = "wrapped_db_key"

    fun loadOrCreate(context: Context): ByteArray {
        val app = context.applicationContext
        val key = keystoreKey()
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(KEY_WRAPPED, null)
        if (stored != null) {
            val raw = DbKeyEnvelope.unwrap(stored, key)
            if (raw != null && raw.size == DbKeyEnvelope.KEY_BYTES) return raw
        }
        val raw = DbKeyEnvelope.randomKey()
        prefs.edit().putString(KEY_WRAPPED, DbKeyEnvelope.wrap(raw, key)).apply()
        return raw
    }

    private fun keystoreKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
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
