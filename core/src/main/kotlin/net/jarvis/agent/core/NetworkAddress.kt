package net.jarvis.agent.core

import java.net.URI

/** Чем закончилась проверка адреса сервера или умного дома. */
sealed class AddressVerdict {
    /** Адрес пустой: поле не заполнено. */
    object Empty : AddressVerdict()
    /** Адрес можно использовать. */
    object Ok : AddressVerdict()
    /** Адрес не подходит; message — что сказать владельцу. */
    data class Reject(val message: String) : AddressVerdict()
}

/**
 * Политика адресов (блок 17, ADR-091; блок 20, ADR-109): https:// можно всегда,
 * http:// — только к тем хостам, которым cleartext разрешает релизная
 * network_security_config (ADR-108): localhost, 127.0.0.1 и домашние имена
 * *.local, *.lan, *.home.arpa. Приватные IP (192.168…, 10…, 172.16…31…) и
 * короткие имена без точки платформа в релизной сборке блокирует, поэтому
 * настройки их по http:// не принимают: то, что не работает, не предлагается.
 * Совпадение списка доменов с XML проверяет AddressPolicyContractTest.
 */
object NetworkAddress {

    /**
     * Домены, которым релизная network_security_config разрешает cleartext.
     * Правило совпадает с платформенным: сам домен и его поддомены.
     */
    val CLEARTEXT_DOMAINS: List<String> =
        listOf("localhost", "127.0.0.1", "local", "lan", "home.arpa")

    const val NEED_HTTPS =
        "Нужен https://: по http:// Android пускает только к localhost, 127.0.0.1 " +
            "и домашним именам (*.local, *.lan, *.home.arpa)."

    const val PRIVATE_HTTP_BLOCKED =
        "Нужен https://: домашний адрес по http:// платформа Android блокирует. " +
            "Укажи https:// или домашнее имя — *.local, *.lan, *.home.arpa, localhost."

    fun check(raw: String): AddressVerdict {
        val text = raw.trim()
        if (text.isEmpty()) return AddressVerdict.Empty
        val uri = try {
            URI(text)
        } catch (e: Exception) {
            return AddressVerdict.Reject("Адрес не похож на ссылку. " + NEED_HTTPS)
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.trim()?.removeSurrounding("[", "]")?.lowercase().orEmpty()
        if (host.isEmpty()) {
            return AddressVerdict.Reject("В адресе нет имени сервера. " + NEED_HTTPS)
        }
        return when (scheme) {
            "https" -> AddressVerdict.Ok
            "http" -> when {
                cleartextAllowed(host) -> AddressVerdict.Ok
                isPrivateHost(host) -> AddressVerdict.Reject(PRIVATE_HTTP_BLOCKED)
                else -> AddressVerdict.Reject(NEED_HTTPS)
            }
            else -> AddressVerdict.Reject("Нужен адрес с https:// (или http:// к домашнему имени).")
        }
    }

    /** Пустой адрес не проверяем: поле можно очистить. */
    fun allowed(raw: String): Boolean = check(raw) !is AddressVerdict.Reject

    /**
     * Пропустит ли платформа cleartext к этому хосту: сам домен из
     * CLEARTEXT_DOMAINS или его поддомен — так же, как domain-config в XML.
     */
    fun cleartextAllowed(host: String): Boolean {
        val h = host.trim().lowercase()
        if (h.isEmpty()) return false
        return CLEARTEXT_DOMAINS.any { h == it || h.endsWith("." + it) }
    }

    /**
     * Приватный ли хост: localhost, домашние имена и диапазоны частных сетей.
     * Нужен только для понятного сообщения: такой адрес по http:// запрещён
     * платформой, а по https:// работает.
     */
    fun isPrivateHost(host: String): Boolean {
        val h = host.trim().lowercase().trimEnd('.')
        if (h.isEmpty()) return false
        if (h == "localhost" || h == "::1" || h == "0:0:0:0:0:0:0:1") return true
        if (h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa")) return true
        if (h.contains(':')) {
            // IPv6: link-local fe80::/10 и ULA fc00::/7.
            return h.startsWith("fe8") || h.startsWith("fe9") || h.startsWith("fea") ||
                h.startsWith("feb") || h.startsWith("fc") || h.startsWith("fd")
        }
        // Имя без точки — короткое имя домашней сети («homeassistant», «first»).
        if (!h.contains('.')) return true
        val parts = h.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        val a = octets[0]
        val b = octets[1]
        return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31) ||
            (a == 169 && b == 254) || (a == 100 && b in 64..127)
    }
}