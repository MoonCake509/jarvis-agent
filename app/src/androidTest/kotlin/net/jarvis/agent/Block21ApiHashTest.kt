package net.jarvis.agent

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.jarvis.agent.settings.SharedPreferencesSettingsStore
import net.jarvis.agent.settings.TelegramSecrets
import net.jarvis.agent.settings.telegramApiHashStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Блок 21 (M4): api_hash Telegram не хранится в SharedPreferences. Значение,
 * оставшееся от прежней версии, при первом чтении переносится в Keystore и из
 * настроек удаляется; сохранение настроек ключ обратно не возвращает.
 */
@RunWith(AndroidJUnit4::class)
class Block21ApiHashTest {

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun prefs() = context.getSharedPreferences("jarvis-settings", Context.MODE_PRIVATE)

    @Test
    fun apiHashMovesFromSettingsToKeystore() {
        val hash = "0123456789abcdef0123456789abcdef"
        prefs().edit().putString(LEGACY_KEY, hash).commit()
        val hashes = telegramApiHashStore(context)
        hashes.clear()
        try {
            val settings = SharedPreferencesSettingsStore(context)
            val secrets = TelegramSecrets(hashes, settings)

            assertEquals(hash, secrets.apiHash())
            assertNull("в настройках api_hash больше нет", prefs().getString(LEGACY_KEY, null))
            assertEquals(hash, hashes.token())

            // Сохранение настроек ключ обратно не возвращает.
            settings.save(settings.load().copy(telegramApiId = "12345"))
            assertFalse(prefs().contains(LEGACY_KEY))
            assertEquals("12345", settings.load().telegramApiId)
            assertEquals(hash, secrets.apiHash())
        } finally {
            prefs().edit().remove(LEGACY_KEY).commit()
            hashes.clear()
        }
    }

    @Test
    fun freshInstallKeepsApiHashOutOfSettings() {
        prefs().edit().remove(LEGACY_KEY).commit()
        val hashes = telegramApiHashStore(context)
        hashes.clear()
        val settings = SharedPreferencesSettingsStore(context)
        val secrets = TelegramSecrets(hashes, settings)
        val hash = "abcdef0123456789abcdef0123456789"
        try {
            secrets.saveApiHash(hash)

            assertEquals(hash, secrets.apiHash())
            assertFalse("api_hash не должен появляться в настройках", prefs().contains(LEGACY_KEY))
        } finally {
            hashes.clear()
        }
    }

    private companion object {
        const val LEGACY_KEY = "telegram_api_hash"
    }
}