package net.jarvis.agent.telegram

import org.drinkless.tdlib.TdApi

/** Шаг входа в Telegram: что сейчас спрашивает библиотека. */
enum class TelegramAuthStep { NONE, PHONE, CODE, PASSWORD, READY, CLOSED, LOGGING_OUT }

/** Состояние авторизации TDLib и что с ним делать на экране входа. */
object TelegramAuth {

    fun stepOf(state: TdApi.AuthorizationState?): TelegramAuthStep = when (state) {
        is TdApi.AuthorizationStateWaitPhoneNumber -> TelegramAuthStep.PHONE
        is TdApi.AuthorizationStateWaitCode -> TelegramAuthStep.CODE
        is TdApi.AuthorizationStateWaitPassword -> TelegramAuthStep.PASSWORD
        is TdApi.AuthorizationStateReady -> TelegramAuthStep.READY
        is TdApi.AuthorizationStateClosed -> TelegramAuthStep.CLOSED
        is TdApi.AuthorizationStateLoggingOut -> TelegramAuthStep.LOGGING_OUT
        else -> TelegramAuthStep.NONE
    }

    fun promptOf(step: TelegramAuthStep, passwordHint: String = ""): String = when (step) {
        TelegramAuthStep.PHONE -> "Введи номер телефона с кодом страны, например +79991234567."
        TelegramAuthStep.CODE -> "Введи код, который пришёл в Telegram."
        TelegramAuthStep.PASSWORD -> if (passwordHint.isBlank()) {
            "Введи пароль двухэтапной проверки."
        } else {
            "Введи пароль двухэтапной проверки. Подсказка: " + passwordHint
        }
        TelegramAuthStep.READY -> "Telegram подключён: команды telegram.* работают."
        TelegramAuthStep.CLOSED -> "Сеанс Telegram закрыт."
        TelegramAuthStep.LOGGING_OUT -> "Выходим из аккаунта Telegram…"
        TelegramAuthStep.NONE -> "Библиотека Telegram ещё не ответила."
    }

    /**
     * Что показать на экране входа: подсказка шага и последняя ошибка библиотеки.
     * Без ключей приложения библиотека не запускается — говорим об этом прямо.
     */
    fun statusOf(step: TelegramAuthStep, keysSaved: Boolean, error: String, passwordHint: String = ""): String {
        if (!keysSaved) return "Укажи api_id и api_hash: их выдаёт my.telegram.org."
        val prompt = promptOf(step, passwordHint)
        return if (error.isBlank()) prompt else error + " " + prompt
    }

    /** Что отправить на текущем шаге; null — шаг не ждёт ввода. */
    fun requestFor(step: TelegramAuthStep, value: String): TdApi.Function<*>? = when (step) {
        TelegramAuthStep.PHONE -> TdLibRequests.phone(value.trim())
        TelegramAuthStep.CODE -> TdLibRequests.code(value.trim())
        TelegramAuthStep.PASSWORD -> TdLibRequests.password(value)
        else -> null
    }
}
