package net.jarvis.agent.telegram

import android.content.Context
import net.jarvis.agent.core.JarvisLog
import net.jarvis.agent.settings.SettingsStore
import net.jarvis.agent.settings.TelegramSecrets

/**
 * Сеанс Telegram в приложении (блок 18, пункт 3). Библиотека TDLib запускается,
 * когда в настройках есть api_id и api_hash; пока сеанс не авторизован,
 * инструменты telegram.* отвечают «Telegram не подключён».
 *
 * Сеанс и база TDLib лежат только в приватной папке приложения, в APK ключей
 * нет: api_id — в настройках телефона, api_hash — в Keystore (блок 21, M4).
 */
class TelegramGateway(
    context: Context,
    private val settings: SettingsStore,
    private val secrets: TelegramSecrets,
) {

    private val appContext = context.applicationContext
    private val files = MediaStoreFileSource(appContext)
    private val offline = offlineTelegramClient(files)

    @Volatile
    private var session: TdLibSession? = null

    @Volatile
    private var active: TelegramClient = offline

    @Volatile
    private var failure: String = ""

    /** Клиент для инструментов: без ключей и сеанса — честный отказ. */
    fun client(): TelegramClient = active

    /** Ключи приложения: api_id из настроек, api_hash из Keystore. */
    fun keys(): Pair<String, String> {
        val saved = settings.load()
        return saved.telegramApiId.orEmpty() to secrets.apiHash()
    }

    /** Шаг входа: что сейчас спрашивает библиотека. */
    fun step(): TelegramAuthStep = session()?.step ?: TelegramAuthStep.NONE

    /** Текст для экрана входа: подсказка шага и последняя ошибка библиотеки. */
    fun status(): String {
        val (apiId, apiHash) = keys()
        val problem = TelegramKeys.problem(apiId, apiHash)
        if (problem != null) return problem
        val current = session() ?: return failure.ifBlank { "Библиотека Telegram не запустилась." }
        return TelegramAuth.statusOf(current.step, true, current.lastError, current.passwordHint)
    }

    /** Короткий статус для настроек: библиотеку не запускает. */
    fun summary(): String {
        val (apiId, apiHash) = keys()
        val problem = TelegramKeys.problem(apiId, apiHash)
        if (problem != null) return "Telegram не подключён. " + problem
        return when (session?.step) {
            TelegramAuthStep.READY -> "Telegram подключён: команды telegram.* работают."
            null -> "Ключи сохранены, сеанс не открыт: открой «Telegram: вход»."
            else -> "Telegram не подключён: войди на экране «Telegram: вход»."
        }
    }

    /** Отправить то, что ждёт текущий шаг: номер, код или пароль. */
    fun submit(value: String) {
        session()?.submit(value)
    }

    /** Отозвать сеанс: агент теряет доступ к аккаунту. */
    fun revoke() {
        session()?.revoke()
    }

    /**
     * Сохранить ключи приложения и перезапустить библиотеку.
     * Возвращает текст отказа или null, если ключи приняты.
     */
    @Synchronized
    fun saveKeys(apiId: String, apiHash: String): String? {
        val problem = TelegramKeys.problem(apiId, apiHash)
        if (problem != null) return problem
        settings.save(settings.load().copy(telegramApiId = apiId.trim()))
        secrets.saveApiHash(apiHash.trim())
        val previous = session
        session = null
        active = offline
        previous?.close()
        session()
        return null
    }

    /** Создать сеанс, если есть ключи; закрытый сеанс создаётся заново. */
    @Synchronized
    private fun session(): TdLibSession? {
        val existing = session
        if (existing != null && existing.step != TelegramAuthStep.CLOSED) return existing
        if (existing != null) {
            session = null
            active = offline
        }
        val saved = settings.load()
        val apiId = TelegramKeys.apiIdOrNull(saved.telegramApiId) ?: return null
        val apiHash = secrets.apiHash()
        if (apiHash.isEmpty()) return null
        return try {
            val created = TdLibSession(appContext, apiId, apiHash)
            session = created
            active = TdLibTelegramClient(created, { created.step == TelegramAuthStep.READY }, files)
            failure = ""
            created
        } catch (e: Throwable) {
            failure = "Библиотека Telegram не запустилась: " + (e.message ?: e.javaClass.simpleName)
            JarvisLog.i("telegram", failure)
            null
        }
    }
}
