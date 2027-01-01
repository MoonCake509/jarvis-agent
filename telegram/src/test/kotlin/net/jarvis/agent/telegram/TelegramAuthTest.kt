package net.jarvis.agent.telegram

import org.drinkless.tdlib.TdApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Блок 18, пункт 3: шаги входа и что на них отвечаем. */
class TelegramAuthTest {

    @Test
    fun stepsAreRecognized() {
        assertEquals(TelegramAuthStep.PHONE, TelegramAuth.stepOf(TdApi.AuthorizationStateWaitPhoneNumber()))
        assertEquals(TelegramAuthStep.CODE, TelegramAuth.stepOf(TdApi.AuthorizationStateWaitCode()))
        assertEquals(TelegramAuthStep.PASSWORD, TelegramAuth.stepOf(TdApi.AuthorizationStateWaitPassword()))
        assertEquals(TelegramAuthStep.READY, TelegramAuth.stepOf(TdApi.AuthorizationStateReady()))
        assertEquals(TelegramAuthStep.CLOSED, TelegramAuth.stepOf(TdApi.AuthorizationStateClosed()))
        assertEquals(TelegramAuthStep.LOGGING_OUT, TelegramAuth.stepOf(TdApi.AuthorizationStateLoggingOut()))
        assertEquals(TelegramAuthStep.NONE, TelegramAuth.stepOf(null))
    }

    @Test
    fun requestsMatchStep() {
        assertTrue(TelegramAuth.requestFor(TelegramAuthStep.PHONE, " +79991234567 ") is TdApi.SetAuthenticationPhoneNumber)
        assertTrue(TelegramAuth.requestFor(TelegramAuthStep.CODE, "12345") is TdApi.CheckAuthenticationCode)
        assertTrue(TelegramAuth.requestFor(TelegramAuthStep.PASSWORD, "pass") is TdApi.CheckAuthenticationPassword)
        assertNull(TelegramAuth.requestFor(TelegramAuthStep.READY, "x"))
    }

    @Test
    fun phoneIsTrimmed() {
        val request = TelegramAuth.requestFor(TelegramAuthStep.PHONE, "  +79991234567  ") as TdApi.SetAuthenticationPhoneNumber

        assertEquals("+79991234567", request.phoneNumber)
    }

    @Test
    fun passwordPromptShowsHint() {
        assertTrue(TelegramAuth.promptOf(TelegramAuthStep.PASSWORD, "кот").contains("кот"))
        assertFalse(TelegramAuth.promptOf(TelegramAuthStep.PASSWORD).contains("Подсказка"))
        assertTrue(TelegramAuth.promptOf(TelegramAuthStep.READY).contains("подключён"))
    }
}
