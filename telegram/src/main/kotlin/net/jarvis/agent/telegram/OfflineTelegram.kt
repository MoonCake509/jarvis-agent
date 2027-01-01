package net.jarvis.agent.telegram

import org.drinkless.tdlib.TdApi

/**
 * Транспорт без библиотеки: сеанса нет, запросы никуда не уходят, ответ —
 * ошибка авторизации. Нужен офлайн-клиенту, который до библиотеки не
 * обращается (блок 18, пункт 3).
 */
object OfflineTdTransport : TdTransport {

    override fun send(request: TdApi.Function<*>, onResult: (TdApi.Object) -> Unit) {
        val error = TdApi.Error()
        error.code = 401
        error.message = "сеанс не авторизован"
        onResult(error)
    }
}

/**
 * Клиент без сеанса: инструменты отвечают «Telegram не подключён» и ничего не
 * выдумывают. Библиотека при этом не запускается.
 */
fun offlineTelegramClient(files: TelegramFileSource): TelegramClient =
    TdLibTelegramClient(OfflineTdTransport, { false }, files)
