package net.jarvis.agent

import net.jarvis.agent.settings.AppSettings
import net.jarvis.agent.settings.InMemoryTokenStore
import net.jarvis.agent.settings.LegacyApiHashSource
import net.jarvis.agent.settings.TelegramSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Блок 21 (M4): api_hash Telegram лежит в Keystore, а не в настройках. Значение
 * прежней версии переносится в Keystore при первом чтении и из настроек уходит.
 */
class TelegramSecretsTest {

    private class FakeLegacy(private var value: String?) : LegacyApiHashSource {
        var forgotten = false

        override fun legacyApiHash(): String? = value

        override fun forgetLegacyApiHash() {
            value = null
            forgotten = true
        }
    }

    @Test
    fun apiHashIsReadFromKeystore() {
        val tokens = InMemoryTokenStore("secret")
        val legacy = FakeLegacy("из настроек")

        assertEquals("secret", TelegramSecrets(tokens, legacy).apiHash())
        // Значение из Keystore главное: «из настроек» в ответ не попало. Остаток
        // прежней версии из настроек при этом убран — секрет не остаётся в открытом виде.
        assertEquals("secret", tokens.token())
        assertTrue(legacy.forgotten)
        assertNull(legacy.legacyApiHash())
    }

    @Test
    fun legacyValueMovesToKeystoreAndLeavesSettings() {
        val tokens = InMemoryTokenStore()
        val legacy = FakeLegacy(" из настроек ")
        val secrets = TelegramSecrets(tokens, legacy)

        assertEquals("из настроек", secrets.apiHash())
        assertEquals("из настроек", tokens.token())
        assertTrue(legacy.forgotten)
        assertNull(legacy.legacyApiHash())
        // Повторное чтение берёт значение уже из Keystore.
        assertEquals("из настроек", secrets.apiHash())
    }

    @Test
    fun missingApiHashIsEmpty() {
        val secrets = TelegramSecrets(InMemoryTokenStore(), FakeLegacy(null))

        assertEquals("", secrets.apiHash())
    }

    @Test
    fun saveApiHashReplacesValueAndForgetsLegacy() {
        val tokens = InMemoryTokenStore("старое")
        val legacy = FakeLegacy("из настроек")
        val secrets = TelegramSecrets(tokens, legacy)

        secrets.saveApiHash(" новое ")

        assertEquals("новое", tokens.token())
        assertTrue(legacy.forgotten)
    }

    @Test
    fun blankApiHashKeepsSavedOne() {
        val tokens = InMemoryTokenStore("старое")
        val secrets = TelegramSecrets(tokens, FakeLegacy(null))

        secrets.saveApiHash("   ")

        assertEquals("старое", tokens.token())
    }

    @Test
    fun clearRemovesApiHash() {
        val tokens = InMemoryTokenStore("secret")

        TelegramSecrets(tokens).clearApiHash()

        assertNull(tokens.token())
    }

    /** В настройках api_hash больше нет: модель настроек такого поля не содержит. */
    @Test
    fun settingsModelHasNoApiHashField() {
        val fields = AppSettings::class.java.declaredFields.map { it.name }

        assertTrue(fields.none { it.contains("apiHash", ignoreCase = true) })
        assertTrue(fields.any { it == "telegramApiId" })
    }
}