package com.platinum.ott.core.proxy

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Скачивает публичные списки прокси (разбор строк — [ProxyListParser]).
 * Источники пробуются по порядку; следующий нужен, только если предыдущий не дал списка.
 * Зеркала jsDelivr кэшируют ветку до нескольких часов, поэтому свежее — raw.githubusercontent.com.
 *
 * [client] должен быть обычным клиентом без прокси и без GeoFallbackInterceptor.
 */
class PublicProxyFetcher(
    private val client: OkHttpClient,
    private val sources: List<String> = DEFAULT_SOURCES,
    private val fallbackSources: List<String> = FALLBACK_SOURCES,
) {
    /** Российские списки. SOCKS5 первыми: у них нет подмены заголовков, и имя хоста разрешает сам прокси. */
    suspend fun fetch(): List<ProxyNode> = withContext(Dispatchers.IO) {
        orderForSearch(collect(sources))
    }

    /**
     * Запасной вариант, когда российских прокси не хватило: общие мировые списки. Среди них российских единицы, их
     * отбирает проверка страны в [ProxyValidator], поэтому кандидатов нужно много.
     */
    suspend fun fetchFallback(): List<ProxyNode> = withContext(Dispatchers.IO) {
        orderForSearch(collect(fallbackSources, enough = FALLBACK_ENOUGH))
    }

    private fun collect(urls: List<String>, enough: Int = ENOUGH): List<ProxyNode> {
        val unique = LinkedHashMap<String, ProxyNode>()
        for (url in urls) {
            val nodes = runCatching { download(url) }.getOrNull().orEmpty()
            nodes.forEach { unique.putIfAbsent(it.key, it) }
            if (unique.size >= enough) break
        }
        return unique.values.toList()
    }

    private fun download(url: String): List<ProxyNode> {
        val request = Request.Builder().url(url).build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            val body = response.body ?: return emptyList()
            // Читаем построчно и с потолком: чужой источник не должен занять всю память.
            return body.charStream().buffered().use { reader ->
                ProxyListParser.parse(reader.lineSequence().take(MAX_LINES))
            }
        }
    }

    companion object {
        /** Список только российских прокси (proxifly) и его зеркала jsDelivr. */
        val DEFAULT_SOURCES = listOf(
            "https://raw.githubusercontent.com/proxifly/free-proxy-list/main/proxies/countries/RU/data.txt",
            "https://cdn.jsdelivr.net/gh/proxifly/free-proxy-list@main/proxies/countries/RU/data.txt",
            "https://fastly.jsdelivr.net/gh/proxifly/free-proxy-list@main/proxies/countries/RU/data.txt",
            "https://gcore.jsdelivr.net/gh/proxifly/free-proxy-list@main/proxies/countries/RU/data.txt",
        )

        /** Мировые списки на raw.githubusercontent.com (проверено: отвечают, строки вида `socks5://ip:port`). */
        val FALLBACK_SOURCES = listOf(
            "https://raw.githubusercontent.com/iplocate/free-proxy-list/main/all-proxies.txt",
            "https://raw.githubusercontent.com/monosans/proxy-list/main/proxies/all.txt",
            "https://raw.githubusercontent.com/proxifly/free-proxy-list/main/proxies/all/data.txt",
        )

        private const val ENOUGH = 50
        private const val FALLBACK_ENOUGH = 3_000
        private const val MAX_LINES = 20_000

        /** SOCKS первыми, внутри каждой группы порядок случайный (списки уже отсортированы по чьим-то правилам). */
        fun orderForSearch(nodes: List<ProxyNode>): List<ProxyNode> {
            val (socks, http) = nodes.partition { it.kind == ProxyKind.SOCKS }
            return socks.shuffled() + http.shuffled()
        }

        fun parse(text: String): List<ProxyNode> = ProxyListParser.parse(text.lineSequence())
        fun parseLine(line: String): ProxyNode? = ProxyListParser.parseLine(line)
    }
}
