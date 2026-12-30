package net.jarvis.agent.llm

/** Роль сообщения в диалоге со шлюзом. */
enum class ChatRole { SYSTEM, USER, ASSISTANT }

data class ChatMessage(val role: ChatRole, val content: String)

/**
 * Провайдер шлюза: имя, адрес OpenAI-совместимого API, модель и токен.
 * Токен в лог не пишется: в журнал уходит только факт вызова и ошибка.
 */
data class LlmProvider(
    val name: String,
    val baseUrl: String,
    val model: String,
    val token: String,
    val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
) {

    fun endpoint(): String = baseUrl.trimEnd('/') + "/chat/completions"

    fun usable(): Boolean = baseUrl.isNotBlank() && token.isNotBlank() && model.isNotBlank()

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 15_000L
    }
}

/**
 * Настройки LLM: активный провайдер, список провайдеров и переключение.
 * Реализует приложение: адрес и модель — в настройках, токен — в Keystore.
 */
interface LlmSettings {
    fun active(): LlmProvider?
    fun providers(): List<LlmProvider>
    fun select(name: String): Boolean
    fun add(provider: LlmProvider)
}

class InMemoryLlmSettings(private var current: LlmProvider? = null) : LlmSettings {

    private val all = LinkedHashMap<String, LlmProvider>()

    init {
        val provider = current
        if (provider != null) all[provider.name] = provider
    }

    override fun active(): LlmProvider? = current

    override fun providers(): List<LlmProvider> = all.values.toList()

    override fun select(name: String): Boolean {
        val found = all[name] ?: return false
        current = found
        return true
    }

    override fun add(provider: LlmProvider) {
        all[provider.name] = provider
        if (current == null) current = provider
    }
}

/** Почему шлюз не ответил. */
sealed class LlmFailure {
    object NotConfigured : LlmFailure()
    object Timeout : LlmFailure()
    data class Network(val reason: String) : LlmFailure()
    data class Http(val code: Int, val reason: String) : LlmFailure()
    data class BadResponse(val reason: String) : LlmFailure()
    object EmptyAnswer : LlmFailure()
    object ForeignText : LlmFailure()

    /** Честный ответ владельцу: без выдумывания. */
    fun message(): String = when (this) {
        NotConfigured -> "LLM-шлюз не настроен. Укажи адрес, модель и токен в настройках."
        Timeout -> "Не смог связаться с моделью: она не ответила вовремя."
        is Network -> "Не смог связаться с моделью: нет связи со шлюзом."
        is Http -> if (code == 401) {
            "Модель отказалась отвечать: код 401. Проверь токен шлюза в настройках."
        } else {
            "Модель отказалась отвечать: код " + code + "."
        }
        is BadResponse -> "Модель ответила не так, как я ждал. Ничего не делаю."
        EmptyAnswer -> "Модель ответила пустотой. Спроси ещё раз."
        ForeignText -> "Этот текст нельзя отдавать модели."
    }
}

data class LlmAnswer(val text: String, val model: String)

sealed class LlmResult {
    data class Ok(val answer: LlmAnswer) : LlmResult()
    data class Failed(val failure: LlmFailure) : LlmResult()

    val ok: Boolean get() = this is Ok
}

/**
 * Клиент шлюза: один запрос chat(messages) с тайм-аутом.
 * model = null — модель активного провайдера, иначе разовый переход
 * на другую модель того же шлюза.
 */
interface LlmClient {
    fun chat(messages: List<ChatMessage>, model: String? = null): LlmResult
}

/** Куда уходят факты о вызовах: без токена и без текстов запросов. */
interface LlmLogSink {
    fun event(message: String)
}

object NoopLlmLogSink : LlmLogSink {
    override fun event(message: String) = Unit
}

class CollectingLlmLogSink : LlmLogSink {

    private val lines = mutableListOf<String>()

    override fun event(message: String) {
        synchronized(lines) { lines += message }
    }

    fun lines(): List<String> = synchronized(lines) { lines.toList() }

    fun clear() = synchronized(lines) { lines.clear() }
}

object LlmLog {

    @Volatile
    var sink: LlmLogSink = NoopLlmLogSink

    fun event(message: String) = sink.event(message)
}
