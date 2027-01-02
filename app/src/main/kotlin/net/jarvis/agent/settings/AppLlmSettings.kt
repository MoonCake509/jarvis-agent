package net.jarvis.agent.settings

import net.jarvis.agent.core.AddressVerdict
import net.jarvis.agent.core.NetworkAddress
import net.jarvis.agent.llm.LlmProvider
import net.jarvis.agent.llm.LlmSettings

/**
 * Настройки шлюза на телефоне: адрес и модель лежат в настройках приложения,
 * токен — в Keystore. В коде нет ни адреса, ни модели, ни токена.
 */
class AppLlmSettings(
    private val store: SettingsStore,
    private val tokens: TokenStore,
) : LlmSettings {

    override fun active(): LlmProvider? {
        val saved = store.load()
        val entry = saved.llmProviders.firstOrNull { it.name == saved.llmProvider }
            ?: saved.llmProviders.firstOrNull()
            ?: return null
        return provider(entry, saved)
    }

    override fun providers(): List<LlmProvider> {
        val saved = store.load()
        return saved.llmProviders.mapNotNull { entry -> provider(entry, saved) }
    }

    override fun select(name: String): Boolean {
        val saved = store.load()
        if (saved.llmProviders.none { it.name == name }) return false
        store.save(saved.copy(llmProvider = name))
        return true
    }

    override fun add(provider: LlmProvider) {
        val saved = store.load()
        val entry = LlmProviderEntry(provider.name, provider.baseUrl, provider.model)
        val updated = saved.llmProviders.filterNot { it.name == provider.name } + entry
        store.save(saved.copy(llmProviders = updated, llmProvider = provider.name))
        if (provider.token.isNotBlank()) tokens.save(provider.token)
    }

    /** Адрес, который платформа не пропустит, не используем даже из старых настроек (блок 20). */
    private fun provider(entry: LlmProviderEntry, saved: AppSettings): LlmProvider? {
        if (NetworkAddress.check(entry.baseUrl) is AddressVerdict.Reject) return null
        return LlmProvider(
            name = entry.name,
            baseUrl = entry.baseUrl,
            model = entry.model,
            token = tokens.token().orEmpty(),
            timeoutMillis = saved.llmTimeoutMillis,
        )
    }
}
