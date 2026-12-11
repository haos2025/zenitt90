package com.platinum.ott.core.proxy

import java.util.concurrent.ConcurrentHashMap

/** Правила по адресам и запросам. Чистая логика, без OkHttp и Android. */
object HostRules {
    private val IPV4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
    private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".internal", ".localdomain", ".home.arpa")
    private val SECOND_LEVEL = setOf("co", "com", "org", "net", "gov", "edu", "ac")

    /** Учётные данные Xtream в пути: /live/<логин>/<пароль>/<id> и аналоги. */
    private val XTREAM_PATH = Regex("""^/(live|movie|series|timeshift)/[^/]+/[^/]+/""", RegexOption.IGNORE_CASE)
    private val CREDENTIAL_QUERY = setOf("username", "password", "pass", "passwd", "pwd", "user", "login")

    /** LAN, localhost, частные и служебные адреса: их никогда не проксируем. */
    fun isLocalHost(rawHost: String): Boolean {
        val h = rawHost.trim().trim('[', ']').lowercase()
        if (h.isEmpty() || h == "localhost") return true
        if (h.contains(':')) { // IPv6-литерал
            return h == "::1" || h == "::" || h.startsWith("fe80") || h.startsWith("fc") ||
                h.startsWith("fd") || h.startsWith("::ffff:127.") || h.startsWith("::ffff:10.") ||
                h.startsWith("::ffff:192.168.")
        }
        val m = IPV4.matchEntire(h)
        if (m != null) {
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            return a == 10 || a == 127 || a == 0 ||
                (a == 169 && b == 254) ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 168) ||
                (a == 100 && b in 64..127) // CGNAT и Tailscale
        }
        if (!h.contains('.')) return true // имя из одной метки: домашняя сеть
        return LOCAL_SUFFIXES.any { h.endsWith(it) }
    }

    /**
     * Есть ли в обычном http-запросе учётные данные, которые нельзя показывать чужому прокси.
     * Для https прокси видит только имя хоста (содержимое зашифровано), поэтому там false.
     * Токены в ссылке (`token=`, `key=`) сюда НЕ входят: это ключ одного потока, без него гео-обход IPTV
     * часто невозможен.
     */
    fun hasCredentials(
        isHttps: Boolean,
        hasAuthOrCookieHeader: Boolean,
        hasUserInfo: Boolean,
        encodedPath: String,
        queryNames: Set<String>,
    ): Boolean {
        if (isHttps) return false
        if (hasAuthOrCookieHeader || hasUserInfo) return true
        if (XTREAM_PATH.containsMatchIn(encodedPath)) return true
        return queryNames.any { it.lowercase() in CREDENTIAL_QUERY }
    }

    private val BULK_EXT = setOf(
        "ts", "m4s", "mp4", "m4v", "m4a", "aac", "mp3", "cmfv", "cmfa", "webm", "mkv", "flv", "mov",
    )

    private fun extOf(encodedPath: String): String {
        val name = encodedPath.substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        return if (dot < 0) "" else name.substring(dot + 1).lowercase()
    }

    /** Запрос тяжёлого куска видео или звука (сегмент): его выгодно слать напрямую, когда гео не режет. */
    fun isBulkMedia(encodedPath: String): Boolean = extOf(encodedPath) in BULK_EXT

    /** Манифест HLS (.m3u8). */
    fun isHlsManifest(encodedPath: String): Boolean = extOf(encodedPath) == "m3u8"

    /** Манифест HLS или DASH. */
    fun isManifest(encodedPath: String): Boolean = extOf(encodedPath).let { it == "m3u8" || it == "mpd" }

    private fun isHtmlType(contentType: String?): Boolean {
        val t = contentType?.lowercase() ?: return false
        return t.contains("text/html") || t.contains("application/xhtml")
    }

    /**
     * Признак подмены или заглушки: на запрос сегмента или манифеста пришла веб-страница. Так себя ведут прокси,
     * которые вставляют рекламу или страницу-перехватчик. Настоящие сегменты и манифесты html не отдают.
     */
    fun isHtmlInsteadOfMedia(encodedPath: String, contentType: String?): Boolean =
        (isBulkMedia(encodedPath) || isManifest(encodedPath)) && isHtmlType(contentType)

    /** Начало настоящего HLS-манифеста: «#EXTM3U» (допускается BOM и пробелы). Для проверки подмены. */
    fun looksLikeHlsManifest(head: String): Boolean =
        head.trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith("#EXTM3U")

    /** Грубый «родственный» ключ хоста (последние две метки, у co.uk-подобных три); для IP — null. */
    fun siblingKey(host: String): String? {
        val h = host.lowercase()
        if (h.contains(':') || IPV4.matches(h)) return null
        val labels = h.split('.')
        if (labels.size <= 2) return h
        val take = if (labels.last().length == 2 && labels[labels.size - 2] in SECOND_LEVEL) 3 else 2
        return labels.takeLast(take).joinToString(".")
    }
}

/**
 * Память маршрутов по хостам.
 *  - «нужен прокси»: хост резал напрямую (403/451/таймаут), а через прокси ответил. Следующие запросы к нему и,
 *    на короткое время, к хостам того же домена (манифест и сегменты часто на соседних поддоменах) сразу идут
 *    через прокси. Новые чужие хосты по-прежнему пробуются напрямую: гео режет не всё.
 *  - «только напрямую»: прокси не помог (ответ тот же или прокси недоступны) — не мучаем хост прокси-попытками.
 */
class GeoRouteMemory(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L }) {
    private val needs = ConcurrentHashMap<String, Long>()
    private val siblings = ConcurrentHashMap<String, Long>()
    private val directOnly = ConcurrentHashMap<String, Long>()

    /**
     * [allowSibling] = false для сегментов: хост, о котором известно лишь «сосед закрыт», сначала пробуется
     * напрямую (CDN с сегментами часто открыт, а гнать через бесплатный прокси тяжёлый поток незачем).
     * Если напрямую откажут, хост сам попадёт в «нужен прокси».
     */
    fun shouldProxy(host: String, allowSibling: Boolean = true): Boolean {
        val h = host.lowercase()
        if (valid(needs[h])) return true
        if (!allowSibling) return false
        val key = HostRules.siblingKey(h) ?: return false
        return valid(siblings[key])
    }

    fun markNeedsProxy(host: String) {
        val h = host.lowercase()
        val now = nowMs()
        trimIfLarge()
        needs[h] = now + NEEDS_TTL_MS
        HostRules.siblingKey(h)?.let { siblings[it] = now + SIBLING_TTL_MS }
        directOnly.remove(h)
    }

    fun forgetProxy(host: String) {
        val h = host.lowercase()
        needs.remove(h)
        HostRules.siblingKey(h)?.let { siblings.remove(it) }
    }

    fun markDirectOnly(host: String, ttlMs: Long = DIRECT_ONLY_TTL_MS) {
        trimIfLarge()
        directOnly[host.lowercase()] = nowMs() + ttlMs
    }

    fun isDirectOnly(host: String): Boolean = valid(directOnly[host.lowercase()])

    /** Забыть всё (смена прокси или сброс пула: прежние выводы о хостах больше не годятся). */
    fun clear() {
        needs.clear(); siblings.clear(); directOnly.clear()
    }

    private fun valid(until: Long?): Boolean = until != null && until > nowMs()

    private fun trimIfLarge() {
        if (needs.size + directOnly.size < MAX_ENTRIES) return
        val now = nowMs()
        needs.entries.removeAll { it.value <= now }
        siblings.entries.removeAll { it.value <= now }
        directOnly.entries.removeAll { it.value <= now }
        if (needs.size + directOnly.size >= MAX_ENTRIES) {
            needs.clear(); siblings.clear(); directOnly.clear()
        }
    }

    companion object {
        const val NEEDS_TTL_MS = 30L * 60_000L
        const val SIBLING_TTL_MS = 10L * 60_000L
        const val DIRECT_ONLY_TTL_MS = 5L * 60_000L
        private const val MAX_ENTRIES = 400
    }
}
