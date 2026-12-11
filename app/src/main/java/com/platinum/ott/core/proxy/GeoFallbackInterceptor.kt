package com.platinum.ott.core.proxy

import okhttp3.Call
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.Source
import okio.buffer
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Перехватчик OkHttp для гео-блокировок: запрос сначала идёт напрямую, а если хост режет по гео (403, 451, таймаут,
 * обрыв), повторяется через прокси из [ProxyPool] (свой, а если его нет — публичный российский).
 *
 *  - Хост, который «спасся» прокси, запоминается ([GeoRouteMemory], общая с другими клиентами через [ProxyPool.routes]):
 *    его следующие запросы идут сразу через прокси. На соседние поддомены это распространяется только для манифестов
 *    и ключей; сегменты (.ts, .m4s…) нового хоста сначала пробуются напрямую: CDN с видео часто не закрыт, а гнать
 *    тяжёлый поток через бесплатный прокси незачем.
 *  - Прокси липкий (см. [ProxyRoster]): манифест и сегменты идут через один и тот же IP.
 *  - Локальные адреса и запросы с телом через прокси не идут. Через ПУБЛИЧНЫЙ прокси не идут ещё запросы с учётными
 *    данными по http (Xtream и т.п.), а при выключенной настройке и любой http. Свой прокси ограничений не имеет.
 *  - Нет сети — прямой сбой возвращается как есть, прокси при этом не винятся.
 *  - Отмена внешнего запроса (закрытие плеера) доходит до запроса через прокси, в том числе во время чтения тела.
 *  - Обрыв прокси посреди тела ответа засчитывается прокси как сбой.
 *  - Подмена: на запрос сегмента или манифеста публичный прокси вернул веб-страницу (реклама, заглушка) — прокси снимается,
 *    запрос повторяется через другой.
 *  - Скорость прокси измеряется по настоящим сегментам и запоминается в [ProxyPool].
 *  - Если плеер завис, [StallWatchdog] через пул отменяет зависшие запросы; здесь они повторяются через новый прокси.
 *
 * Подключать только к клиентам плеера и субтитров, не к API, TMDB и синхронизации.
 */
class GeoFallbackInterceptor(
    private val pool: ProxyPool,
    private val plainBase: OkHttpClient,
    private val memory: GeoRouteMemory = pool.routes,
) : Interceptor {

    private val proxyClients = ConcurrentHashMap<String, OkHttpClient>()

    /** Запрос через прокси: ответ, сам внутренний вызов и сторож отмены, которым владеет тело ответа. */
    private class Exchange(val response: Response, val call: Call, val watch: ScheduledFuture<*>)

    /** Запрос прерван сменой прокси из-за зависания (удар прокси уже засчитан), а не сбоем сети. */
    private class ProxySwitched : IOException("Прокси сменён из-за зависания")

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val host = request.url.host
        if (!pool.enabled || !eligible(request) || memory.isDirectOnly(host)) return chain.proceed(request)
        val bulk = HostRules.isBulkMedia(request.url.encodedPath)
        if (memory.shouldProxy(host, allowSibling = !bulk)) {
            return viaProxy(chain, request, directError = null, direct = null)
        }

        var directError: IOException? = null
        val direct: Response? = try {
            chain.withConnectTimeout(DIRECT_CONNECT_TIMEOUT_S, TimeUnit.SECONDS).proceed(request)
        } catch (e: IOException) {
            if (chain.call().isCanceled()) throw e
            directError = e
            null
        }
        if (direct != null && direct.code !in GEO_CODES) return direct
        if (direct == null && !pool.isOnline()) throw directError ?: IOException("Нет сети")
        return viaProxy(chain, request, directError, direct)
    }

    private fun eligible(request: Request): Boolean {
        val url = request.url
        if (request.body != null) return false
        if (HostRules.isLocalHost(url.host)) return false
        if (pool.trusted) return true // свой прокси: http и учётные данные разрешены, прокси ваш
        if (!url.isHttps && !pool.allowPlainHttp) return false
        return !HostRules.hasCredentials(
            isHttps = url.isHttps,
            hasAuthOrCookieHeader = request.header("Authorization") != null || request.header("Cookie") != null,
            hasUserInfo = url.username.isNotEmpty() || url.password.isNotEmpty(),
            encodedPath = url.encodedPath,
            queryNames = url.queryParameterNames,
        )
    }

    /**
     * [direct] — ответ 403/451 от прямой попытки (держим открытым, чтобы вернуть, если и прокси не поможет);
     * [directError] — сбой прямой попытки; оба null, когда хост уже известен как «нужен прокси».
     */
    private fun viaProxy(chain: Interceptor.Chain, request: Request, directError: IOException?, direct: Response?): Response {
        val host = request.url.host
        val path = request.url.encodedPath
        val outer = chain.call()
        var lastError: IOException? = null
        var geoResponse: Response? = null
        var geoHits = 0
        var attempts = 0

        while (attempts < MAX_PROXY_ATTEMPTS) {
            if (outer.isCanceled()) {
                direct?.close()
                geoResponse?.close()
                throw IOException("Canceled")
            }
            val node = pool.current() ?: pool.awaitUsable(PROXY_WAIT_MS) ?: break
            attempts++
            val exchange = try {
                execute(node, request, outer)
            } catch (e: ProxySwitched) {
                continue // прокси уже сменён, следующая попытка пойдёт через новый
            } catch (e: IOException) {
                if (outer.isCanceled()) {
                    direct?.close()
                    geoResponse?.close()
                    throw e
                }
                lastError = e
                pool.reportFailure(node, if (e is SSLException) 2 else 1)
                if (node.own) break // свой прокси один: повторять то же самое бессмысленно
                continue
            }
            val response = exchange.response
            when {
                response.code == 407 || response.code == 502 -> {
                    release(exchange)
                    lastError = IOException("Прокси $node ответил ${response.code}")
                    pool.reportFailure(node, 2)
                    if (node.own) break
                }
                response.code in GEO_CODES -> {
                    // Может быть токен или авторизация, а не гео. Прокси не винится, пробуем следующий.
                    geoResponse?.close()
                    release(exchange, keepBody = true)
                    geoResponse = response
                    geoHits++
                    if (geoHits >= MAX_GEO_ATTEMPTS) break
                    pool.rotate()
                }
                !node.own && isSubstituted(response, path) -> {
                    release(exchange)
                    lastError = IOException("Прокси $node подменил ответ страницей")
                    pool.reportFailure(node, 2)
                }
                else -> {
                    direct?.close()
                    geoResponse?.close()
                    pool.reportSuccess(node)
                    memory.markNeedsProxy(host)
                    return metered(exchange, node, outer, bulk = HostRules.isBulkMedia(path))
                }
            }
        }

        // Прокси не помогли.
        memory.forgetProxy(host)
        if (geoResponse != null) {
            // Через прокси тот же отказ: это не гео. Дальше к этому хосту без прокси.
            memory.markDirectOnly(host)
            val result = direct ?: geoResponse
            if (result !== geoResponse) geoResponse.close()
            return result
        }
        memory.markDirectOnly(host, GeoRouteMemory.DIRECT_ONLY_TTL_MS / 3)
        if (direct != null) return direct
        if (directError != null) throw lastError ?: directError
        // Хост был «нужен прокси», а прокси кончились: последняя попытка напрямую.
        return chain.proceed(request)
    }

    /** Публичный прокси вернул страницу вместо видео или не-плейлист вместо плейлиста. */
    private fun isSubstituted(response: Response, path: String): Boolean {
        if (HostRules.isHtmlInsteadOfMedia(path, response.header("Content-Type"))) return true
        if (HostRules.isHlsManifest(path)) {
            val head = try {
                response.peekBody(64).string()
            } catch (_: IOException) {
                return false // обрыв всплывёт при чтении и будет засчитан там
            }
            return head.isNotEmpty() && !HostRules.looksLikeHlsManifest(head)
        }
        return false
    }

    private fun execute(node: ProxyNode, request: Request, outer: Call): Exchange {
        val inner = clientFor(node).newCall(request)
        pool.track(node.key, inner)
        // Сторож живёт, пока открыт ответ: закрытие плеера отменяет и внутренний запрос, даже посреди чтения тела.
        val watch = WATCHDOG.scheduleWithFixedDelay(
            { if (outer.isCanceled()) inner.cancel() },
            WATCHDOG_PERIOD_MS, WATCHDOG_PERIOD_MS, TimeUnit.MILLISECONDS,
        )
        try {
            return Exchange(inner.execute(), inner, watch)
        } catch (e: IOException) {
            watch.cancel(false)
            pool.untrack(inner)
            if (inner.isCanceled() && !outer.isCanceled()) throw ProxySwitched()
            throw e
        } catch (e: RuntimeException) {
            watch.cancel(false)
            pool.untrack(inner)
            throw e
        }
    }

    /** Закрывает ответ и снимает слежение. [keepBody] — не закрывать тело (ответ 403/451 может быть возвращён вызывающему). */
    private fun release(exchange: Exchange, keepBody: Boolean = false) {
        exchange.watch.cancel(false)
        pool.untrack(exchange.call)
        if (!keepBody) exchange.response.close()
    }

    private fun clientFor(node: ProxyNode): OkHttpClient {
        if (proxyClients.size > MAX_CLIENTS) proxyClients.clear()
        return proxyClients.getOrPut(node.key) {
            plainBase.newBuilder()
                .useProxy(node)
                .connectTimeout(PROXY_CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
                .build()
        }
    }

    /**
     * Оборачивает тело: обрыв чтения (прокси умер посреди сегмента) засчитывается прокси, отмена и закрытие — нет;
     * на сегменте считается скорость; закрытие тела снимает слежение и сторожа.
     */
    private fun metered(exchange: Exchange, node: ProxyNode, outer: Call, bulk: Boolean): Response {
        val response = exchange.response
        val original = response.body ?: run {
            release(exchange, keepBody = true)
            return response
        }
        val source = MeteredSource(original.source(), exchange, node, outer, bulk)
        return response.newBuilder()
            .body(source.buffer().asResponseBody(original.contentType(), original.contentLength()))
            .build()
    }

    private inner class MeteredSource(
        delegate: Source,
        private val exchange: Exchange,
        private val node: ProxyNode,
        private val outer: Call,
        private val bulk: Boolean,
    ) : ForwardingSource(delegate) {
        private var bytes = 0L
        private var readNanos = 0L
        private var finished = false

        override fun read(sink: Buffer, byteCount: Long): Long {
            val started = System.nanoTime()
            val n: Long
            try {
                n = super.read(sink, byteCount)
            } catch (e: IOException) {
                val stopped = outer.isCanceled() || exchange.call.isCanceled() ||
                    (e is InterruptedIOException && e !is SocketTimeoutException)
                if (!stopped) pool.reportFailure(node)
                finish(complete = false)
                throw e
            }
            readNanos += System.nanoTime() - started
            if (n < 0) finish(complete = true) else bytes += n
            return n
        }

        override fun close() {
            finish(complete = false)
            super.close()
        }

        private fun finish(complete: Boolean) {
            if (finished) return
            finished = true
            exchange.watch.cancel(false)
            pool.untrack(exchange.call)
            // Скорость берём только с цельного сегмента: непрерывный поток идёт со скоростью самого видео, а не канала.
            if (complete && bulk && bytes >= MIN_SAMPLE_BYTES && readNanos > 0 && readNanos <= MAX_SAMPLE_NANOS) {
                val kbps = (bytes * 8_000_000L / readNanos).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                pool.reportThroughput(node, kbps)
            }
        }
    }

    private companion object {
        val GEO_CODES = setOf(403, 451)
        const val DIRECT_CONNECT_TIMEOUT_S = 6
        const val PROXY_CONNECT_TIMEOUT_S = 12L
        const val MAX_PROXY_ATTEMPTS = 3
        const val MAX_GEO_ATTEMPTS = 2
        const val PROXY_WAIT_MS = 30_000L
        const val WATCHDOG_PERIOD_MS = 300L
        const val MAX_CLIENTS = 16
        const val MIN_SAMPLE_BYTES = 200_000L
        const val MAX_SAMPLE_NANOS = 15_000_000_000L

        /** Один фоновый поток следит за отменой внешних запросов, пока идут запросы через прокси. */
        val WATCHDOG: ScheduledThreadPoolExecutor = ScheduledThreadPoolExecutor(1) { r ->
            Thread(r, "geo-proxy-watchdog").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
    }
}

/**
 * Собирает клиент и подключает к нему [GeoFallbackInterceptor]. Заменяет завершающий `.build()`:
 * внутренний клиент для запросов через прокси строится БЕЗ перехватчика, поэтому рекурсии нет.
 */
fun OkHttpClient.Builder.withGeoFallback(pool: ProxyPool): OkHttpClient {
    val base = build()
    return base.newBuilder().addInterceptor(GeoFallbackInterceptor(pool, base)).build()
}
