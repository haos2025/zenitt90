package com.platinum.ott.core.proxy

import java.net.InetSocketAddress
import java.net.Proxy

enum class ProxyKind { HTTP, SOCKS }

/**
 * Один прокси: публичный из списка или собственный ([own]).
 *
 * SOCKS5 идёт как SOCKS (имя хоста разрешает сам прокси, то есть DNS-запрос делается уже в России). SOCKS4 не
 * поддерживается: он не умеет передавать имя хоста.
 *
 * [rttMs] — время ответа проверочного запроса (с TLS-рукопожатием), [kbps] — скорость (0 = ещё не мерили).
 * [login]/[password] бывают только у собственного HTTP-прокси; в [toString] их нет, в логи они не попадают.
 */
data class ProxyNode(
    val kind: ProxyKind,
    val host: String,
    val port: Int,
    val rttMs: Long = 0L,
    val kbps: Int = 0,
    val login: String? = null,
    val password: String? = null,
    val own: Boolean = false,
) {
    val key: String get() = (if (own) "OWN|" else "") + "${kind.name}|$host|$port"

    val hasCredentials: Boolean get() = !login.isNullOrEmpty()

    fun toJavaProxy(): Proxy = Proxy(
        if (kind == ProxyKind.HTTP) Proxy.Type.HTTP else Proxy.Type.SOCKS,
        InetSocketAddress.createUnresolved(host, port),
    )

    /** Адрес для экрана: пароль скрыт. */
    override fun toString(): String {
        val auth = if (hasCredentials) "$login:***@" else ""
        return "${kind.name.lowercase()}://$auth$host:$port"
    }
}

/** Результат разбора строки собственного прокси: либо [node], либо понятная причина [error]. */
class OwnProxyParse(val node: ProxyNode?, val error: String?)

/**
 * Разбор собственного прокси, как его вводит пользователь:
 * `host:port`, `http://host:port`, `http://логин:пароль@host:port`, `socks5://host:port`.
 * Хост может быть именем или адресом (в том числе из локальной сети: своё устройство в доме тоже годится).
 * SOCKS5 с логином не поддерживается: платформа Java не умеет передавать пароль SOCKS отдельно для каждого прокси.
 */
object OwnProxyParser {
    private val LINE = Regex(
        """^(?:(http|socks5)://)?(?:([^:@/\s]+):([^@/\s]*)@)?([A-Za-z0-9.\-]+):(\d{1,5})/?$""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(raw: String): OwnProxyParse {
        val text = raw.trim()
        if (text.isEmpty()) return OwnProxyParse(null, "Введите адрес прокси")
        val m = LINE.matchEntire(text)
            ?: return OwnProxyParse(null, "Формат: адрес:порт или http://логин:пароль@адрес:порт")
        val kind = if (m.groupValues[1].lowercase() == "socks5") ProxyKind.SOCKS else ProxyKind.HTTP
        val login = m.groupValues[2].ifEmpty { null }
        val password = if (login == null) null else m.groupValues[3]
        val host = m.groupValues[4]
        val port = m.groupValues[5].toIntOrNull()
        if (port == null || port !in 1..65535) return OwnProxyParse(null, "Порт должен быть от 1 до 65535")
        if (kind == ProxyKind.SOCKS && login != null) {
            return OwnProxyParse(null, "SOCKS5 с логином не поддерживается: используйте HTTP-прокси с логином")
        }
        return OwnProxyParse(
            ProxyNode(kind, host, port, login = login, password = password, own = true),
            null,
        )
    }
}

/**
 * Разбор строк публичных списков: `socks5://1.2.3.4:1080`, `http://...`, просто `1.2.3.4:8080` (HTTP).
 * Пропускаются: `https://` (OkHttp не умеет TLS до самого прокси) и `socks4://` (см. [ProxyNode]).
 */
object ProxyListParser {
    private val LINE = Regex(
        """^(?:(https?|socks4|socks5)://)?(\d{1,3}(?:\.\d{1,3}){3}):(\d{1,5})$""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(lines: Sequence<String>): List<ProxyNode> = lines.mapNotNull { parseLine(it.trim()) }.toList()

    fun parseLine(line: String): ProxyNode? {
        val m = LINE.matchEntire(line) ?: return null
        val scheme = m.groupValues[1].lowercase()
        val host = m.groupValues[2]
        val port = m.groupValues[3].toIntOrNull() ?: return null
        if (port !in 1..65535) return null
        val octets = host.split('.').map { it.toInt() }
        if (octets.any { it > 255 }) return null
        // Адреса, через которые заведомо нельзя выйти в мир: локальные и зарезервированные.
        if (HostRules.isLocalHost(host) || octets[0] == 0 || octets[0] >= 224) return null
        val kind = when (scheme) {
            "socks5" -> ProxyKind.SOCKS
            "socks4", "https" -> return null
            else -> ProxyKind.HTTP
        }
        return ProxyNode(kind, host, port)
    }
}
