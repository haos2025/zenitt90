package com.platinum.ott.data.catalog

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.platinum.ott.domain.model.CatalogPage
import com.platinum.ott.domain.model.Movie
import com.platinum.ott.domain.model.StreamVariant
import java.net.URI
import java.security.MessageDigest

/** Тайтл из ленты вместе с его ссылками на видео. */
data class FeedItem(val movie: Movie, val streams: List<StreamVariant>)

/**
 * Каталог из одной ссылки на JSON: массив или объект со списком (items / movies / results / data / list / videos …).
 * Поля читаются свободно (title|name, poster|image|thumbnail, stream|url|streams[] …). Ссылка на видео обязательна —
 * тайтлы без неё пропускаются. Лента всегда целиком, одной страницей; поиск — по названию на устройстве.
 */
class JsonFeedProvider(private val url: String, private val http: HttpText) : CatalogProvider {
    private var loaded: Pair<Long, List<FeedItem>>? = null

    private suspend fun items(force: Boolean = false): List<FeedItem> {
        val cur = loaded
        val now = System.currentTimeMillis()
        if (!force && cur != null && now - cur.first < TTL_MS) return cur.second
        val parsed = FeedParse.items(http.get(url), url)
        synchronized(this) { loaded = now to parsed }
        return parsed
    }

    override suspend fun catalog(page: Int, genre: String?): Result<CatalogPage> = runCatching {
        if (page > 1) return@runCatching CatalogPage(emptyList(), page, 1, 0)
        val all = items(force = true).map { it.movie }
        val list = if (genre == null) all else all.filter { it.genre.ifBlank { "Каталог" } == genre }
        CatalogPage(list, 1, 1, list.size)
    }

    override suspend fun search(query: String): Result<List<Movie>> = runCatching {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) emptyList()
        else items().map { it.movie }.filter { m -> words.all { w -> m.title.lowercase().contains(w) } }.take(50)
    }

    override suspend fun movie(rawId: String): Result<Movie> = runCatching {
        (items().firstOrNull { it.movie.id == rawId } ?: items(force = true).firstOrNull { it.movie.id == rawId })?.movie
            ?: throw CatalogFormatException("Тайтла больше нет в ленте")
    }

    override suspend fun streams(rawId: String): List<StreamVariant> = try {
        (items().firstOrNull { it.movie.id == rawId } ?: items(force = true).firstOrNull { it.movie.id == rawId })?.streams.orEmpty()
    } catch (_: Exception) { emptyList() }

    /** Для «Проверить»: сколько тайтлов принято, сколько пропущено (без ссылки на видео) и примеры названий. */
    suspend fun probe(): FeedProbe {
        val parsed = FeedParse.parse(http.get(url), url)
        return FeedProbe(parsed.items.size, parsed.skipped, parsed.items.take(3).map { it.movie.title })
    }

    private companion object { const val TTL_MS = 10 * 60 * 1000L }
}

data class FeedProbe(val accepted: Int, val skipped: Int, val titles: List<String>)

internal object FeedParse {
    /** Принятые тайтлы и число пропущенных записей (нет названия или ссылки на видео). */
    class Parsed(val items: List<FeedItem>, val skipped: Int)

    private val LIST_KEYS = arrayOf("items", "movies", "results", "data", "list", "videos", "entries", "films", "channels", "playlist", "feed", "content", "catalog")
    private val TITLE = arrayOf("title", "name", "label", "movie_title")
    private val POSTER = arrayOf("poster", "poster_url", "posterUrl", "image", "img", "thumbnail", "thumb", "cover", "icon", "logo", "tvg-logo")
    private val DESC = arrayOf("description", "overview", "plot", "summary", "desc", "synopsis")
    private val GENRE = arrayOf("genre", "genres", "category", "categories", "group", "group-title", "type")
    private val RATING = arrayOf("rating", "vote_average", "score", "imdb_rating", "imdb")
    private val DURATION = arrayOf("duration", "runtime", "length")
    private val YEAR = arrayOf("year", "release_year", "released", "release_date", "date")
    private val ID = arrayOf("id", "guid", "uuid", "slug", "_id")
    private val STREAM_ONE = arrayOf("stream", "stream_url", "streamUrl", "video_url", "videoUrl", "video", "play_url", "playUrl", "url", "link", "src", "file", "source", "m3u8", "mp4", "hls")
    private val STREAM_MANY = arrayOf("streams", "sources", "variants", "qualities", "files", "videos")
    private val URL_IN_OBJ = arrayOf("url", "src", "file", "link", "stream", "href")
    private val QUALITY_IN_OBJ = arrayOf("quality", "label", "name", "title", "resolution", "height", "res")

    fun items(json: String, baseUrl: String?): List<FeedItem> = parse(json, baseUrl).items

    fun parse(json: String, baseUrl: String?): Parsed {
        val root = JsonText.parse(json)
        val arr = listOf(root).firstNotNullOfOrNull { findList(it) }
            ?: throw CatalogFormatException("В ответе нет списка фильмов (ожидается массив или поле items / movies / results)")
        var skipped = 0
        val out = ArrayList<FeedItem>()
        val seen = HashSet<String>()
        for (el in arr) {
            val item = if (el.isJsonObject) item(el.asJsonObject, baseUrl) else null
            if (item == null) { skipped++; continue }
            if (seen.add(item.movie.id)) out.add(item)
        }
        if (out.isEmpty()) throw CatalogFormatException(
            if (arr.size() == 0) "Лента пуста" else "В ленте ${arr.size()} записей, но ни у одной нет названия и ссылки на видео"
        )
        return Parsed(out, skipped)
    }

    private fun findList(root: JsonElement): com.google.gson.JsonArray? {
        if (root.isJsonArray) return root.asJsonArray
        if (!root.isJsonObject) return null
        val o = root.asJsonObject
        JsonText.array(o, *LIST_KEYS)?.let { return it }
        // Вложенность на один уровень: {"data":{"items":[…]}}
        for (k in LIST_KEYS) JsonText.obj(o, k)?.let { inner -> JsonText.array(inner, *LIST_KEYS)?.let { return it } }
        // Единственное поле-массив.
        val arrays = o.entrySet().filter { it.value.isJsonArray }
        return if (arrays.size == 1) arrays[0].value.asJsonArray else null
    }

    private fun item(o: JsonObject, base: String?): FeedItem? {
        val title = JsonText.first(o, *TITLE)?.let { JsonText.stripHtml(it) }?.ifBlank { null } ?: return null
        val streams = streams(o, base)
        if (streams.isEmpty()) return null
        val explicitId = JsonText.first(o, *ID)
        val key = explicitId ?: streams.first().url
        val year = JsonText.year(JsonText.first(o, *YEAR))
        val movie = Movie(
            id = "wf_" + hash(key),
            year = year,
            title = title,
            poster = JsonText.first(o, *POSTER)?.let { resolve(base, it) }.orEmpty(),
            description = JsonText.first(o, *DESC)?.let { JsonText.stripHtml(it) }.orEmpty(),
            genre = genre(o),
            duration = JsonText.first(o, *DURATION).orEmpty(),
            rating = rating(JsonText.first(o, *RATING)),
            streamUrl = streams.first().url
        )
        return FeedItem(movie, streams)
    }

    private fun genre(o: JsonObject): String {
        for (k in GENRE) {
            val e = o.get(k) ?: continue
            if (e.isJsonArray) {
                val first = e.asJsonArray.firstOrNull { it.isJsonPrimitive }?.asString?.trim()
                if (!first.isNullOrEmpty()) return first
            } else JsonText.text(e)?.split(',', ';')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return ""
    }

    fun rating(raw: String?): Double {
        val v = raw?.toDoubleOrNull() ?: return 0.0
        val scaled = if (v > 10.0 && v <= 100.0) v / 10.0 else v
        return scaled.coerceIn(0.0, 10.0)
    }

    fun streams(o: JsonObject, base: String?): List<StreamVariant> {
        val found = ArrayList<Pair<String?, String>>() // (подпись, ссылка)
        fun add(label: String?, raw: String?) {
            val u = raw?.trim()?.let { resolve(base, it) } ?: return
            if ((u.startsWith("http://") || u.startsWith("https://")) && found.none { it.second == u }) found.add(label to u)
        }
        fun fromElement(e: JsonElement, label: String?) {
            when {
                e.isJsonPrimitive -> add(label, e.asString)
                e.isJsonObject -> {
                    val inner = e.asJsonObject
                    add(JsonText.first(inner, *QUALITY_IN_OBJ) ?: label, JsonText.first(inner, *URL_IN_OBJ))
                }
            }
        }
        for (k in STREAM_MANY) {
            val e = o.get(k) ?: continue
            when {
                e.isJsonArray -> e.asJsonArray.forEach { fromElement(it, null) }
                // {"720p": "https://…", "1080p": "https://…"}
                e.isJsonObject -> e.asJsonObject.entrySet().forEach { (q, v) -> fromElement(v, q) }
            }
        }
        if (found.isEmpty()) for (k in STREAM_ONE) {
            val e = o.get(k) ?: continue
            fromElement(e, null)
            if (found.isNotEmpty()) break
        }
        return found.mapIndexed { i, (label, u) ->
            StreamVariant(label?.let { prettyQuality(it) } ?: if (found.size == 1) "Оригинал" else "Вариант ${i + 1}", u, source = "Лента")
        }
    }

    // 720 → «720p»; остальные подписи как есть.
    private fun prettyQuality(q: String): String = if (q.all { it.isDigit() } && q.length in 3..4) "${q}p" else q

    fun resolve(base: String?, raw: String): String {
        if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
        if (base == null) return raw
        return try { URI(base).resolve(raw).toString() } catch (_: Exception) { raw }
    }

    fun hash(key: String): String {
        val d = MessageDigest.getInstance("SHA-1").digest(key.toByteArray(Charsets.UTF_8))
        return d.take(6).joinToString("") { "%02x".format(it) }
    }
}
