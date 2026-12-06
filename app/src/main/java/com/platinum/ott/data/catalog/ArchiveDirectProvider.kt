package com.platinum.ott.data.catalog

import com.google.gson.JsonObject
import com.platinum.ott.data.repository.ArchiveRow
import com.platinum.ott.domain.model.CatalogPage
import com.platinum.ott.domain.model.Movie
import com.platinum.ott.domain.model.StreamVariant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.net.URLEncoder
import kotlin.math.ceil

/** Итог проверки одного ряда: сколько нашлось и сколько всего на Archive.org. */
data class ArchiveRowProbe(val title: String, val count: Int, val total: Int, val error: String?)

/**
 * Каталог напрямую из Archive.org (без сервера Zenith): каждый ряд — поисковый запрос advancedsearch.
 * Жанр тайтла = название ряда. Постер — служебная картинка Archive.org, потоки — файлы mp4/webm/ogv/mkv самого тайтла.
 */
class ArchiveDirectProvider(
    private val rows: List<ArchiveRow>,
    private val perRow: Int,
    private val http: HttpText
) : CatalogProvider {

    private val rowSize: Int get() = if (perRow > 0) perRow.coerceAtMost(200) else DEFAULT_ROW_SIZE
    private val cache = HashMap<String, Pair<Long, ArchiveParse.Docs>>()
    private val metaCache = HashMap<String, Pair<Long, JsonObject>>()

    override suspend fun catalog(page: Int, genre: String?): Result<CatalogPage> {
        if (rows.isEmpty()) return Result.failure(CatalogFormatException("Не задан ни один ряд — добавьте запрос в настройках каталога"))
        // Все ряды сразу — только первая страница; один ряд (жанр) листается постранично.
        if (genre == null && page > 1) return Result.success(CatalogPage(emptyList(), page, 1, 0))
        val targets = if (genre == null) rows else rows.filter { it.title == genre }.ifEmpty { return Result.success(CatalogPage(emptyList(), page, 1, 0)) }
        val results = coroutineScope {
            targets.map { row -> async { runCatching { fetchRow(row, if (genre == null) 1 else page) } } }.awaitAll()
        }
        val okDocs = results.mapNotNull { it.getOrNull() }
        if (okDocs.isEmpty()) return Result.failure(results.first().exceptionOrNull() ?: CatalogFormatException("Нет ответа от archive.org"))
        val movies = okDocs.flatMap { it.movies }.distinctBy { it.id }
        val totalPages = if (genre == null) 1 else ceil(okDocs.first().total / rowSize.toDouble()).toInt().coerceAtLeast(1)
        return Result.success(CatalogPage(movies, page, totalPages, okDocs.sumOf { it.total }))
    }

    override suspend fun search(query: String): Result<List<Movie>> {
        val q = ArchiveParse.sanitizeQuery(query)
        if (q.isBlank()) return Result.success(emptyList())
        val words = q.split(' ').filter { it.isNotBlank() }.joinToString(" AND ")
        val row = ArchiveRow("Поиск", "title:($words)", "downloads desc")
        return runCatching { fetchRow(row, 1, 30, useCache = false).movies.map { it.copy(genre = "") } }
    }

    override suspend fun movie(rawId: String): Result<Movie> = runCatching {
        val meta = metadata(identifierOf(rawId))
        ArchiveParse.movieFromMetadata(meta, identifierOf(rawId))
    }

    override suspend fun streams(rawId: String): List<StreamVariant> = try {
        ArchiveParse.streams(metadata(identifierOf(rawId)), identifierOf(rawId))
    } catch (_: Exception) { emptyList() }

    /** «Проверить» в настройках: каждый ряд отдельно — чтобы было видно, какой запрос пустой или с ошибкой. */
    suspend fun probe(): List<ArchiveRowProbe> = coroutineScope {
        rows.map { row ->
            async {
                try {
                    val d = fetchRow(row, 1, useCache = false)
                    ArchiveRowProbe(row.title, d.movies.size, d.total, null)
                } catch (e: Exception) { ArchiveRowProbe(row.title, 0, 0, CatalogErrors.describe(e)) }
            }
        }.awaitAll()
    }

    private fun identifierOf(rawId: String) = rawId.removePrefix("ia_")

    private suspend fun fetchRow(row: ArchiveRow, page: Int, size: Int = rowSize, useCache: Boolean = true): ArchiveParse.Docs {
        val key = "${row.query}|${row.sort}|$page|$size"
        val now = System.currentTimeMillis()
        if (useCache) cache[key]?.let { if (now - it.first < TTL_MS) return it.second.copy(movies = it.second.movies.map { m -> m.copy(genre = row.title) }) }
        val url = ArchiveParse.searchUrl(row.query, row.sort, page, size)
        val docs = ArchiveParse.docs(http.get(url), row.title)
        if (useCache) synchronized(cache) { cache[key] = now to docs }
        return docs
    }

    private suspend fun metadata(identifier: String): JsonObject {
        val now = System.currentTimeMillis()
        metaCache[identifier]?.let { if (now - it.first < TTL_MS) return it.second }
        val root = JsonText.parse(http.get("https://archive.org/metadata/${URLEncoder.encode(identifier, "UTF-8")}"))
        if (!root.isJsonObject || root.asJsonObject.size() == 0) throw CatalogFormatException("Тайтл не найден на archive.org")
        val o = root.asJsonObject
        synchronized(metaCache) { metaCache[identifier] = now to o }
        return o
    }

    private companion object {
        const val DEFAULT_ROW_SIZE = 50
        const val TTL_MS = 10 * 60 * 1000L
    }
}

/** Чистый разбор ответов Archive.org (без сети — проверяется отдельно). */
internal object ArchiveParse {
    data class Docs(val movies: List<Movie>, val total: Int)

    private val VIDEO_EXT = listOf("mp4", "m4v", "webm", "ogv", "mkv")

    fun searchUrl(query: String, sort: String, page: Int, rows: Int): String {
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        // Только видео и только то, что можно смотреть без входа (ограниченные «для заимствования» тайтлы не воспроизводятся).
        val q = "($query) AND mediatype:(movies) AND NOT access-restricted-item:true"
        val fl = listOf("identifier", "title", "year", "description", "downloads", "avg_rating", "runtime", "subject")
            .joinToString("&") { "fl%5B%5D=$it" }
        return "https://archive.org/advancedsearch.php?q=${enc(q)}&$fl&rows=$rows&page=$page&sort%5B%5D=${enc(sort)}&output=json"
    }

    /** Убирает из пользовательского ввода служебные символы запросов Lucene. */
    fun sanitizeQuery(raw: String): String =
        raw.map { if (it.isLetterOrDigit() || it == ' ' || it == '-' || it == '\'') it else ' ' }
            .joinToString("").replace(Regex("\\s+"), " ").trim()

    fun docs(json: String, genre: String): Docs {
        val root = JsonText.parse(json)
        if (!root.isJsonObject) throw CatalogFormatException("Ответ archive.org не похож на результат поиска")
        val resp = JsonText.obj(root.asJsonObject, "response")
            ?: throw CatalogFormatException("Ответ archive.org не похож на результат поиска")
        val arr = JsonText.array(resp, "docs") ?: return Docs(emptyList(), 0)
        val total = JsonText.first(resp, "numFound")?.toDoubleOrNull()?.toInt() ?: arr.size()
        val movies = arr.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val d = el.asJsonObject
            val id = JsonText.first(d, "identifier") ?: return@mapNotNull null
            Movie(
                id = "ia_$id",
                year = JsonText.year(JsonText.first(d, "year", "date")),
                title = JsonText.first(d, "title")?.let { JsonText.stripHtml(it) }?.ifBlank { null } ?: id,
                poster = poster(id),
                description = JsonText.first(d, "description")?.let { JsonText.stripHtml(it) }.orEmpty(),
                genre = genre,
                duration = JsonText.first(d, "runtime").orEmpty(),
                rating = rating(JsonText.first(d, "avg_rating"))
            )
        }
        return Docs(movies, total)
    }

    fun poster(identifier: String) = "https://archive.org/services/img/${URLEncoder.encode(identifier, "UTF-8")}"

    /** Оценка Archive.org — от 0 до 5; приложение показывает от 0 до 10. */
    fun rating(raw: String?): Double {
        val v = raw?.toDoubleOrNull() ?: return 0.0
        return (Math.round(v.coerceIn(0.0, 5.0) * 20.0) / 10.0)
    }

    fun movieFromMetadata(root: JsonObject, identifier: String): Movie {
        val m = JsonText.obj(root, "metadata") ?: throw CatalogFormatException("Тайтл не найден на archive.org")
        val subject = JsonText.first(m, "subject")?.split(';', ',')?.firstOrNull()?.trim().orEmpty()
        return Movie(
            id = "ia_$identifier",
            year = JsonText.year(JsonText.first(m, "year", "date")),
            title = JsonText.first(m, "title")?.let { JsonText.stripHtml(it) } ?: identifier,
            poster = poster(identifier),
            description = JsonText.first(m, "description")?.let { JsonText.stripHtml(it) }.orEmpty(),
            genre = subject.ifBlank { "Archive.org" },
            duration = JsonText.first(m, "runtime").orEmpty(),
            rating = 0.0
        )
    }

    /** Видеофайлы тайтла: сначала «родные» производные H.264 (mp4), затем остальные по размеру. До [MAX_VARIANTS] вариантов. */
    fun streams(root: JsonObject, identifier: String): List<StreamVariant> {
        val files = JsonText.array(root, "files") ?: return emptyList()
        class Cand(val name: String, val format: String, val sizeBytes: Long, val extRank: Int, val derivative: Boolean)
        val cands = files.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val f = el.asJsonObject
            val name = JsonText.first(f, "name") ?: return@mapNotNull null
            val lower = name.lowercase()
            val ext = lower.substringAfterLast('.', "")
            val extRank = VIDEO_EXT.indexOf(ext)
            if (extRank < 0) return@mapNotNull null
            if (lower.contains("_thumb") || lower.contains("sample") || lower.contains("trailer")) return@mapNotNull null
            val format = JsonText.first(f, "format").orEmpty()
            val size = JsonText.first(f, "size")?.toLongOrNull() ?: 0L
            Cand(name, format, size, extRank, JsonText.first(f, "source") == "derivative")
        }
        val sorted = cands.sortedWith(
            compareBy<Cand> { it.extRank }
                // Производный H.264 надёжнее всего играет на любом устройстве; оригинальные загрузки бывают в любых кодеках.
                .thenBy { if (it.format.equals("h.264", true)) 0 else if (it.derivative) 1 else 2 }
                .thenByDescending { it.sizeBytes }
        )
        return sorted.take(MAX_VARIANTS).map { c ->
            val mb = if (c.sizeBytes > 0) " · ${c.sizeBytes / 1_000_000} МБ" else ""
            val label = (c.format.ifBlank { c.name.substringAfterLast('.').uppercase() }) + mb
            StreamVariant(label, downloadUrl(identifier, c.name), source = "Archive.org")
        }
    }

    fun downloadUrl(identifier: String, fileName: String): String {
        fun seg(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        return "https://archive.org/download/${seg(identifier)}/" + fileName.split('/').joinToString("/") { seg(it) }
    }

    private const val MAX_VARIANTS = 6
}
