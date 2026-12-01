package com.platinum.ott.feed

import com.google.gson.Gson

data class NamedId(val id: Int, val title: String)
data class StudioDef(
    val title: String,
    val ids: List<Int>,
    val types: List<String> = listOf("movie", "tv"),
    val group: String = "world",     // "world" / "rus"
    val mono: Boolean = false,       // тёмный логотип → белый
    val light: Boolean = false       // светлая плитка
)

/**
 * Наборы данных ленты. По умолчанию — как в плагине SURS. Любой список можно заменить своим
 * JSON-файлом по ссылке («подключение»): незаполненные поля остаются по умолчанию.
 *
 * Пример файла:
 * { "streamingGlobal": [{"id":213,"title":"Netflix"}], "collections": ["Harry Potter"],
 *   "studios": [{"title":"Pixar","ids":[3],"types":["movie","tv"],"group":"world","mono":true}] }
 */
data class FeedConfig(
    val streamingGlobal: List<NamedId> = FeedDefaults.streamingGlobal,
    val streamingRus: List<NamedId> = FeedDefaults.streamingRus,
    val streamingKids: List<NamedId> = FeedDefaults.streamingKids,
    val tilesGlobal: List<NamedId> = FeedDefaults.tilesGlobal,
    val tilesRus: List<NamedId> = FeedDefaults.tilesRus,
    val genres: List<NamedId> = DefaultGenres,
    val studios: List<StudioDef> = FeedDefaults.studios,
    val kidsStudios: List<NamedId> = FeedDefaults.kidsStudios,
    val collections: List<String> = FeedDefaults.collections,
    val collectionsKids: List<String> = FeedDefaults.collectionsKids,
    val collectionsRus: List<String> = FeedDefaults.collectionsRus,
    val russianActors: List<String> = FeedDefaults.russianActors,
    val kidsKeywords: List<String> = FeedDefaults.kidsKeywords
) {
    companion object {
        val DefaultGenres = listOf(
            NamedId(28, "боевики"), NamedId(35, "комедии"), NamedId(18, "драмы"), NamedId(10749, "мелодрамы"),
            NamedId(16, "анимация"), NamedId(10762, "детское"), NamedId(12, "приключения"), NamedId(80, "криминал"),
            NamedId(9648, "детективы"), NamedId(878, "фантастика"), NamedId(37, "вестерны"), NamedId(53, "триллеры"),
            NamedId(10751, "семейные"), NamedId(14, "фэнтези"), NamedId(10764, "реалити-шоу"),
            NamedId(10759, "боевики и приключения"), NamedId(10766, "мыльные оперы"), NamedId(10767, "ток-шоу")
        )

        /** Жанры для плиток: types — где жанр есть в TMDB. */
        val TileGenres = listOf(
            Triple(28, "Боевик", listOf("movie")), Triple(12, "Приключения", listOf("movie")),
            Triple(16, "Мультфильм", listOf("movie", "tv")), Triple(35, "Комедия", listOf("movie", "tv")),
            Triple(80, "Криминал", listOf("movie", "tv")), Triple(18, "Драма", listOf("movie", "tv")),
            Triple(10751, "Семейный", listOf("movie", "tv")), Triple(14, "Фэнтези", listOf("movie")),
            Triple(36, "История", listOf("movie")), Triple(27, "Ужасы", listOf("movie")),
            Triple(9648, "Детектив", listOf("movie", "tv")), Triple(10749, "Мелодрама", listOf("movie")),
            Triple(878, "Фантастика", listOf("movie")), Triple(53, "Триллер", listOf("movie")),
            Triple(10752, "Военный", listOf("movie")), Triple(37, "Вестерн", listOf("movie", "tv")),
            Triple(10759, "Боевик и приключения", listOf("tv")), Triple(10762, "Детский", listOf("tv")),
            Triple(10765, "НФ и фэнтези", listOf("tv")), Triple(10768, "Война и политика", listOf("tv"))
        )

        private val gson = Gson()

        /** Разбор пользовательского файла поверх набора по умолчанию. Бросает исключение, если это не JSON-объект. */
        fun parse(json: String): FeedConfig {
            val raw = gson.fromJson(json, RawConfig::class.java) ?: throw IllegalArgumentException("Пустой файл")
            if (raw.isEmpty()) throw IllegalArgumentException("В файле нет ни одного известного поля")
            val d = FeedConfig()
            return FeedConfig(
                streamingGlobal = raw.streamingGlobal.named(d.streamingGlobal),
                streamingRus = raw.streamingRus.named(d.streamingRus),
                streamingKids = raw.streamingKids.named(d.streamingKids),
                tilesGlobal = raw.tilesGlobal.named(d.tilesGlobal),
                tilesRus = raw.tilesRus.named(d.tilesRus),
                genres = raw.genres.named(d.genres),
                studios = raw.studios?.mapNotNull { s ->
                    val title = s.title?.trim().orEmpty()
                    val ids = s.ids?.filter { it > 0 }.orEmpty()
                    if (title.isEmpty() || ids.isEmpty()) null
                    else StudioDef(title, ids, s.types?.filter { it == "movie" || it == "tv" }?.takeIf { it.isNotEmpty() } ?: listOf("movie", "tv"),
                        s.group ?: "world", s.mono == true, s.light == true)
                }?.takeIf { it.isNotEmpty() } ?: d.studios,
                kidsStudios = raw.kidsStudios.named(d.kidsStudios),
                collections = raw.collections.names(d.collections),
                collectionsKids = raw.collectionsKids.names(d.collectionsKids),
                collectionsRus = raw.collectionsRus.names(d.collectionsRus),
                russianActors = raw.russianActors.names(d.russianActors),
                kidsKeywords = raw.kidsKeywords.names(d.kidsKeywords)
            )
        }

        private fun List<RawNamed>?.named(fallback: List<NamedId>): List<NamedId> =
            this?.mapNotNull { n ->
                val id = n.id ?: 0
                val title = n.title?.trim().orEmpty()
                if (id > 0 && title.isNotEmpty()) NamedId(id, title) else null
            }?.takeIf { it.isNotEmpty() } ?: fallback

        private fun List<String?>?.names(fallback: List<String>): List<String> =
            this?.mapNotNull { it?.trim()?.takeIf { s -> s.isNotEmpty() } }?.takeIf { it.isNotEmpty() } ?: fallback
    }

    private class RawNamed(val id: Int? = null, val title: String? = null)
    private class RawStudio(
        val title: String? = null, val ids: List<Int>? = null, val types: List<String>? = null,
        val group: String? = null, val mono: Boolean? = null, val light: Boolean? = null
    )

    private class RawConfig(
        val streamingGlobal: List<RawNamed>? = null,
        val streamingRus: List<RawNamed>? = null,
        val streamingKids: List<RawNamed>? = null,
        val tilesGlobal: List<RawNamed>? = null,
        val tilesRus: List<RawNamed>? = null,
        val genres: List<RawNamed>? = null,
        val studios: List<RawStudio>? = null,
        val kidsStudios: List<RawNamed>? = null,
        val collections: List<String?>? = null,
        val collectionsKids: List<String?>? = null,
        val collectionsRus: List<String?>? = null,
        val russianActors: List<String?>? = null,
        val kidsKeywords: List<String?>? = null
    ) {
        fun isEmpty() = listOf(streamingGlobal, streamingRus, streamingKids, tilesGlobal, tilesRus, genres, studios, kidsStudios,
            collections, collectionsKids, collectionsRus, russianActors, kidsKeywords).all { it == null }
    }
}
