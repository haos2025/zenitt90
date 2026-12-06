package com.platinum.ott.data.catalog

import com.platinum.ott.data.remote.RetrofitFactory
import com.platinum.ott.data.remote.WebCatalogProbeResult
import com.platinum.ott.data.remote.WebCatalogUrlInterceptor
import com.platinum.ott.data.remote.ZenithApiService
import com.platinum.ott.data.repository.CatalogType
import com.platinum.ott.data.repository.WebCatalogConfig
import com.platinum.ott.data.repository.WebCatalogStore
import com.platinum.ott.domain.ContentIdKind
import com.platinum.ott.domain.model.CatalogPage
import com.platinum.ott.domain.model.Movie
import com.platinum.ott.domain.model.StreamVariant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Куда вести тайтл: каталог, его провайдер и «сырой» id внутри каталога. */
class CatalogRoute(val config: WebCatalogConfig, val provider: CatalogProvider, val rawId: String)

/**
 * Единая точка доступа ко всем каталогам «Веб-архива». Главный каталог с сервером Zenith идёт прежним путём
 * (с кэшем в базе) и хабом не обслуживается; всё остальное — дополнительные каталоги и главный других типов —
 * через провайдеры. Дополнительные каталоги добавляют к id префикс «wc<N>_», чтобы id разных каталогов не пересекались.
 */
class CatalogHub(
    private val store: WebCatalogStore,
    private val mainApi: ZenithApiService,
    appClient: OkHttpClient
) {
    // Клиент без подмены адреса: запросы к каталогам не должны менять адрес «по пути».
    private val client: OkHttpClient = appClient.newBuilder().apply { interceptors().removeAll { it is WebCatalogUrlInterceptor } }.build()
    private val http = OkHttpText(client)
    private val providers = HashMap<String, Pair<String, CatalogProvider>>()

    private fun signature(c: WebCatalogConfig) =
        "${c.type.id}|${c.url}|${c.feedUrl}|${c.perRow}|" + c.rows.joinToString("§") { "${it.title}¦${it.query}¦${it.sort}" }

    /** Провайдер каталога; пересоздаётся, когда меняются тип, адрес, ряды или размер ряда (кэш провайдера сбрасывается). */
    @Synchronized
    fun provider(cfg: WebCatalogConfig): CatalogProvider {
        val sig = signature(cfg)
        providers[cfg.id]?.takeIf { it.first == sig }?.let { return it.second }
        return build(cfg).also { providers[cfg.id] = sig to it }
    }

    private fun build(cfg: WebCatalogConfig, c: OkHttpClient = client, h: HttpText = http): CatalogProvider = when (cfg.type) {
        CatalogType.ZENITH ->
            if (cfg.isMain && cfg.isDefaultUrl && c === client) ZenithServerProvider(mainApi)
            else ZenithServerProvider(RetrofitFactory.createApi(c, cfg.url.ifBlank { WebCatalogStore.DEFAULT_URL }))
        CatalogType.ARCHIVE -> ArchiveDirectProvider(cfg.rows, cfg.perRow, h)
        CatalogType.FEED -> JsonFeedProvider(cfg.feedUrl, h)
    }

    private fun prefixOf(cfg: WebCatalogConfig) = if (cfg.isMain) "" else cfg.id + "_"
    private fun Movie.inCatalog(cfg: WebCatalogConfig): Movie = if (cfg.isMain) this else copy(id = prefixOf(cfg) + id)

    /** Каталог удалён, а запись (избранное, история) на него ссылается. */
    fun isOrphan(movieId: String): Boolean {
        val cid = ContentIdKind.webCatalogIdOf(movieId) ?: return false
        return store.catalog(cid) == null
    }

    /** null — тайтл ведётся прежним путём (главный каталог на сервере Zenith, плейлист, канал…). */
    fun routeOf(movieId: String): CatalogRoute? {
        val cfg = store.ownerOf(movieId) ?: return null
        if (cfg.usesZenithClassicPath) return null
        return CatalogRoute(cfg, provider(cfg), ContentIdKind.rawCatalogId(movieId))
    }

    suspend fun page(cfg: WebCatalogConfig, page: Int, genre: String?): Result<CatalogPage> =
        if (!cfg.isConfigured) Result.failure(Exception("Каталог «${cfg.name}» не настроен: задайте ${if (cfg.type == CatalogType.ARCHIVE) "ряды" else "адрес"}"))
        else provider(cfg).catalog(page, genre).map { cp -> cp.copy(movies = cp.movies.map { it.inCatalog(cfg) }) }

    /** Первая страница дополнительного каталога для главной (с ограничением по времени). */
    suspend fun loadHome(cfg: WebCatalogConfig): Result<List<Movie>> {
        val r = withTimeoutOrNull(HOME_TIMEOUT_MS) { page(cfg, 1, null) }
            ?: return Result.failure(Exception("Каталог «${cfg.name}» долго не отвечает"))
        return r.map { it.movies }
    }

    suspend fun movie(movieId: String): Result<Movie> {
        val route = routeOf(movieId) ?: return Result.failure(Exception("Каталог не найден"))
        return route.provider.movie(route.rawId).map { it.inCatalog(route.config) }
    }

    suspend fun streams(movieId: String): List<StreamVariant> {
        val route = routeOf(movieId) ?: return emptyList()
        return route.provider.streams(route.rawId)
    }

    /** Поиск в главном каталоге, если он не на сервере Zenith (иначе поиск ведёт репозиторий). */
    suspend fun searchMain(query: String): Result<List<Movie>> {
        val cfg = store.get()
        return provider(cfg).search(query).map { list -> list.map { it.inCatalog(cfg) } }
    }

    /** Поиск по дополнительным каталогам, включённым и участвующим в поиске. Сбой одного не мешает остальным. */
    suspend fun searchExtras(query: String): List<Movie> {
        val targets = store.extras().filter { it.enabled && it.isConfigured && (it.inSearch || it.inSystemSearch) }
        if (targets.isEmpty()) return emptyList()
        return coroutineScope {
            targets.map { cfg ->
                async {
                    withTimeoutOrNull(SEARCH_TIMEOUT_MS) { provider(cfg).search(query).getOrNull() }
                        .orEmpty().map { it.inCatalog(cfg) }
                }
            }.awaitAll().flatten()
        }
    }

    /** «Проверить» перед сохранением: настоящая загрузка по заданным параметрам, без кэша и без записи настроек. */
    suspend fun probe(cfg: WebCatalogConfig): Result<WebCatalogProbeResult> {
        val t0 = System.currentTimeMillis()
        return try {
            // Сервер на бесплатном хостинге просыпается до минуты — для проверки таймауты длиннее обычных.
            val slow = client.newBuilder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
            val p = build(cfg, slow, OkHttpText(slow))
            when (p) {
                is ArchiveDirectProvider -> {
                    val rows = p.probe()
                    val total = rows.sumOf { it.count }
                    val lines = rows.map { r -> if (r.error != null) "✗ ${r.title}: ${r.error}" else "✓ ${r.title}: ${r.count} из ${r.total}" }
                    if (rows.none { it.error == null && it.count > 0 }) {
                        return Result.failure(Exception(rows.firstOrNull { it.error != null }?.error ?: "Ни один запрос ничего не нашёл"))
                    }
                    Result.success(WebCatalogProbeResult(total, 1, emptyList(), System.currentTimeMillis() - t0, lines))
                }
                is JsonFeedProvider -> {
                    val f = p.probe()
                    val extra = if (f.skipped > 0) listOf("Пропущено записей без названия или ссылки на видео: ${f.skipped}") else emptyList()
                    Result.success(WebCatalogProbeResult(f.accepted, 1, f.titles, System.currentTimeMillis() - t0, extra))
                }
                else -> {
                    val cp = p.catalog(1, null).getOrThrow()
                    Result.success(WebCatalogProbeResult(cp.movies.size, cp.totalPages, cp.movies.take(3).map { it.title }, System.currentTimeMillis() - t0))
                }
            }
        } catch (e: Exception) {
            Result.failure(Exception(CatalogErrors.describe(e), e))
        }
    }

    private companion object {
        const val HOME_TIMEOUT_MS = 45_000L
        const val SEARCH_TIMEOUT_MS = 15_000L
    }
}
