package com.platinum.ott.core.proxy

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Проверяет прокси реальными запросами ЧЕРЕЗ него:
 *  1. HTTPS до гео-сервиса: должен ответить, и страна выхода — RU. Так отсеиваются мёртвые, не умеющие
 *     HTTPS-туннель, подменяющие сертификаты (проверка TLS идёт обычным путём) и не российские прокси.
 *  2. Замер скорости: скачивание небольшого файла. Это «мягкая» проверка: если ни один адрес не ответил,
 *     прокси остаётся (скорость неизвестна), но совсем медленные отбрасываются.
 *
 * [baseClient] — обычный клиент без прокси и без GeoFallbackInterceptor. У проверок свой Dispatcher: лимит OkHttp
 * по умолчанию (5 запросов на хост) свёл бы «40 параллельных» проверок к одному гео-сервису к пяти.
 */
class ProxyValidator(baseClient: OkHttpClient) {

    private val client: OkHttpClient = baseClient.newBuilder()
        .dispatcher(Dispatcher().apply { maxRequests = 256; maxRequestsPerHost = 256 })
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .retryOnConnectionFailure(false)
        .build()

    /**
     * Ищет рабочие российские прокси среди [candidates]. [onFound] вызывается сразу, как прокси найден, не дожидаясь
     * конца поиска (чтобы плеер мог стартовать с первым же). [onChecked] — для каждого проверенного (в т.ч. неудачного).
     */
    suspend fun findWorking(
        candidates: List<ProxyNode>,
        wanted: Int,
        maxCandidates: Int = 500,
        parallelism: Int = 24,
        totalTimeoutMs: Long = 40_000,
        onChecked: (node: ProxyNode, ok: Boolean) -> Unit = { _, _ -> },
        onFound: (ProxyNode) -> Unit = {},
    ): List<ProxyNode> {
        val found = CopyOnWriteArrayList<ProxyNode>()
        val semaphore = Semaphore(parallelism)
        withTimeoutOrNull(totalTimeoutMs) {
            coroutineScope {
                for (node in candidates.take(maxCandidates)) {
                    launch(Dispatchers.IO) {
                        semaphore.withPermit {
                            if (found.size >= wanted) return@withPermit
                            val ok = probe(node)
                            onChecked(node, ok != null)
                            if (ok != null && found.size < wanted) {
                                found.add(ok)
                                onFound(ok)
                            }
                        }
                    }
                }
            }
        }
        return found.sortedBy { it.rttMs }
    }

    /** Перепроверка уже известных прокси; возвращает те, что ещё живы (скорость сохраняется). */
    suspend fun recheck(nodes: List<ProxyNode>, parallelism: Int = 16): List<ProxyNode> {
        val semaphore = Semaphore(parallelism)
        return coroutineScope {
            nodes.map { node ->
                async(Dispatchers.IO) {
                    semaphore.withPermit { probe(node)?.copy(kbps = node.kbps) }
                }
            }.awaitAll().filterNotNull()
        }
    }

    /** Замер скорости; вернёт те же узлы с заполненным [ProxyNode.kbps] (0, если замерить не удалось). */
    suspend fun measureSpeed(nodes: List<ProxyNode>): List<ProxyNode> = coroutineScope {
        nodes.map { node -> async(Dispatchers.IO) { speedOf(node) } }.awaitAll()
    }

    /** Итог проверки собственного прокси: [ok] и текст для экрана. */
    class OwnProbe(val ok: Boolean, val message: String)

    /** Один запрос через собственный прокси. Результат только подсказка пользователю: прокси сохраняется в любом случае. */
    suspend fun testOwn(node: ProxyNode): OwnProbe {
        val http = clientFor(node, connectS = 8, readS = 8, callS = 15)
        var reachedProxy = false
        for (check in GEO_CHECKS) {
            try {
                val request = Request.Builder().url(check.url).header("Accept", "application/json").build()
                val probe: OwnProbe? = http.newCall(request).await().use { response ->
                    reachedProxy = true
                    when {
                        response.code == 407 -> OwnProbe(false, "Прокси не принял логин или пароль")
                        response.isSuccessful -> {
                            val body = response.body?.string().orEmpty()
                            val code = runCatching {
                                val o = JSONObject(body)
                                o.optString("country").ifEmpty { o.optString("country_code") }
                            }.getOrDefault("")
                            OwnProbe(true, if (code.isEmpty()) "Прокси работает" else "Прокси работает, выход: $code")
                        }
                        else -> null
                    }
                }
                if (probe != null) return probe
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // следующий сервис
            }
        }
        return OwnProbe(
            false,
            if (reachedProxy) "Прокси ответил, но проверочные сайты недоступны через него" else "Прокси не отвечает",
        )
    }

    // ---- проверка страны ----

    private suspend fun probe(node: ProxyNode): ProxyNode? {
        val http = clientFor(node, connectS = 4, readS = 5, callS = 8)
        val started = System.nanoTime()
        for (check in GEO_CHECKS) {
            val verdict: Boolean? = try {
                val request = Request.Builder().url(check.url).header("Accept", "application/json").build()
                http.newCall(request).await().use { response ->
                    if (response.isSuccessful) check.isRussia(response.body?.string().orEmpty()) else null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return null // сеть до прокси не работает: второй сервис не поможет
            }
            when (verdict) {
                true -> return node.copy(rttMs = (System.nanoTime() - started) / 1_000_000L)
                false -> return null
                null -> Unit // сервис не ответил по делу (лимит и т.п.): пробуем следующий
            }
        }
        return null
    }

    // ---- скорость ----

    private suspend fun speedOf(node: ProxyNode): ProxyNode {
        val http = clientFor(node, connectS = 5, readS = 6, callS = 10)
        for (url in SPEED_URLS) {
            val kbps: Int? = try {
                measure(http, url)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (kbps != null) return node.copy(kbps = kbps)
        }
        return node
    }

    private suspend fun measure(http: OkHttpClient, url: String): Int? {
        val started = System.nanoTime()
        http.newCall(Request.Builder().url(url).build()).await().use { response ->
            if (!response.isSuccessful) return null
            val stream = response.body?.byteStream() ?: return null
            val buffer = ByteArray(16 * 1024)
            var total = 0L
            while (total < SPEED_BYTES) {
                val n = stream.read(buffer)
                if (n < 0) break
                total += n
            }
            val ms = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
            if (total < MIN_SPEED_SAMPLE) return null
            return (total * 8L / ms).toInt() // байты*8 / мс = кбит/с
        }
    }

    private fun clientFor(node: ProxyNode, connectS: Long, readS: Long, callS: Long): OkHttpClient =
        client.newBuilder()
            .useProxy(node)
            .connectTimeout(connectS, TimeUnit.SECONDS)
            .readTimeout(readS, TimeUnit.SECONDS)
            .callTimeout(callS, TimeUnit.SECONDS)
            .build()

    /** Асинхронный вызов с настоящей отменой: отмена корутины отменяет сетевой запрос. */
    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resume(response) else response.close()
            }
        })
    }

    private class GeoCheck(val url: String, val isRussia: (String) -> Boolean?)

    companion object {
        /** null — ответ непонятный (лимит, ошибка сервиса), тогда пробуется следующий сервис. */
        private val GEO_CHECKS = listOf(
            // Проверено: отвечает JSON {"ip":"…","country":"US"}.
            GeoCheck("https://api.country.is/") { body ->
                runCatching {
                    val code = JSONObject(body).optString("country")
                    if (code.isEmpty()) null else code == "RU"
                }.getOrNull()
            },
            // Формат по документации сервиса, с телефона не проверялся: если не ответит, остаётся первый.
            GeoCheck("https://ipwho.is/") { body ->
                runCatching {
                    val o = JSONObject(body)
                    if (!o.optBoolean("success", false)) null else o.optString("country_code") == "RU"
                }.getOrNull()
            },
        )

        /**
         * Файлы для замера: список proxifly на raw.githubusercontent.com (проверено: отвечает, около 350 КБ), его копия на
         * jsDelivr и Cloudflare (последний не проверен). Ни один не ответил — скорость пока неизвестна, а реальную
         * скорость пул всё равно запоминает по настоящим сегментам (см. [ProxyPool.reportThroughput]).
         */
        private val SPEED_URLS = listOf(
            "https://raw.githubusercontent.com/proxifly/free-proxy-list/main/proxies/all/data.txt",
            "https://cdn.jsdelivr.net/gh/proxifly/free-proxy-list@main/proxies/all/data.txt",
            "https://speed.cloudflare.com/__down?bytes=524288",
        )
        private const val SPEED_BYTES = 524_288L
        private const val MIN_SPEED_SAMPLE = 20_000L
    }
}
