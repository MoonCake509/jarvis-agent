package net.jarvis.agent.telegram

import android.content.Context
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File

/**
 * Сеанс TDLib в приложении: создаёт нативного клиента, следит за состоянием
 * авторизации и отдаёт транспорт для инструментов. База и файлы TDLib лежат
 * только в приватной папке приложения.
 */
class TdLibSession(context: Context, apiId: Int, apiHash: String) : TdTransport {

    private val appContext = context.applicationContext
    private val databaseDirectory = File(appContext.filesDir, "tdlib").absolutePath
    private val filesDirectory = File(appContext.filesDir, "tdlib-files").absolutePath

    @Volatile
    var step: TelegramAuthStep = TelegramAuthStep.NONE
        private set

    @Volatile
    var passwordHint: String = ""
        private set

    @Volatile
    var lastError: String = ""
        private set

    private val client: Client = Client.create(
        { update -> onUpdate(update) },
        { error -> lastError = "обновление: " + (error.message ?: "сбой TDLib") },
        { error -> lastError = "ответ: " + (error.message ?: "сбой TDLib") },
    )

    init {
        File(databaseDirectory).mkdirs()
        File(filesDirectory).mkdirs()
        send(TdLibRequests.parameters(apiId, apiHash, databaseDirectory, filesDirectory)) { result ->
            if (result is TdApi.Error) lastError = TdLibRequests.errorText(result)
        }
        send(TdLibRequests.authState()) { result ->
            if (result is TdApi.AuthorizationState) onState(result)
        }
    }

    override fun send(request: TdApi.Function<*>, onResult: (TdApi.Object) -> Unit) {
        client.send(
            request,
            { result -> onResult(result) },
            { error ->
                val failure = TdApi.Error()
                failure.code = 0
                failure.message = error.message ?: "сбой TDLib"
                onResult(failure)
            },
        )
    }

    /** Отправить то, что ждёт текущий шаг: номер, код или пароль. */
    fun submit(value: String) {
        val request = TelegramAuth.requestFor(step, value) ?: return
        send(request) { result ->
            lastError = if (result is TdApi.Error) TdLibRequests.errorText(result) else ""
        }
    }

    /** Отозвать сеанс: агент теряет доступ к аккаунту. */
    fun revoke() {
        send(TdLibRequests.logOut()) { result ->
            lastError = if (result is TdApi.Error) TdLibRequests.errorText(result) else ""
        }
    }

    /** Закрыть библиотеку: база и файлы освобождаются, сеанс на диске остаётся. */
    fun close() {
        send(TdLibRequests.close()) { }
        step = TelegramAuthStep.CLOSED
    }

    private fun onUpdate(update: TdApi.Object) {
        if (update is TdApi.UpdateAuthorizationState) onState(update.authorizationState)
    }

    private fun onState(state: TdApi.AuthorizationState?) {
        step = TelegramAuth.stepOf(state)
        passwordHint = (state as? TdApi.AuthorizationStateWaitPassword)?.passwordHint.orEmpty()
    }
}
