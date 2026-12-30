package net.jarvis.agent.server

/** Почему сервер не ответил. Каждый случай — честный ответ владельцу, без выдумывания. */
sealed class ServerFailure {

    object NotConfigured : ServerFailure()
    object Unauthorized : ServerFailure()
    object Timeout : ServerFailure()
    data class Network(val reason: String) : ServerFailure()
    data class Http(val code: Int, val errorCode: String, val reason: String) : ServerFailure()
    data class BadResponse(val reason: String) : ServerFailure()

    fun message(): String = when (this) {
        NotConfigured -> "Сервер не настроен. Укажи адрес и токен в настройках."
        Unauthorized -> "Сервер не принял токен. Проверь токен в настройках."
        Timeout -> "Сервер не ответил вовремя. Попробуй ещё раз."
        is Network -> "Сервер недоступен: нет связи."
        is Http -> reason.ifBlank { "Сервер ответил кодом " + code + "." }
        is BadResponse -> "Сервер ответил не так, как я ждал. Ничего не делаю."
    }

    /** Короткий код для журнала и для data в ToolResult. */
    fun code(): String = when (this) {
        NotConfigured -> "not_configured"
        Unauthorized -> "unauthorized"
        Timeout -> "timeout"
        is Network -> "network"
        is Http -> errorCode
        is BadResponse -> "bad_response"
    }
}

sealed class ServerResult<out T> {

    data class Ok<T>(val value: T) : ServerResult<T>()
    data class Failed(val failure: ServerFailure) : ServerResult<Nothing>()

    val ok: Boolean get() = this is Ok

    fun valueOrNull(): T? = (this as? Ok)?.value

    fun failureOrNull(): ServerFailure? = (this as? Failed)?.failure
}