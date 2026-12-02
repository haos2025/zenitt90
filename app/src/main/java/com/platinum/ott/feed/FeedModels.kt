package com.platinum.ott.feed

import retrofit2.http.GET
import retrofit2.http.Url

/** Один универсальный запрос к TMDB по относительному адресу (ключ и язык добавляет TmdbInterceptor). */
interface FeedApi {
    @GET suspend fun list(@Url url: String): FeedListResponse
    @GET suspend fun collection(@Url url: String): FeedCollectionResponse
    @GET suspend fun credits(@Url url: String): FeedCreditsResponse
    @GET suspend fun logo(@Url url: String): FeedLogoResponse
}

// Gson кладёт null в любое отсутствующее поле — поэтому всё, что может не прийти, помечено как nullable.
data class FeedDto(
    val id: Int = 0,
    val title: String? = null,
    val name: String? = null,
    val release_date: String? = null,
    val first_air_date: String? = null,
    val poster_path: String? = null,
    val backdrop_path: String? = null,
    val vote_average: Double? = null,
    val vote_count: Int? = null,
    val popularity: Double? = null,
    val original_language: String? = null,
    val origin_country: List<String>? = null,
    val overview: String? = null,
    val media_type: String? = null,
    val genre_ids: List<Int>? = null,
    val known_for_department: String? = null,
    val known_for: List<FeedDto>? = null
)
data class FeedListResponse(val results: List<FeedDto>? = null, val total_pages: Int? = null)
data class FeedCollectionResponse(val id: Int = 0, val name: String? = null, val parts: List<FeedDto>? = null)
data class FeedCreditsResponse(val cast: List<FeedDto>? = null)
data class FeedLogoResponse(val logo_path: String? = null)

/** Карточка ленты: фильм или сериал TMDB. */
data class FeedItem(
    val tmdbId: Int,
    val isTv: Boolean,
    val title: String,
    val year: Int,
    val posterPath: String?,
    val rating: Double
) {
    val key: String get() = (if (isTv) "tv" else "movie") + "_" + tmdbId
}

/** Куда ведёт плитка и кнопка «Ещё»: страница каталога с кнопками сортировки. */
data class FeedCategory(
    val title: String,
    val types: List<String>,          // "movie" / "tv"
    val filter: String,               // например "with_networks=213", "with_genres=35", "with_companies=3|7"
    val ratingVotes: Int? = null      // порог голосов для сортировки «Высокий рейтинг»
)

enum class TileKind { STREAMING, GENRE, STUDIO }

data class FeedTile(
    val id: String,
    val title: String,
    val kind: TileKind,
    val logoKind: String?,            // "network" / "company" — откуда брать логотип; null — только название
    val logoId: Int?,
    val whiteLogo: Boolean,           // тёмный логотип перекрасить в белый
    val lightBackground: Boolean,     // светлая плитка для цветных логотипов
    val category: FeedCategory
)

sealed interface FeedEntry {
    val id: String
    val title: String

    /** Ряд карточек. personId — у рядов «актёр → его работы» (кнопка открывает страницу актёра). */
    data class Row(
        override val id: String,
        override val title: String,
        val items: List<FeedItem>,
        val personId: Int? = null,
        /** Куда ведёт карточка «Ещё» в конце ряда (страница каталога с сортировкой); null — карточки «Ещё» нет. */
        val more: FeedCategory? = null
    ) : FeedEntry

    /** Ряд плиток (стриминги, жанры, студии). */
    data class Tiles(
        override val id: String,
        override val title: String,
        val tiles: List<FeedTile>
    ) : FeedEntry
}

/** Задача на загрузку одного ряда. tile=true — ряд плиток (грузится мгновенно, без сети). */
class FeedSpec(val id: String, val tile: Boolean = false, val load: suspend () -> FeedEntry?)

enum class FeedMode(val id: String, val label: String) {
    MAIN("main", "Основная"),
    NEW("new", "Новинки"),
    RUS("rus", "Россия"),
    KIDS("kids", "Детское");

    companion object { fun fromId(id: String?) = values().firstOrNull { it.id == id } ?: MAIN }
}

data class FeedSort(val key: String, val title: String, val movieOnly: Boolean = false)

val FeedSorts = listOf(
    FeedSort("popular", "Популярные"),
    FeedSort("new", "Новинки"),
    FeedSort("rating", "Высокий рейтинг"),
    FeedSort("votes", "Много голосов"),
    FeedSort("revenue", "Интерес зрителей", movieOnly = true)
)

data class FeedPage(val items: List<FeedItem>, val totalPages: Int)
