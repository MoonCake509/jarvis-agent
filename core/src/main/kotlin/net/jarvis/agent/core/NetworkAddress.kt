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
 * Политика адресов (блок 17, ADR-084): https:// можно всегда, http:// —
 * только для приватной сети, localhost или домашнего имени. Android при
 * targetSdk 35 сам блокирует cleartext, поэтому network_security_config
 * разрешает его, а приложение пускает http:// только к домашним адресам
 * и честно отказывает остальным с сообщением «нужен https».
 */
object NetworkAddress {

    const val NEED_HTTPS =
        "Нужен https://: по http:// можно только в домашней сети (192.168…, 10…, 172.16…31…, localhost)."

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
            "http" -> if (isPrivateHost(host)) AddressVerdict.Ok else AddressVerdict.Reject(NEED_HTTPS)
            else -> AddressVerdict.Reject("Нужен адрес с https:// (или http:// в домашней сети).")
        }
    }

    /** Пустой адрес не проверяем: поле можно очистить. */
    fun allowed(raw: String): Boolean = check(raw) !is AddressVerdict.Reject

    /** Приватный ли хост: localhost, домашние имена и диапазоны частных сетей. */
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
