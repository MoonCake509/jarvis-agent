package net.jarvis.agent.telegram

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Блок 18, пункт 3: ключи приложения Telegram и подсказки экрана входа. */
class TelegramKeysTest {

    private val hash = "0123456789abcdef0123456789abcdef"

    @Test
    fun validKeysAreAccepted() {
        assertNull(TelegramKeys.problem("123456", hash))
        assertEquals(123456, TelegramKeys.apiIdOrNull(" 123456 "))
    }

    @Test
    fun emptyKeysAreRejected() {
        assertNotNull(TelegramKeys.problem("", hash))
        assertNotNull(TelegramKeys.problem("123456", "   "))
    }

    @Test
    fun apiIdMustBePositiveNumber() {
        assertNotNull(TelegramKeys.problem("abc", hash))
        assertNotNull(TelegramKeys.problem("0", hash))
        assertNull(TelegramKeys.apiIdOrNull("0"))
        assertNull(TelegramKeys.apiIdOrNull(null))
    }

    @Test
    fun apiHashMustBeThirtyTwoHexDigits() {
        assertNotNull(TelegramKeys.problem("123456", "короткий"))
        assertNotNull(TelegramKeys.problem("123456", hash.replace("a", "z")))
    }

    @Test
    fun statusWithoutKeysAsksForThem() {
        assertEquals(
            "Укажи api_id и api_hash: их выдаёт my.telegram.org.",
            TelegramAuth.statusOf(TelegramAuthStep.NONE, false, ""),
        )
    }

    @Test
    fun statusShowsStepAndError() {
        val status = TelegramAuth.statusOf(
            TelegramAuthStep.PHONE,
            true,
            "Telegram: PHONE_NUMBER_INVALID (код 400)",
        )

        assertTrue(status.contains("PHONE_NUMBER_INVALID"))
        assertTrue(status.contains("номер телефона"))
    }
}
