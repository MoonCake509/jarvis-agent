package net.jarvis.agent.settings

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Токен шлюза LLM. В открытом виде не хранится: на телефоне — шифрование
 * AndroidKeyStore (AES/GCM) поверх SharedPreferences, в тестах — память.
 * В лог и в настройки токен не попадает.
 */
interface TokenStore {
    fun token(): String?

    fun save(token: String)

    fun clear()
}

class InMemoryTokenStore(private var current: String? = null) : TokenStore {

    override fun token(): String? = current

    override fun save(token: String) {
        current = token
    }

    override fun clear() {
        current = null
    }
}

/**
 * Хранилище токена в Keystore. Имя настроек, ключ и alias передаются, чтобы
 * у шлюза LLM, сервера Jarvis и умного дома были разные ключи шифрования.
 */
class KeystoreTokenStore(
    context: Context,
    private val name: String = NAME,
    private val keyToken: String = KEY_TOKEN,
    private val alias: String = ALIAS,
) : TokenStore {

    private val prefs = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    override fun token(): String? {
        val blob = prefs.getString(keyToken, null) ?: return null
        val parts = blob.split(':')
        if (parts.size != 2) return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, Base64.decode(parts[0], Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    override fun save(token: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val body = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val blob = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(body, Base64.NO_WRAP)
        prefs.edit().putString(keyToken, blob).apply()
    }

    override fun clear() {
        prefs.edit().remove(keyToken).apply()
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = store.getEntry(alias, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val NAME = "jarvis-secrets"
        const val KEY_TOKEN = "llm_token"
        const val ALIAS = "jarvis-llm-token"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val KEY_BITS = 256
    }
}

/** Токен сервера Jarvis: отдельный ключ Keystore, чтобы токены не путались. */
fun serverTokenStore(context: Context): TokenStore =
    KeystoreTokenStore(context, "jarvis-secrets", "server_token", "jarvis-server-token")

/** Токен Home Assistant: отдельный ключ Keystore. */
fun homeTokenStore(context: Context): TokenStore =
    KeystoreTokenStore(context, "jarvis-secrets", "home_token", "jarvis-home-token")
