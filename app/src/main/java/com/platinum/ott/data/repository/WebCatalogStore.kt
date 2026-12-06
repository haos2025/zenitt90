package com.platinum.ott.data.repository

import android.content.Context
import com.platinum.ott.domain.ContentIdKind
import com.platinum.ott.domain.model.Movie
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

/** Порядок карточек в рядах веб-архива. */
enum class WebRowSort(val id: String, val title: String) {
    SERVER("server", "Как на сервере"), TITLE("title", "По названию"), YEAR("year", "Новые по году"), RATING("rating", "По рейтингу");

    fun next(): WebRowSort = entries[(ordinal + 1) % entries.size]
    companion object { fun fromId(id: String?): WebRowSort = entries.firstOrNull { it.id == id } ?: SERVER }
}

/** Где на главной стоят ряды веб-архива. */
enum class WebPlacement(val id: String, val title: String) {
    MIXED("mixed", "Вперемешку с TMDB"), AFTER_OWN("after_own", "После моих рядов"), END("end", "В самом конце");

    fun next(): WebPlacement = entries[(ordinal + 1) % entries.size]
    companion object { fun fromId(id: String?): WebPlacement = entries.firstOrNull { it.id == id } ?: MIXED }
}

/** Откуда каталог берёт тайтлы. Тип можно менять в любой момент: настройки рядов и фильтров сохраняются. */
enum class CatalogType(val id: String, val title: String, val hint: String) {
    ZENITH("zenith", "Сервер Zenith", "Каталог с сервера, совместимого с zenith-backend (Archive.org и YouTube)"),
    ARCHIVE("archive", "Archive.org напрямую", "Без сервера: ряды — ваши поисковые запросы к archive.org"),
    FEED("feed", "JSON-лента по ссылке", "Любая ссылка на JSON со списком фильмов и ссылками на видео");

    companion object { fun fromId(id: String?): CatalogType = entries.firstOrNull { it.id == id } ?: ZENITH }
}

/** Ряд «Archive.org напрямую»: название ряда, поисковый запрос archive.org и порядок выдачи. */
data class ArchiveRow(val title: String, val query: String, val sort: String = "downloads desc") {
    val sortTitle: String get() = SORTS.firstOrNull { it.first == sort }?.second ?: sort
    fun nextSort(): ArchiveRow = copy(sort = SORTS[(SORTS.indexOfFirst { it.first == sort }.let { if (it < 0) 0 else it } + 1) % SORTS.size].first)

    companion object {
        val SORTS = listOf(
            "downloads desc" to "Популярные",
            "publicdate desc" to "Новые на Archive.org",
            "avg_rating desc" to "По оценкам",
            "date desc" to "По году выпуска",
            "titleSorter asc" to "По названию"
        )
        /** Готовые наборы: стандартные коллекции Archive.org. «Проверить» в настройках покажет, пришёл ли ответ. */
        val PRESETS = listOf(
            ArchiveRow("Художественные фильмы", "collection:feature_films"),
            ArchiveRow("Классическое ТВ", "collection:classic_tv"),
            ArchiveRow("Мультфильмы", "collection:animationandcartoons"),
            ArchiveRow("Немое кино", "collection:silent_films"),
            ArchiveRow("Фильм-нуар", "collection:film_noir"),
            ArchiveRow("Фантастика и ужасы", "collection:scifi_horror")
        )
    }
}

/**
 * Все настройки одного каталога — «Веб-архива» или дополнительного. Фильтры работают на устройстве.
 * Главный каталог ([id] = [WebCatalogStore.DEFAULT_ID]) хранит id тайтлов без префикса — избранное и история прежние.
 */
data class WebCatalogConfig(
    /** «web_archive» — главный каталог; «wc2», «wc3», … — дополнительные. */
    val id: String = WebCatalogStore.DEFAULT_ID,
    val type: CatalogType = CatalogType.ZENITH,
    /** Ряды для типа «Archive.org напрямую». */
    val rows: List<ArchiveRow> = emptyList(),
    /** Главный переключатель: выключено — каталог не грузится, не ищется, не показывается нигде. */
    val enabled: Boolean = true,
    val name: String = WebCatalogStore.DEFAULT_NAME,
    /** Адрес сервера каталога (совместимого с zenith-backend) — для типа «Сервер Zenith». */
    val url: String = WebCatalogStore.DEFAULT_URL,
    /** Ссылка на JSON-ленту — для типа «JSON-лента». Хранится отдельно от адреса сервера, чтобы при смене типа ничего не терялось. */
    val feedUrl: String = "",
    val showOnHome: Boolean = true,
    val showArchive: Boolean = true,
    val showYoutube: Boolean = true,
    val showOther: Boolean = true,
    val shape: HomeCardShape = HomeCardShape.AUTO,
    val sort: WebRowSort = WebRowSort.SERVER,
    /** Сколько карточек в ряду; 0 — все. */
    val perRow: Int = 0,
    val hideWatched: Boolean = false,
    val placement: WebPlacement = WebPlacement.MIXED,
    val requirePoster: Boolean = false,
    /** Минимальный рейтинг (0 — не фильтровать). Тайтлы без рейтинга не скрываются. */
    val minRating: Int = 0,
    val yearFrom: Int = 0,
    val yearTo: Int = 0,
    val inSearch: Boolean = true,
    val inSystemSearch: Boolean = true,
    /** Запасной сервер archive.org, если основной узел не отвечает при воспроизведении. */
    val mirrorFallback: Boolean = true,
    val hiddenGenres: Set<String> = emptySet(),
    /** Порядок жанровых рядов, как расставил пользователь (остальные — после, по умолчанию). */
    val genreOrder: List<String> = emptyList(),
    /** Жанры, которые уже приходили с сервера (копится по мере загрузки страниц). */
    val knownGenres: List<String> = emptyList(),
    /** Скрытые пользователем тайтлы: id → название. */
    val hiddenTitles: Map<String, String> = emptyMap()
) {
    val isDefaultUrl: Boolean get() = url == WebCatalogStore.DEFAULT_URL
    val isMain: Boolean get() = id == WebCatalogStore.DEFAULT_ID
    /** Что показать пользователю как «источник» каталога: адрес сервера, ссылка или число рядов. */
    val sourceSummary: String get() = when (type) {
        CatalogType.ZENITH -> if (isDefaultUrl) "Сервер Zenith" else if (url.isBlank()) "адрес не задан" else url.removePrefix("https://").removePrefix("http://").trimEnd('/')
        CatalogType.ARCHIVE -> "Archive.org · рядов: ${rows.size}"
        CatalogType.FEED -> if (feedUrl.isBlank()) "ссылка не задана" else feedUrl.removePrefix("https://").removePrefix("http://")
    }
    /** Каталог готов к работе: задан адрес / ссылка / хотя бы один ряд. */
    val isConfigured: Boolean get() = when (type) {
        CatalogType.ZENITH -> isMain || url.isNotBlank()
        CatalogType.ARCHIVE -> rows.isNotEmpty()
        CatalogType.FEED -> feedUrl.isNotBlank()
    }
    /** Для главного каталога с родным сервером Zenith ничего не меняется: всё идёт прежним путём (с кэшем). */
    val usesZenithClassicPath: Boolean get() = isMain && type == CatalogType.ZENITH

    /** Это запись веб-архива (с сервера Zenith), а не из плейлиста: id вида ia_… / yt_…. */
    fun kindOf(id: String): Kind = when {
        id.startsWith("ia_") || id.contains("_ia_") -> Kind.ARCHIVE
        id.startsWith("yt_") || id.contains("_yt_") -> Kind.YOUTUBE
        else -> Kind.OTHER
    }

    enum class Kind { ARCHIVE, YOUTUBE, OTHER }

    fun allowsKind(id: String): Boolean = when (kindOf(id)) {
        Kind.ARCHIVE -> showArchive
        Kind.YOUTUBE -> showYoutube
        Kind.OTHER -> showOther
    }

    /** Пропускает ли тайтл настройки (источник, скрытые, жанры, постер, рейтинг, годы). */
    fun allows(m: Movie): Boolean {
        if (!allowsKind(m.id)) return false
        if (m.id in hiddenTitles) return false
        if (m.genre.ifBlank { "Каталог" } in hiddenGenres) return false
        if (requirePoster && m.poster.isBlank()) return false
        if (minRating > 0 && m.rating > 0.0 && m.rating < minRating) return false
        if (yearFrom > 0 && m.year in 1 until yearFrom) return false
        if (yearTo > 0 && m.year > yearTo) return false
        return true
    }

    fun sorted(list: List<Movie>): List<Movie> = when (sort) {
        WebRowSort.SERVER -> list
        WebRowSort.TITLE -> list.sortedBy { it.title.lowercase() }
        WebRowSort.YEAR -> list.sortedByDescending { it.year }
        WebRowSort.RATING -> list.sortedByDescending { it.rating }
    }

    fun nextPerRow(): Int {
        val steps = PER_ROW_STEPS
        return steps[(steps.indexOf(perRow).let { if (it < 0) 0 else it } + 1) % steps.size]
    }

    fun nextMinRating(): Int = MIN_RATING_STEPS[(MIN_RATING_STEPS.indexOf(minRating).let { if (it < 0) 0 else it } + 1) % MIN_RATING_STEPS.size]

    companion object {
        val PER_ROW_STEPS = listOf(20, 50, 100, 0)
        val MIN_RATING_STEPS = listOf(0, 5, 6, 7, 8)
        val YEAR_FROM_STEPS = listOf(0, 1950, 1980, 2000, 2010, 2020)
        val YEAR_TO_STEPS = listOf(0, 1980, 2000, 2010, 2020)
    }

    fun nextYearFrom(): Int = YEAR_FROM_STEPS[(YEAR_FROM_STEPS.indexOf(yearFrom).let { if (it < 0) 0 else it } + 1) % YEAR_FROM_STEPS.size]
    fun nextYearTo(): Int = YEAR_TO_STEPS[(YEAR_TO_STEPS.indexOf(yearTo).let { if (it < 0) 0 else it } + 1) % YEAR_TO_STEPS.size]

    /** Жанры в порядке, заданном пользователем; остальные — после, в порядке прихода. */
    fun orderedGenres(): List<String> = genreOrder.filter { it in knownGenres } + knownGenres.filter { it !in genreOrder }
}

/**
 * Хранилище настроек каталогов (SharedPreferences, JSON). Первый каталог — главный («Веб-архив», [DEFAULT_ID]),
 * дальше — дополнительные. [state] — главный каталог (так с ним работает весь прежний код), [catalogs] — все.
 * Значения обновляются сразу при записи: главная и поиск перестраиваются без перезапуска.
 */
class WebCatalogStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("web_catalog", Context.MODE_PRIVATE)
    private val _catalogs = MutableStateFlow(readAll())
    val catalogs: StateFlow<List<WebCatalogConfig>> get() = _catalogs
    private val _state = MutableStateFlow(_catalogs.value.first())
    val state: StateFlow<WebCatalogConfig> get() = _state

    fun get(): WebCatalogConfig = _state.value
    fun all(): List<WebCatalogConfig> = _catalogs.value
    fun extras(): List<WebCatalogConfig> = _catalogs.value.drop(1)
    fun catalog(id: String): WebCatalogConfig? = _catalogs.value.firstOrNull { it.id == id }

    /** Каталог, которому принадлежит тайтл (по префиксу id), либо null, если это не запись каталога. */
    fun ownerOf(movieId: String): WebCatalogConfig? =
        ContentIdKind.webCatalogIdOf(movieId)?.let { catalog(it) }

    /** Показывать ли найденный тайтл: каталог включён, участвует в поиске (в системном — свой флаг), тайтл проходит его фильтры. */
    fun allowsInSearch(m: Movie, system: Boolean = false): Boolean {
        val owner = ownerOf(m.id) ?: return true
        return owner.enabled && (if (system) owner.inSystemSearch else owner.inSearch) && owner.allows(m)
    }

    /** Изменить главный каталог. */
    fun update(change: (WebCatalogConfig) -> WebCatalogConfig) = updateCatalog(DEFAULT_ID, change)

    @Synchronized
    fun updateCatalog(id: String, change: (WebCatalogConfig) -> WebCatalogConfig) {
        val list = _catalogs.value
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return
        // id менять нельзя: от него зависят избранное и история.
        val next = change(list[idx]).copy(id = id)
        if (next == list[idx]) return
        commit(list.toMutableList().also { it[idx] = next })
    }

    /** Добавляет дополнительный каталог (выключенным, пока его не настроят) и возвращает его. */
    @Synchronized
    fun add(type: CatalogType): WebCatalogConfig {
        val used = _catalogs.value.mapNotNull { it.id.removePrefix("wc").toIntOrNull() }.maxOrNull() ?: 1
        val seq = maxOf(prefs.getInt(KEY_SEQ, 1), used) + 1
        prefs.edit().putInt(KEY_SEQ, seq).apply()
        val cfg = WebCatalogConfig(
            id = "wc$seq", type = type, enabled = false, name = type.title, url = "",
            rows = if (type == CatalogType.ARCHIVE) ArchiveRow.PRESETS.take(3) else emptyList(),
            placement = WebPlacement.AFTER_OWN
        )
        commit(_catalogs.value + cfg)
        return cfg
    }

    /** Удаляет дополнительный каталог. Главный удалить нельзя — его можно только выключить. */
    @Synchronized
    fun remove(id: String) {
        if (id == DEFAULT_ID) return
        commit(_catalogs.value.filter { it.id != id })
    }

    /** Сдвигает дополнительный каталог в списке (порядок рядов на главной): delta = -1 вверх, +1 вниз. */
    @Synchronized
    fun move(id: String, delta: Int) {
        val list = _catalogs.value.toMutableList()
        val i = list.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 1 || j < 1 || j >= list.size) return
        val tmp = list[i]; list[i] = list[j]; list[j] = tmp
        commit(list)
    }

    /** Запоминает жанры, пришедшие из каталога, — чтобы их можно было скрыть или переставить в настройках. */
    fun noteGenres(genres: Collection<String>) = noteGenres(DEFAULT_ID, genres)

    fun noteGenres(id: String, genres: Collection<String>) {
        val cur = catalog(id) ?: return
        val fresh = genres.map { it.trim() }.filter { it.isNotEmpty() && it !in cur.knownGenres }.distinct()
        if (fresh.isEmpty()) return
        updateCatalog(id) { it.copy(knownGenres = (it.knownGenres + fresh).takeLast(MAX_GENRES)) }
    }

    /** Скрыть тайтл в том каталоге, которому он принадлежит. */
    fun hideTitle(movieId: String, title: String) {
        val owner = ownerOf(movieId)?.id ?: DEFAULT_ID
        updateCatalog(owner) { it.copy(hiddenTitles = it.hiddenTitles + (movieId to title)) }
    }
    fun restoreTitle(movieId: String) {
        val owner = ownerOf(movieId)?.id ?: DEFAULT_ID
        updateCatalog(owner) { it.copy(hiddenTitles = it.hiddenTitles - movieId) }
    }
    fun restoreAllTitles(catalogId: String = DEFAULT_ID) = updateCatalog(catalogId) { it.copy(hiddenTitles = emptyMap()) }

    /** «Сбросить на стандартный каталог»: главный каталог снова — сервер Zenith по умолчанию, остальные настройки остаются. */
    fun resetCatalog() = update { it.copy(type = CatalogType.ZENITH, url = DEFAULT_URL, name = DEFAULT_NAME) }

    private fun commit(list: List<WebCatalogConfig>) {
        prefs.edit()
            .putString(KEY, encode(list.first()))
            .putString(KEY_EXTRAS, JSONArray().also { a -> list.drop(1).forEach { a.put(JSONObject(encode(it))) } }.toString())
            .apply()
        _catalogs.value = list
        _state.value = list.first()
    }

    private fun readAll(): List<WebCatalogConfig> {
        val main = prefs.getString(KEY, null)?.let { decode(it) } ?: WebCatalogConfig()
        val extras = try {
            val a = JSONArray(prefs.getString(KEY_EXTRAS, null) ?: "[]")
            (0 until a.length()).map { decode(a.getJSONObject(it).toString()) }
                .filter { it.id != DEFAULT_ID && it.id.startsWith("wc") }
                .distinctBy { it.id }
        } catch (_: Exception) { emptyList() }
        return listOf(main.copy(id = DEFAULT_ID)) + extras
    }

    private fun encode(c: WebCatalogConfig): String = JSONObject().apply {
        put("cid", c.id); put("type", c.type.id)
        put("rows", JSONArray().also { a -> c.rows.forEach { r -> a.put(JSONObject().put("t", r.title).put("q", r.query).put("s", r.sort)) } })
        put("enabled", c.enabled); put("name", c.name); put("url", c.url); put("feedUrl", c.feedUrl)
        put("home", c.showOnHome); put("ia", c.showArchive); put("yt", c.showYoutube); put("other", c.showOther)
        put("shape", c.shape.id); put("sort", c.sort.id); put("per", c.perRow); put("hideWatched", c.hideWatched)
        put("place", c.placement.id); put("poster", c.requirePoster); put("minRating", c.minRating)
        put("yFrom", c.yearFrom); put("yTo", c.yearTo)
        put("search", c.inSearch); put("sysSearch", c.inSystemSearch); put("mirror", c.mirrorFallback)
        put("hiddenGenres", JSONArray(c.hiddenGenres.toList()))
        put("genreOrder", JSONArray(c.genreOrder))
        put("knownGenres", JSONArray(c.knownGenres))
        put("hiddenTitles", JSONObject().also { o -> c.hiddenTitles.forEach { (k, v) -> o.put(k, v) } })
    }.toString()

    private fun decode(raw: String): WebCatalogConfig = try {
        val o = JSONObject(raw)
        val d = WebCatalogConfig()
        fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
        val titles = HashMap<String, String>()
        o.optJSONObject("hiddenTitles")?.let { t -> t.keys().forEach { k -> titles[k] = t.optString(k) } }
        val rowsArr = o.optJSONArray("rows")
        val rows = if (rowsArr == null) emptyList() else (0 until rowsArr.length()).mapNotNull { i ->
            val r = rowsArr.optJSONObject(i) ?: return@mapNotNull null
            val q = r.optString("q").trim()
            if (q.isEmpty()) null else ArchiveRow(r.optString("t").ifBlank { q }, q, r.optString("s").ifBlank { "downloads desc" })
        }
        val type = CatalogType.fromId(o.optString("type"))
        WebCatalogConfig(
            id = o.optString("cid", DEFAULT_ID).ifBlank { DEFAULT_ID },
            type = type,
            rows = rows,
            enabled = o.optBoolean("enabled", d.enabled),
            name = o.optString("name", d.name).ifBlank { d.name },
            // У главного каталога пустой адрес невозможен (вернётся стандартный); у дополнительных он может быть пуст, пока не введён.
            url = o.optString("url", d.url).let { if (it.isBlank() && o.optString("cid", DEFAULT_ID) == DEFAULT_ID) d.url else it },
            feedUrl = o.optString("feedUrl", ""),
            showOnHome = o.optBoolean("home", d.showOnHome),
            showArchive = o.optBoolean("ia", d.showArchive),
            showYoutube = o.optBoolean("yt", d.showYoutube),
            showOther = o.optBoolean("other", d.showOther),
            shape = HomeCardShape.fromId(o.optString("shape")),
            sort = WebRowSort.fromId(o.optString("sort")),
            perRow = o.optInt("per", d.perRow),
            hideWatched = o.optBoolean("hideWatched", d.hideWatched),
            placement = WebPlacement.fromId(o.optString("place")),
            requirePoster = o.optBoolean("poster", d.requirePoster),
            minRating = o.optInt("minRating", d.minRating),
            yearFrom = o.optInt("yFrom", d.yearFrom),
            yearTo = o.optInt("yTo", d.yearTo),
            inSearch = o.optBoolean("search", d.inSearch),
            inSystemSearch = o.optBoolean("sysSearch", d.inSystemSearch),
            mirrorFallback = o.optBoolean("mirror", d.mirrorFallback),
            hiddenGenres = strings(o.optJSONArray("hiddenGenres")).toSet(),
            genreOrder = strings(o.optJSONArray("genreOrder")),
            knownGenres = strings(o.optJSONArray("knownGenres")),
            hiddenTitles = titles
        )
    } catch (_: Exception) { WebCatalogConfig() }

    companion object {
        const val DEFAULT_URL = "https://zenith-backend-eviu.onrender.com/"
        const val DEFAULT_NAME = "Веб-архив"
        const val DEFAULT_ID = "web_archive"
        private const val KEY = "config"
        private const val KEY_EXTRAS = "extras"
        private const val KEY_SEQ = "seq"
        private const val MAX_GENRES = 200

        /** Приводит введённый адрес сервера к виду «https://host[/путь]/» или null, если это не адрес. */
        fun normalizeUrl(raw: String): String? {
            val str = normalizeLink(raw) ?: return null
            return if (str.endsWith("/")) str else "$str/"
        }

        /** Приводит ссылку к виду «https://…» (без добавления «/» в конце) или null, если это не ссылка. */
        fun normalizeLink(raw: String): String? {
            var s = raw.trim()
            if (s.isEmpty() || s.any { it.isWhitespace() }) return null
            if (!s.startsWith("http://", ignoreCase = true) && !s.startsWith("https://", ignoreCase = true)) s = "https://$s"
            val parsed = s.toHttpUrlOrNull() ?: return null
            if (parsed.host.isBlank()) return null
            return parsed.toString()
        }
    }
}
