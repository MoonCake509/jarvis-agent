package net.jarvis.agent.bridge

import net.jarvis.agent.core.AddressVerdict
import net.jarvis.agent.core.NetworkAddress
import net.jarvis.agent.settings.SettingsStore
import net.jarvis.agent.settings.TokenStore
import net.jarvis.agent.tools.home.HomeSettings
import net.jarvis.agent.tools.home.HomeTransport
import net.jarvis.agent.tools.home.HomeTransportResult
import net.jarvis.agent.tools.home.HttpHomeTransport

/** Адрес Home Assistant — в настройках, токен — в Keystore под своим ключом. */
class AppHomeSettings(
    private val settings: SettingsStore,
    private val tokens: TokenStore,
) : HomeSettings {

    override fun baseUrl(): String? = settings.load().homeBaseUrl?.trim()?.takeIf { it.isNotEmpty() }

    override fun token(): String? = tokens.token()?.trim()?.takeIf { it.isNotEmpty() }
}

/**
 * Транспорт умного дома, который читает адрес и токен при каждом вызове:
 * настройки меняются на лету, а пересобирать реестр не нужно. Без настроек
 * хаб сам отвечает «Умный дом не настроен», сюда запрос просто не доходит.
 */
class AppHomeTransport(
    private val settings: HomeSettings,
    private val timeoutMillis: Long = HttpHomeTransport.DEFAULT_TIMEOUT_MILLIS,
) : HomeTransport {

    override suspend fun get(path: String): HomeTransportResult {
        val transport = current() ?: return HomeTransportResult.Network("not_configured")
        return transport.get(path)
    }

    override suspend fun post(path: String, body: String): HomeTransportResult {
        val transport = current() ?: return HomeTransportResult.Network("not_configured")
        return transport.post(path, body)
    }

    private fun current(): HttpHomeTransport? {
        val url = settings.baseUrl()?.trim().orEmpty()
        val token = settings.token()?.trim().orEmpty()
        if (url.isEmpty() || token.isEmpty()) return null
        // Адрес, который платформа не пропустит, не используем даже из старых настроек (блок 20).
        if (NetworkAddress.check(url) is AddressVerdict.Reject) return null
        return HttpHomeTransport(url, token, timeoutMillis)
    }
}
