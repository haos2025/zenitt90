package com.platinum.ott.data.repository

import com.platinum.ott.data.local.dao.MovieDao
import com.platinum.ott.data.local.mapper.EntityMapper.toDomain
import com.platinum.ott.data.local.mapper.EntityMapper.toEntity
import com.platinum.ott.data.remote.ZenithApiService
import com.platinum.ott.data.remote.mapper.MovieMapper.toDomain
import com.platinum.ott.data.remote.mapper.MovieMapper.toEntity
import com.platinum.ott.domain.model.CatalogPage
import com.platinum.ott.domain.model.Movie
import com.platinum.ott.domain.repository.MovieRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class MovieRepositoryImpl(
    private val api: ZenithApiService,
    private val dao: MovieDao,
    private val playlistRepository: PlaylistRepository,
    // Настройки веб-архива: выключен — запросы каталога на сервер не уходят (null — без настроек, как раньше).
    private val webCatalog: WebCatalogStore? = null,
    // Каталоги кроме главного на сервере Zenith (Archive.org напрямую, JSON-лента, дополнительные).
    private val hub: com.platinum.ott.data.catalog.CatalogHub? = null
) : MovieRepository {
    private val cacheMutex = Mutex()
    private val CACHE_TTL = 10 * 60 * 1000L
    // Записи старше суток. Раньше единственной чисткой было dao.clearAll()
    // на page == 1 — если пользователь глубоко листал ленту, но не
    // возвращался на первую страницу (или не заходил в приложение целыми
    // днями, просто продолжая листать с той же точки), записи только
    // накапливались без предела. Эта TTL — не то же самое, что CACHE_TTL
    // выше (тот решает "показать кэш или сходить в сеть", этот — "когда
    // запись пора считать мусором и удалить с диска").
    private val PRUNE_AFTER_MS = 24 * 60 * 60 * 1000L

    // Раньше totalPages в CatalogPage считался из resp.totalItems — а это
    // поле backend (CatalogResponseOut) физически НЕ отдаёт, оно всегда
    // дефолтное 0. (0 + 19) / 20 = 0, а HomeViewModel.loadMore() пропускает
    // подгрузку, если page >= totalPages — 1 >= 0 всегда true. Поэтому
    // "лента" молча никогда не грузила вторую страницу, сколько ни держи
    // скролл, хотя backend честно отдаёт total_pages (это ДРУГОЕ поле в том
    // же ответе, оно приходит правильно, просто не читалось). Держим
    // последнее известное значение в памяти на случай раздачи из кэша
    // (Room не хранит totalPages как метаданные страницы).
    private var lastKnownTotalPages: Int = 1

    override suspend fun clearCatalogCache() { withContext(Dispatchers.IO) { runCatching { dao.clearAll() } } }

    override suspend fun getCatalog(page: Int, genre: String?): Result<CatalogPage> = cacheMutex.withLock {
        withContext(Dispatchers.IO) {
            // Веб-архив выключен в настройках — на сервер не ходим, каталог пуст.
            if (webCatalog?.get()?.enabled == false) return@withContext Result.success(emptyList<Movie>().toPage(page, 1, 0))
            // Главный каталог другого типа (Archive.org напрямую, JSON-лента) — через провайдер, без кэша сервера Zenith.
            val main = webCatalog?.get()
            if (main != null && hub != null && !main.usesZenithClassicPath) return@withContext hub.page(main, page, genre)
            try {
                val cached = dao.getPage(20, (page - 1) * 20)
                val total = dao.getTotalCount()
                val cacheTime = dao.getLatestCacheTime() ?: 0
                if (cached.isNotEmpty() && System.currentTimeMillis() - cacheTime < CACHE_TTL) {
                    return@withContext Result.success(cached.map { it.toDomain() }.toPage(page, lastKnownTotalPages, total))
                }
                val resp = api.getCatalog(page, genre)
                val entities = resp.items.map { it.toEntity() }
                if (page == 1) dao.clearAll()
                dao.upsertAll(entities)
                // Чинит неограниченный рост таблицы независимо от того,
                // вернулся ли пользователь на page == 1 — см. комментарий у
                // PRUNE_AFTER_MS выше. Дешёвая операция (индекс по cachedAt
                // не заводили специально — таблица переписывается целиком
                // каждые 10 минут по TTL, DELETE по одному условию на
                // десятках-сотнях строк не требует отдельного индекса).
                dao.deleteOlderThan(System.currentTimeMillis() - PRUNE_AFTER_MS)
                lastKnownTotalPages = resp.totalPages
                Result.success(entities.map { it.toDomain() }.toPage(page, resp.totalPages, resp.totalItems))
            } catch (e: Exception) {
                val cached = dao.getPage(20, (page - 1) * 20)
                if (cached.isNotEmpty()) Result.success(cached.map { it.toDomain() }.toPage(page, lastKnownTotalPages, dao.getTotalCount()))
                else Result.failure(e)
            }
        }
    }

    /**
     * Раньше ЛЮБОЙ id, включая контент из собственного M3U/Xtream-плейлиста
     * пользователя, безусловно уходил в api.getMovieById() — backend вообще
     * не знает про префиксы "m3u"/"xt" (registry.resolve_content_id
     * распознаёт только "yt"/"ia"), поэтому экран деталей для ЛЮБОГО канала
     * плейлиста ловил настоящий HTTP 404 от backend, даже не доходя до
     * плеера — ни один фикс плеера не мог сработать, до него не добирались.
     */
    override suspend fun getMovieById(id: String): Result<Movie> = withContext(Dispatchers.IO) {
        // Тот же баг, что уже нашёлся и починен в GetPlayableUrlUseCase.kt:
        // id собственного плейлиста теперь имеет вид "<UUID источника>_m3u_N"
        // (PlaylistSourceRepository.kt, чтобы несколько источников не
        // пересекались по id) — substringBefore('_') на UUID (там только
        // дефисы, не подчёркивания) возвращает весь UUID целиком, не
        // совпадает с "m3u"/"xt", и код уходил в API реального бэкенда с
        // чужим локальным id — тот закономерно отвечает настоящим HTTP 404.
        // Реальный репорт: открытие карточки с главной ленты (идёт через
        // getMovieById → возможный редирект на сериал) кидало голый "HTTP 404"
        // ещё до того, как редирект на сериал вообще успевал сработать —
        // тогда как открытие того же сериала через кнопку "Сериалы" этот
        // метод не вызывает вовсе (там прямой Room-запрос), поэтому работало.
        val isPlaylist = id.startsWith("m3u_") || id.contains("_m3u_") || id.startsWith("xt_") || id.contains("_xt_")
        if (isPlaylist) {
            val fromPlaylist = try { playlistRepository.getMovieById(id) } catch (_: Exception) { null }
            return@withContext fromPlaylist?.let { Result.success(it) }
                ?: Result.failure(Exception("Канал не найден в плейлисте"))
        }
        if (hub != null) {
            if (hub.routeOf(id) != null) return@withContext hub.movie(id)
            if (hub.isOrphan(id)) return@withContext Result.failure(Exception("Этот каталог удалён из настроек"))
        }
        try { Result.success(api.getMovieById(id).toDomain().also { dao.upsert(it.toEntity()) }) }
        catch (e: Exception) { dao.getById(id)?.let { Result.success(it.toDomain()) } ?: Result.failure(e) }
    }

    /**
     * Главный каталог + дополнительные (включённые и участвующие в поиске). Какие результаты показать, решает вызывающий:
     * [WebCatalogStore.allowsInSearch] учитывает настройки того каталога, которому принадлежит тайтл.
     */
    override suspend fun searchMovies(query: String): Result<List<Movie>> = withContext(Dispatchers.IO) {
        val main = webCatalog?.get()
        val extras = hub?.searchExtras(query).orEmpty()
        val mainWanted = main == null || (main.enabled && (main.inSearch || main.inSystemSearch))
        val mainResult: Result<List<Movie>> = when {
            !mainWanted -> Result.success(emptyList())
            main != null && hub != null && !main.usesZenithClassicPath -> hub.searchMain(query)
            else -> try { Result.success(api.searchMovies(query).map { it.toDomain() }) }
                catch (e: Exception) { val c = dao.search(query); if (c.isNotEmpty()) Result.success(c.map { it.toDomain() }) else Result.failure(e) }
        }
        // Сбой главного каталога не прячет найденное в дополнительных.
        if (mainResult.isFailure && extras.isNotEmpty()) Result.success(extras) else mainResult.map { it + extras }
    }

    private fun List<Movie>.toPage(page: Int, totalPages: Int, totalItems: Int) = CatalogPage(this, page, totalPages.coerceAtLeast(1), totalItems)
}
