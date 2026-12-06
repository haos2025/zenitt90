package com.platinum.ott.data.catalog

import com.platinum.ott.data.remote.ZenithApiService
import com.platinum.ott.data.remote.mapper.MovieMapper.toDomain
import com.platinum.ott.domain.model.CatalogPage
import com.platinum.ott.domain.model.Movie
import com.platinum.ott.domain.model.StreamVariant

/** Каталог с сервера, совместимого с zenith-backend (тот же интерфейс, что у главного сервера). Без кэша на диске. */
class ZenithServerProvider(private val api: ZenithApiService) : CatalogProvider {
    override suspend fun catalog(page: Int, genre: String?): Result<CatalogPage> = runCatching {
        val r = api.getCatalog(page, genre)
        CatalogPage(r.items.map { it.toDomain() }, page, r.totalPages.coerceAtLeast(1), r.totalItems)
    }

    override suspend fun search(query: String): Result<List<Movie>> = runCatching { api.searchMovies(query).map { it.toDomain() } }

    override suspend fun movie(rawId: String): Result<Movie> = runCatching { api.getMovieById(rawId).toDomain() }

    override suspend fun streams(rawId: String): List<StreamVariant> = try {
        api.getStreamVariants(rawId).map { StreamVariant(it.quality, it.url, source = "Zenith") }
    } catch (_: Exception) { emptyList() }
}
