package net.jarvis.agent.bridge

import net.jarvis.agent.core.AddressVerdict
import net.jarvis.agent.core.NetworkAddress
import net.jarvis.agent.server.ServerEndpoint
import net.jarvis.agent.server.ServerSettings
import net.jarvis.agent.settings.SettingsStore
import net.jarvis.agent.settings.TokenStore

/**
 * Адрес сервера лежит в настройках приложения, токен — в Keystore под своим
 * ключом. Пока нет адреса или токена, эндпоинта нет: клиент честно отвечает
 * «сервер не настроен».
 */
class AppServerSettings(
    private val store: SettingsStore,
    private val tokens: TokenStore,
) : ServerSettings {

    override fun endpoint(): ServerEndpoint? {
        val baseUrl = store.load().serverBaseUrl?.trim().orEmpty()
        val token = tokens.token()?.trim().orEmpty()
        if (baseUrl.isEmpty() || token.isEmpty()) return null
        // Адрес, который платформа не пропустит, не используем даже из старых настроек (блок 20).
        if (NetworkAddress.check(baseUrl) is AddressVerdict.Reject) return null
        return ServerEndpoint(baseUrl = baseUrl, token = token)
    }
}
