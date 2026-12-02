package com.platinum.ott.feed

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * Лента подборок на TMDB — по образцу плагина SURS для Lampa. Ряды собираются случайно при каждом
 * открытии: порядок, сортировка и жанр выбираются в момент загрузки. Набор данных (стриминги, жанры,
 * студии, франшизы, актёры) можно заменить своим файлом по ссылке — см. [FeedConfig].
 */
class FeedRepository(
    private val api: FeedApi,
    val prefs: FeedPreferences,
    appContext: Context
) {
    @Volatile var config: FeedConfig = FeedConfig()
        private set

    private val configFile = File(appContext.filesDir, "feed_config.json")
    private val plainClient = OkHttpClient()   // без ключа TMDB: пользовательский адрес — чужой сервер
    private val limiter = Semaphore(4)
    private val cache = ConcurrentHashMap<String, Pair<Long, FeedListResponse>>()
    private val keywordIds = ConcurrentHashMap<String, Int>()
    private val logoCache = ConcurrentHashMap<String, String>()
    @Volatile private var configRefreshed = false

    init {
        try {
            if (configFile.exists() && prefs.configUrl.isNotBlank()) config = FeedConfig.parse(configFile.readText())
        } catch (_: Exception) { config = FeedConfig() }
    }

    // ------------------------------------------------------------------ подключение набора

    /** Скачать JSON с наборами, проверить и сохранить. Адрес запоминается. */
    suspend fun connectConfig(url: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val clean = url.trim()
            if (!clean.startsWith("http://") && !clean.startsWith("https://")) throw IOException("Нужна ссылка вида https://…")
            val body = download(clean)
            val cfg = FeedConfig.parse(body)
            configFile.writeText(body)
            prefs.configUrl = clean
            config = cfg
            cache.clear()
            Result.success("Набор подключён")
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Не удалось подключить"))
        }
    }

    fun disconnectConfig() {
        prefs.configUrl = ""
        configFile.delete()
        config = FeedConfig()
        cache.clear()
    }

    /** Один раз за запуск тихо обновляет подключённый набор (если адрес задан). */
    suspend fun refreshConfigIfConnected() {
        val url = prefs.configUrl
        if (url.isBlank() || configRefreshed) return
        configRefreshed = true
        withTimeoutOrNull(6_000) {
            try {
                val body = withContext(Dispatchers.IO) { download(url) }
                val cfg = FeedConfig.parse(body)
                configFile.writeText(body)
                config = cfg
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
    }

    private fun download(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", "ZenithOTT").build()
        return plainClient.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Сервер ответил ${r.code}")
            val text = r.body?.string() ?: throw IOException("Пустой ответ")
            if (text.length > 2_000_000) throw IOException("Файл слишком большой")
            text
        }
    }

    // ------------------------------------------------------------------ сеть и кеш

    private suspend fun getList(url: String, lifeMs: Long = 6L * 3600_000): FeedListResponse? {
        val now = System.currentTimeMillis()
        cache[url]?.let { if (now - it.first < lifeMs) return it.second }
        return try {
            val r = limiter.withPermit { api.list(url) }
            if (cache.size > 400) cache.clear()
            cache[url] = now to r
            r
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }

    // ------------------------------------------------------------------ вспомогательное

    private class Sort(val id: String, val title: String, val extra: String = "")
    private class Region(val country: String, val title: String, val ruTitles: Boolean = false)
    private class RowReq(val url: String, val title: String, val cyr: Boolean = true, val filter: ((List<FeedDto>) -> List<FeedDto>)? = null, val keepKorean: Boolean = false)

    private val sorts = listOf(
        Sort("vote_count.desc", "Много голосов"), Sort("vote_average.desc", "Высокий рейтинг"),
        Sort("first_air_date.desc", "Новинки"), Sort("popularity.desc", "Популярные"), Sort("revenue.desc", "Интерес зрителей")
    )
    private val sortNew = sorts[2]
    private val regionRus = Region("RU", "российские", true)
    private val regionKor = Region("KR", "южнокорейские")
    private val regionTr = Region("TR", "турецкие")
    private val forbiddenLang = setOf("kr", "cn", "jp", "ko", "zh", "ja")
    private val forbiddenCountry = setOf("KR", "CN", "JP")
    private val kwBase = listOf("346488", "158718", "41278")
    private val kwAsian = listOf("13141", "345822", "315535", "290667", "323477", "290609")
    private val kwAnime = listOf("210024")
    private val kidsGenreIds = setOf(28, 35, 16, 10762, 12, 878, 10751, 14)
    private val keywordRows = listOf(
        "space" to "Космос", "zombie" to "Зомби", "spy" to "Шпионы", "superhero" to "Супергерои",
        "time travel" to "Путешествия во времени", "post-apocalyptic future" to "Постапокалипсис", "vampire" to "Вампиры",
        "based on true story" to "По реальным событиям", "heist" to "Ограбления", "serial killer" to "Серийные убийцы",
        "dystopia" to "Антиутопия", "martial arts" to "Боевые искусства", "haunted house" to "Дома с привидениями",
        "alien" to "Пришельцы", "revenge" to "Месть", "survival" to "Выживание", "road trip" to "Дорожные приключения",
        "courtroom" to "Судебные драмы", "high school" to "Школа", "detective" to "Расследование"
    )

    private fun <T> pick(list: List<T>): T = list[Random.nextInt(list.size)]
    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
    private fun join(vararg parts: String?): String = parts.filter { !it.isNullOrBlank() }.joinToString(" ")

    private fun iso(days: Int, months: Int): String {
        val c = Calendar.getInstance()
        if (months != 0) c.add(Calendar.MONTH, months)
        if (days != 0) c.add(Calendar.DAY_OF_MONTH, days)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.time)
    }

    private fun periods(): List<IntRange> {
        val current = Calendar.getInstance().get(Calendar.YEAR)
        val out = ArrayList<IntRange>()
        var start = 1970
        while (start <= current) { out.add(start..minOf(start + 4, current)); start += 5 }
        return out
    }

    /** Новинки фильмов: окно [-26 мес; -40 дней]. */
    private fun movieSort(s: Sort): Sort =
        if (s.id == "first_air_date.desc" || s.id == "release_date.desc")
            Sort("release_date.desc", s.title, "&release_date.gte=${iso(0, -26)}&release_date.lte=${iso(-40, 0)}")
        else s

    /** Новинки сериалов: окно [-18 мес; -10 дней]; «интерес зрителей» (revenue) у сериалов не бывает. */
    private fun tvSort(s: Sort): Sort = when (s.id) {
        "first_air_date.desc" -> Sort(s.id, s.title, "&first_air_date.gte=${iso(0, -18)}&first_air_date.lte=${iso(-10, 0)}")
        "revenue.desc" -> Sort("popularity.desc", s.title)
        else -> s
    }

    // ---- фильтры адреса
    private fun withVotes(url: String, votes: Int) = if (votes > 0) "$url&vote_count.gte=$votes" else url
    private fun withCert(url: String, cert: String) =
        if (cert.isBlank()) url else "$url&certification_country=RU&certification=${enc(cert)}"
    private fun withoutKw(url: String, ids: List<String>) = "$url&without_keywords=${ids.joinToString(",")}"
    private fun kwByLevel(level: Int): List<String> {
        var ids = kwBase
        if (level >= 1) ids = ids + kwAsian
        if (level >= 2) ids = ids + kwAnime
        return ids
    }
    private fun userAge(url: String) = if (prefs.age in listOf("0+", "6+", "12+", "16+", "18+")) withCert(url, prefs.age) else url
    private fun userKeywords(url: String) = withoutKw(url, kwByLevel(prefs.excludeAsian))
    private fun userAll(url: String) = userKeywords(userAge(withVotes(url, prefs.minVotes)))
    private fun userSafe(url: String) = userKeywords(userAge(url))

    // ---- фильтры результатов
    private fun hasCyr(s: String?): Boolean = s != null && s.any { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' || it == 'і' || it == 'ї' || it == 'є' }
    private fun filterCyr(list: List<FeedDto>): List<FeedDto> =
        if (!prefs.cyrillicOnly) list else list.filter { hasCyr(it.title) || hasCyr(it.name) || hasCyr(it.overview) }

    private val asianLang = setOf("ko", "hi", "ta", "te", "ml", "kn", "bn", "mr", "pa", "gu", "ur")
    private val asianCountry = setOf("KR", "IN")

    /** Общий фильтр качества: без корейского/индийского и без малоизвестного (российское не режется). */
    private fun quality(list: List<FeedDto>, keepKorean: Boolean = false): List<FeedDto> {
        val noAsian = prefs.noKoreanIndian
        val obscure = prefs.hideObscure
        if (!noAsian && !obscure) return list
        return list.filter { d ->
            val lang = d.original_language.orEmpty()
            val countries = d.origin_country.orEmpty()
            val russian = lang == "ru" || "RU" in countries
            val blocked = noAsian &&
                ((lang in asianLang && !(keepKorean && lang == "ko")) || countries.any { it in asianCountry && !(keepKorean && it == "KR") })
            val obscureItem = obscure && !russian && (d.popularity ?: Double.MAX_VALUE) < 5.0
            !blocked && !obscureItem
        }
    }

    private fun yearOf(date: String?): Int = date?.takeIf { it.length >= 4 }?.substring(0, 4)?.toIntOrNull() ?: 0

    private fun FeedDto.toItem(isTv: Boolean): FeedItem? {
        val t = (if (isTv) name ?: title else title ?: name)?.takeIf { it.isNotBlank() } ?: return null
        val date = if (isTv) first_air_date ?: release_date else release_date ?: first_air_date
        return FeedItem(id, isTv, t, yearOf(date), poster_path, vote_average ?: 0.0)
    }

    private fun mapList(list: List<FeedDto>, defaultTv: Boolean): List<FeedItem> = list.mapNotNull { d ->
        if (d.poster_path.isNullOrBlank()) null
        else d.toItem(when (d.media_type) { "tv" -> true; "movie" -> false; else -> defaultTv })
    }

    private fun yearRange(isTv: Boolean, from: Int, to: Int): (List<FeedDto>) -> List<FeedDto> = { list ->
        list.filter {
            val y = yearOf(if (isTv) it.first_air_date else it.release_date)
            y in from..to
        }
    }

    // ------------------------------------------------------------------ загрузка рядов

    private suspend fun loadRow(id: String, defaultTv: Boolean, req: RowReq): FeedEntry? {
        val json = getList(req.url) ?: return null
        var list = json.results.orEmpty()
        if (req.cyr) list = filterCyr(list)
        list = quality(list, req.keepKorean)
        req.filter?.let { list = it(list) }
        val items = mapList(list, defaultTv)
        return if (items.size >= 3) FeedEntry.Row(id, req.title, items, more = moreCategory(req.url, req.title)) else null
    }

    /** Из адреса discover-запроса ряда берёт условия «with_…» — по ним строится страница «Ещё». */
    private fun moreCategory(url: String, title: String): FeedCategory? {
        val path = url.substringBefore('?')
        if (!path.startsWith("discover/")) return null
        val type = path.removePrefix("discover/")
        if (type != "movie" && type != "tv") return null
        val keep = listOf("with_genres=", "with_networks=", "with_companies=", "with_origin_country=", "with_keywords=")
        val params = url.substringAfter('?', "").split('&').filter { p -> keep.any { p.startsWith(it) } }
        if (params.isEmpty()) return null
        return FeedCategory(title, listOf(type), params.joinToString("&"))
    }

    // ------------------------------------------------------------------ ряды главной: «Для вас», «Огонь!», «Топ 100»

    /** «Для вас»: рекомендации TMDB к последним просмотренным/избранным названиям (по кругу от каждого названия). */
    fun forYouSpec(titles: List<String>): FeedSpec = FeedSpec("for_you") {
        val seedKeys = HashSet<String>()
        val lists = ArrayList<List<FeedItem>>()
        for (t in titles.take(6)) {
            val hit = getList("search/multi?query=${enc(t)}", 24L * 3600_000)?.results.orEmpty()
                .firstOrNull { it.media_type == "movie" || it.media_type == "tv" } ?: continue
            val isTv = hit.media_type == "tv"
            seedKeys.add((if (isTv) "tv" else "movie") + "_" + hit.id)
            val rec = getList("${if (isTv) "tv" else "movie"}/${hit.id}/recommendations", 24L * 3600_000)?.results.orEmpty()
            lists.add(mapList(quality(rec), isTv))
        }
        val out = ArrayList<FeedItem>()
        val seen = HashSet<String>()
        var i = 0
        while (out.size < 30 && lists.any { i < it.size }) {
            for (l in lists) {
                val x = l.getOrNull(i) ?: continue
                if (x.key !in seedKeys && seen.add(x.key)) out.add(x)
            }
            i++
        }
        if (out.size >= 3) FeedEntry.Row("for_you", "Для вас", out) else null
    }

    /** «Огонь!»: самое популярное за сегодня (фильмы и сериалы вместе). */
    fun fireSpec(): FeedSpec = FeedSpec("fire") {
        val list = quality(getList("trending/all/day", 3L * 3600_000)?.results.orEmpty())
            .filter { it.media_type == "movie" || it.media_type == "tv" }
        val items = mapList(list, false)
        if (items.size >= 3) FeedEntry.Row("fire", "\uD83D\uDD25 Огонь!", items) else null
    }

    /** «Топ 100»: пять страниц top_rated одним рядом; «Ещё» открывает страницу каталога. */
    fun top100Spec(type: String): FeedSpec = FeedSpec("top100_$type") {
        val isTv = type == "tv"
        val all = ArrayList<FeedItem>()
        for (p in 1..5) {
            val json = getList("$type/top_rated?page=$p", 24L * 3600_000) ?: continue
            all += mapList(quality(json.results.orEmpty()), isTv)
        }
        val items = all.distinctBy { it.key }.take(100)
        val title = "Топ 100 · " + if (isTv) "сериалы" else "фильмы"
        if (items.size >= 3) FeedEntry.Row("top100_$type", title, items, more = FeedCategory(title, listOf(type), "", if (isTv) 300 else 1000)) else null
    }

    private fun rowSpec(id: String, defaultTv: Boolean, build: () -> RowReq) = FeedSpec(id) { loadRow(id, defaultTv, build()) }

    /** Ряд из нескольких запросов (поиск по названию франшизы и т. п.), склеенных вместе. */
    private fun mergedSpec(id: String, title: String, reqs: List<Pair<String, Boolean>>, minRating: Double): FeedSpec = FeedSpec(id) {
        val all = ArrayList<FeedItem>()
        for ((url, isTv) in reqs) {
            val json = getList(url) ?: continue
            val list = quality(filterCyr(json.results.orEmpty())).filter { (it.vote_average ?: 0.0) >= minRating }
            all += mapList(list, isTv)
        }
        val items = all.distinctBy { it.key }.sortedByDescending { it.rating }
        if (items.size >= 3) FeedEntry.Row(id, title, items) else null
    }

    private fun trendingSpec(type: String): FeedSpec = FeedSpec("trend_$type") {
        val json = getList("trending/$type/week")
        val list = quality(json?.results.orEmpty()).filter {
            if (type == "movie") (it.original_language ?: "") !in forbiddenLang
            else it.origin_country.orEmpty().none { c -> c in forbiddenCountry }
        }
        val items = mapList(list, type == "tv")
        if (items.size >= 3) FeedEntry.Row("trend_$type", "Тренды недели · " + if (type == "movie") "фильмы" else "сериалы", items) else null
    }

    private fun periodSpec(type: String, genre: NamedId, period: IntRange, safe: (String) -> String): FeedSpec {
        val isTv = type == "tv"
        val field = if (isTv) "first_air_date" else "primary_release_date"
        return rowSpec("period_${type}_${genre.id}_${period.first}", isTv) {
            RowReq(
                safe("discover/$type?with_genres=${genre.id}&sort_by=vote_average.desc&vote_count.gte=100&$field.gte=${period.first}-01-01&$field.lte=${period.last}-12-31"),
                "Топ ${if (isTv) "сериалы" else "фильмы"} (${genre.title}) за ${period.first}–${period.last}",
                filter = yearRange(isTv, period.first, period.last)
            )
        }
    }

    // ---- ключевые слова (id ищется по названию и запоминается)
    private suspend fun keywordId(name: String): Int? {
        keywordIds[name]?.let { return it }
        val id = getList("search/keyword?query=${enc(name)}", 30L * 24 * 3600_000)?.results?.firstOrNull()?.id ?: return null
        keywordIds[name] = id
        return id
    }

    private fun keywordSpec(name: String, title: String, type: String): FeedSpec = FeedSpec("kw_${type}_$name") {
        val kid = keywordId(name)
        if (kid == null) null else {
            val page = 1 + Random.nextInt(3)
            loadRow("kw_${type}_$name", type == "tv",
                RowReq(userAll("discover/$type?with_keywords=$kid&sort_by=popularity.desc&page=$page"),
                    "$title (${if (type == "movie") "фильмы" else "сериалы"})"))
        }
    }

    // ---- актёры
    private suspend fun personEntry(id: String, personId: Int, name: String, russianOnly: Boolean): FeedEntry? {
        val credits = try { limiter.withPermit { api.credits("person/$personId/combined_credits") } }
        catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        val seen = HashSet<String>()
        val minVotes = if (russianOnly) 2 else 20
        var list = credits.cast.orEmpty().filter { m ->
            val key = "${m.media_type}_${m.id}"
            val genres = m.genre_ids.orEmpty()
            val talk = 10767 in genres || 10763 in genres
            when {
                talk || m.backdrop_path.isNullOrBlank() || (m.vote_count ?: 0) <= minVotes -> false
                russianOnly && !isRussianWork(m) -> false
                else -> seen.add(key)
            }
        }
        list = quality(filterCyr(list), keepKorean = false).sortedByDescending { it.release_date ?: it.first_air_date ?: "" }
        val items = mapList(list, false).take(20)
        return if (items.size >= (if (russianOnly) 4 else 6)) FeedEntry.Row(id, name, items, personId) else null
    }

    private fun isRussianWork(d: FeedDto) = d.original_language == "ru" || "RU" in d.origin_country.orEmpty()

    private fun personSpec(person: FeedDto): FeedSpec =
        FeedSpec("person_${person.id}") { personEntry("person_${person.id}", person.id, person.name ?: person.title.orEmpty(), false) }

    private fun russianActorSpec(name: String): FeedSpec = FeedSpec("ractor_$name") {
        val results = getList("search/person?query=${enc(name)}", 30L * 24 * 3600_000)?.results.orEmpty()
            .filter { (it.known_for_department ?: "").equals("Acting", ignoreCase = true) }
        val person = results.firstOrNull { p -> p.known_for.orEmpty().any { isRussianWork(it) } } ?: results.firstOrNull()
        if (person == null) null else personEntry("ractor_$name", person.id, person.name ?: name, true)
    }

    private suspend fun popularPersons(count: Int): List<FeedSpec> {
        val page = 1 + Random.nextInt(3)
        val list = getList("person/popular?page=$page", 24L * 3600_000)?.results.orEmpty().filter { p ->
            (p.known_for_department ?: "").equals("Acting", ignoreCase = true) &&
                p.known_for.orEmpty().any { (it.original_language ?: "") !in forbiddenLang }
        }
        return list.shuffled().take(count).map { personSpec(it) }
    }

    // ---- франшизы
    private fun collectionSpec(query: String): FeedSpec = FeedSpec("coll_$query") {
        val found = getList("search/collection?query=${enc(query)}", 30L * 24 * 3600_000)?.results?.firstOrNull()
        if (found == null) null else {
            val col = try { limiter.withPermit { api.collection("collection/${found.id}") } }
            catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            val parts = col?.parts.orEmpty().filter { !it.poster_path.isNullOrBlank() }
                .sortedBy { it.release_date ?: "9999" }
            val items = mapList(parts, false)
            if (items.size >= 2) FeedEntry.Row("coll_$query", "Коллекция: ${col?.name ?: found.name ?: query}", items) else null
        }
    }

    private fun collections(list: List<String>, count: Int) = list.shuffled().take(count).map { collectionSpec(it) }
    private fun russianActors(count: Int) = config.russianActors.shuffled().take(count).map { russianActorSpec(it) }

    // ------------------------------------------------------------------ плитки

    private fun tileSpecs(): List<FeedSpec> {
        val cfg = config
        fun streamTiles(list: List<NamedId>) = list.map { s ->
            FeedTile("st_${s.id}", s.title, TileKind.STREAMING, "network", s.id, false, false,
                FeedCategory(s.title, listOf("tv"), "with_networks=${s.id}", 50))
        }
        fun studioTiles(group: String) = cfg.studios.filter { it.group == group }.map { s ->
            FeedTile("studio_${s.ids.first()}", s.title, TileKind.STUDIO, "company", s.ids.first(), s.mono, s.light,
                FeedCategory(s.title, s.types, "with_companies=${s.ids.joinToString("|")}", if (s.group == "rus") 10 else null))
        }
        val genreTiles = FeedConfig.TileGenres.map { (id, title, types) ->
            FeedTile("genre_$id", title, TileKind.GENRE, null, null, false, false, FeedCategory(title, types, "with_genres=$id"))
        }
        val out = ArrayList<FeedSpec>()
        fun add(id: String, title: String, tiles: List<FeedTile>) {
            if (tiles.isNotEmpty()) out.add(FeedSpec(id, tile = true) { FeedEntry.Tiles(id, title, tiles) })
        }
        if (prefs.flag("tiles_streaming")) add("tiles_global", "Глобальные стриминги", streamTiles(cfg.tilesGlobal))
        if (prefs.flag("tiles_genres")) add("tiles_genres", "Жанры", genreTiles)
        if (prefs.flag("tiles_streaming")) add("tiles_rus", "Российские стриминги", streamTiles(cfg.tilesRus))
        if (prefs.flag("tiles_studios")) {
            add("tiles_studios", "Киностудии", studioTiles("world"))
            add("tiles_studios_rus", "Российские студии", studioTiles("rus"))
        }
        return out
    }

    /** k случайных позиций в [from; to], никакие две не рядом. */
    private fun spreadPositions(k: Int, from: Int, to: Int): List<Int> {
        if (k <= 0) return emptyList()
        val free = (to - from + 1) - (k - 1)
        if (free < k) return (0 until k).map { from + it * 2 }
        val pool = (0 until free).toList().shuffled().take(k).sorted()
        return pool.mapIndexed { idx, v -> from + v + idx }
    }

    private fun insertTiles(queue: MutableList<FeedSpec>, tiles: List<FeedSpec>) {
        if (tiles.isEmpty()) return
        val shuffled = tiles.shuffled()
        val to = maxOf(20, 2 + 2 * (shuffled.size - 1))
        val positions = spreadPositions(shuffled.size, 2, to)
        shuffled.zip(positions).sortedBy { it.second }.forEach { (spec, pos) -> queue.add(minOf(pos, queue.size), spec) }
    }

    // ------------------------------------------------------------------ режимы

    /** Очередь рядов выбранного режима; ряды грузятся порциями по мере прокрутки. */
    suspend fun buildQueue(mode: FeedMode): List<FeedSpec> = when (mode) {
        FeedMode.MAIN -> buildMain()
        FeedMode.NEW -> buildNew()
        FeedMode.KIDS -> buildKids()
        FeedMode.RUS -> buildRus()
    }

    private suspend fun buildMain(): List<FeedSpec> {
        val cfg = config
        val genres = cfg.genres
        val rusIds = cfg.streamingRus.map { it.id }.toSet()
        val parts = ArrayList<FeedSpec>()

        val services = ArrayList<NamedId>()
        if (prefs.flag("streaming")) services += cfg.streamingGlobal
        if (prefs.flag("streaming_rus")) services += cfg.streamingRus
        for (svc in services) {
            val safe = svc.id in rusIds
            val f: (String) -> String = { u -> if (safe) userSafe(u) else userAll(u) }
            parts += rowSpec("st_${svc.id}_genre", true) {
                val sort = tvSort(pick(sorts)); val g = pick(genres)
                RowReq(f("discover/tv?with_networks=${svc.id}&with_genres=${g.id}&sort_by=${sort.id}${sort.extra}"),
                    "${sort.title} (${g.title}) на ${svc.title}")
            }
            parts += rowSpec("st_${svc.id}", true) {
                val sort = tvSort(pick(sorts))
                RowReq(f("discover/tv?with_networks=${svc.id}&sort_by=${sort.id}${sort.extra}"), "${sort.title} на ${svc.title}")
            }
        }

        val movieRegions = ArrayList<Region?>()
        if (prefs.flag("movies_global")) movieRegions.add(null)
        if (prefs.flag("movies_rus")) movieRegions.add(regionRus)
        val tvRegions = ArrayList<Region?>()
        if (prefs.flag("tv_global")) tvRegions.add(null)
        if (prefs.flag("tv_rus")) tvRegions.add(regionRus)
        if (prefs.flag("tv_kor", false)) tvRegions.add(regionKor)
        if (prefs.flag("tv_tr")) tvRegions.add(regionTr)

        for (genre in genres) {
            for (region in movieRegions) {
                parts += rowSpec("mg_${genre.id}_${region?.country}", false) {
                    val sort = movieSort(pick(sorts))
                    var url = "discover/movie?with_genres=${genre.id}&sort_by=${sort.id}"
                    if (region != null) url += "&with_origin_country=${region.country}"
                    url += sort.extra
                    RowReq(userAll(url), join(sort.title, region?.title, "(${genre.title})"), cyr = region?.ruTitles != true)
                }
            }
            for (region in tvRegions) {
                parts += rowSpec("tg_${genre.id}_${region?.country}", true) {
                    val sort = tvSort(pick(sorts))
                    var url = "discover/tv?with_genres=${genre.id}&sort_by=${sort.id}"
                    if (region != null) url += "&with_origin_country=${region.country}"
                    url += sort.extra
                    RowReq(userAll(url), join(sort.title, region?.title, "сериалы", "(${genre.title})"), cyr = region?.ruTitles != true, keepKorean = region === regionKor)
                }
            }
        }

        val bestTypes = ArrayList<String>()
        if (prefs.flag("top_movie")) bestTypes.add("movie")
        if (prefs.flag("top_tv")) bestTypes.add("tv")
        for (genre in genres) for (type in bestTypes) {
            parts += rowSpec("top_${type}_${genre.id}", type == "tv") {
                RowReq(userSafe("discover/$type?with_genres=${genre.id}&sort_by=vote_average.desc&vote_count.gte=500"),
                    "Топ ${if (type == "movie") "фильмы" else "сериалы"} (${genre.title})")
            }
        }

        val periodTypes = ArrayList<String>()
        if (prefs.flag("period_movie")) periodTypes.add("movie")
        if (prefs.flag("period_tv")) periodTypes.add("tv")
        val allPeriods = periods()
        for (genre in genres) for (period in allPeriods.shuffled().take(2)) for (type in periodTypes) {
            parts += periodSpec(type, genre, period) { u -> userSafe(u) }
        }

        if (prefs.flag("keywords")) {
            keywordRows.shuffled().take(10).forEach { (name, title) ->
                parts += keywordSpec(name, title, if (Random.nextBoolean()) "movie" else "tv")
            }
        }
        if (prefs.flag("collections")) parts += collections(cfg.collections, 10)
        if (prefs.flag("persons_rus")) parts += russianActors(6)
        if (prefs.flag("persons")) parts += popularPersons(8)

        parts.shuffle()
        if (prefs.flag("trending")) {
            parts.add(0, trendingSpec("tv"))
            parts.add(0, trendingSpec("movie"))
        }
        if (prefs.flag("tiles")) insertTiles(parts, tileSpecs())
        return parts
    }

    private fun newFilters(url: String) = withoutKw(withVotes(url, 10), kwAsian)

    private fun buildNew(): List<FeedSpec> {
        val cfg = config
        val parts = ArrayList<FeedSpec>()
        for (genre in cfg.genres) {
            parts += rowSpec("new_m_${genre.id}", false) {
                val s = movieSort(sortNew)
                RowReq(newFilters("discover/movie?with_genres=${genre.id}&sort_by=${s.id}${s.extra}"), "${s.title} (${genre.title})")
            }
            parts += rowSpec("new_t_${genre.id}", true) {
                val s = tvSort(sortNew)
                RowReq(newFilters("discover/tv?with_genres=${genre.id}&sort_by=${s.id}${s.extra}"), "${s.title} сериалы (${genre.title})")
            }
        }
        for (svc in cfg.streamingGlobal) {
            parts += rowSpec("new_s_${svc.id}_g", true) {
                val s = tvSort(sortNew); val g = pick(cfg.genres)
                RowReq(newFilters("discover/tv?with_networks=${svc.id}&with_genres=${g.id}&sort_by=${s.id}${s.extra}"), "${s.title} (${g.title}) на ${svc.title}")
            }
            parts += rowSpec("new_s_${svc.id}", true) {
                val s = tvSort(sortNew)
                RowReq(newFilters("discover/tv?with_networks=${svc.id}&sort_by=${s.id}${s.extra}"), "${s.title} на ${svc.title}")
            }
        }
        return parts.shuffled()
    }

    private fun kidsFilters(url: String) = withoutKw(withCert(withVotes(url, 5), "6+"), kwBase + kwAsian)
    private fun kidsSafe(url: String) = withoutKw(withCert(url, "6+"), kwBase + kwAsian)

    private fun buildKids(): List<FeedSpec> {
        val cfg = config
        val parts = ArrayList<FeedSpec>()
        val genres = cfg.genres.filter { it.id in kidsGenreIds }.ifEmpty { cfg.genres }
        val today = iso(0, 0)

        for (svc in cfg.streamingKids) {
            parts += rowSpec("kids_s_${svc.id}_g", true) {
                val s = pick(sorts).let { tvSort(it) }; val g = pick(genres)
                RowReq(kidsFilters("discover/tv?with_networks=${svc.id}&with_genres=${g.id}&sort_by=${s.id}${s.extra}&air_date.lte=$today"),
                    "${s.title} (${g.title}) на ${svc.title}")
            }
            parts += rowSpec("kids_s_${svc.id}", true) {
                val s = tvSort(pick(sorts))
                RowReq(kidsFilters("discover/tv?with_networks=${svc.id}&sort_by=${s.id}${s.extra}&air_date.lte=$today"), "${s.title} на ${svc.title}")
            }
        }
        for (genre in genres) {
            for (rus in listOf(false, true)) {
                parts += rowSpec("kids_m_${genre.id}_$rus", false) {
                    val s = movieSort(pick(sorts))
                    var url = "discover/movie?with_genres=${genre.id}&sort_by=${s.id}"
                    if (rus) url += "&with_original_language=ru" + (if (s.id == "release_date.desc") "&region=RU" else "")
                    RowReq(kidsFilters(url + s.extra), "${s.title}${if (rus) " — российские" else ""} (${genre.title})", cyr = !rus)
                }
                parts += rowSpec("kids_t_${genre.id}_$rus", true) {
                    val s = tvSort(pick(sorts))
                    var url = "discover/tv?with_genres=${genre.id}&sort_by=${s.id}"
                    if (rus) url += "&with_origin_country=RU"
                    RowReq(kidsFilters(url + s.extra), "${s.title}${if (rus) " — российские" else ""} сериалы (${genre.title})", cyr = !rus)
                }
                for (type in listOf("movie", "tv")) {
                    parts += rowSpec("kids_top_${type}_${genre.id}_$rus", type == "tv") {
                        var url = "discover/$type?with_genres=${genre.id}&sort_by=vote_average.desc&vote_count.gte=200"
                        if (rus) url += "&with_origin_country=RU"
                        RowReq(kidsSafe(url), (if (rus) "Русское " else "") + "Топ ${if (type == "movie") "фильмы" else "сериалы"} (${genre.title})")
                    }
                }
            }
            val period = pick(periods())
            parts += periodSpec("movie", genre, period) { u -> kidsSafe(u) }
            parts += periodSpec("tv", genre, period) { u -> kidsSafe(u) }
        }
        for (base in sorts) for (rus in listOf(false, true)) {
            parts += rowSpec("kids_anim_${base.id}_$rus", false) {
                val s = movieSort(base)
                var url = "discover/movie?with_genres=16,10751&sort_by=${s.id}"
                if (rus) url += "&with_original_language=ru" + (if (s.id == "release_date.desc") "&region=RU" else "")
                RowReq(kidsFilters(url + s.extra), "${s.title}${if (rus) " — российские" else ""} (анимация, детское)")
            }
        }
        for (kw in cfg.kidsKeywords) {
            parts += mergedSpec("kids_kw_$kw", kw, listOf(
                kidsFilters("search/movie?query=${enc(kw)}") to false,
                kidsFilters("search/tv?query=${enc(kw)}") to true
            ), 6.1)
        }
        for (studio in cfg.kidsStudios) for (type in listOf("movie", "tv")) {
            parts += rowSpec("kids_studio_${studio.id}_$type", type == "tv") {
                RowReq(withoutKw("discover/$type?with_companies=${studio.id}&sort_by=vote_average.desc", kwBase + kwAsian),
                    "${if (type == "movie") "Фильмы" else "Сериалы"} от ${studio.title}")
            }
        }
        parts += mergedSpec("kids_nick", "Nickelodeon", listOf(
            kidsFilters("discover/movie?with_companies=4") to false,
            kidsFilters("discover/tv?with_networks=13") to true
        ), 0.0)
        parts += collections(cfg.collectionsKids, 10)
        return parts.shuffled()
    }

    private fun rusFilters(url: String) = withoutKw(url, kwBase)

    private fun buildRus(): List<FeedSpec> {
        val cfg = config
        val parts = ArrayList<FeedSpec>()
        for (svc in cfg.streamingRus) {
            parts += rowSpec("rus_s_${svc.id}_g", true) {
                val s = tvSort(sortNew); val g = pick(cfg.genres)
                RowReq(rusFilters("discover/tv?with_networks=${svc.id}&with_genres=${g.id}&sort_by=${s.id}${s.extra}"), "${s.title} (${g.title}) на ${svc.title}")
            }
            parts += rowSpec("rus_s_${svc.id}", true) {
                val s = tvSort(sortNew)
                RowReq(rusFilters("discover/tv?with_networks=${svc.id}&sort_by=${s.id}${s.extra}"), "${s.title} на ${svc.title}")
            }
        }
        for (genre in cfg.genres) {
            parts += rowSpec("rus_m_${genre.id}", false) {
                val s = movieSort(sortNew)
                RowReq(withVotes(rusFilters("discover/movie?with_genres=${genre.id}&sort_by=${s.id}${s.extra}&with_origin_country=RU"), 2),
                    "${s.title} российские (${genre.title})", cyr = false)
            }
            parts += rowSpec("rus_t_${genre.id}", true) {
                val s = tvSort(sortNew)
                RowReq(rusFilters("discover/tv?with_genres=${genre.id}&sort_by=${s.id}&with_origin_country=RU${s.extra}"),
                    "${s.title} российские сериалы (${genre.title})", cyr = false)
            }
        }
        val all = parts.shuffled().toMutableList()
        all += russianActors(9)
        all += collections(cfg.collectionsRus, 10)
        return all.shuffled()
    }

    // ------------------------------------------------------------------ страница каталога (плитки)

    fun sortsFor(type: String): List<FeedSort> = FeedSorts.filter { !it.movieOnly || type == "movie" }

    private fun sortUrl(type: String, filter: String, key: String, ratingVotes: Int?): String {
        val field = if (type == "movie") "primary_release_date" else "first_air_date"
        var url = "discover/$type?$filter"
        when (key) {
            "new" -> url += "&sort_by=$field.desc&$field.gte=${if (type == "movie") iso(0, -26) else iso(0, -18)}" +
                "&$field.lte=${if (type == "movie") iso(-40, 0) else iso(-10, 0)}&vote_count.gte=5"
            "popular" -> url += "&sort_by=popularity.desc&vote_count.gte=10"
            "rating" -> url += "&sort_by=vote_average.desc&vote_count.gte=${ratingVotes ?: if (type == "movie") 300 else 100}"
            "votes" -> url += "&sort_by=vote_count.desc"
            "revenue" -> url += "&sort_by=revenue.desc"
        }
        return userKeywords(url)
    }

    suspend fun categoryPage(category: FeedCategory, type: String, sortKey: String, page: Int): FeedPage? {
        val json = getList(sortUrl(type, category.filter, sortKey, category.ratingVotes) + "&page=$page") ?: return null
        return FeedPage(mapList(quality(json.results.orEmpty()), type == "tv"), (json.total_pages ?: 1).coerceIn(1, 500))
    }

    /** Адрес логотипа сети/студии. Пустая строка в кеше — логотипа нет, рисуем название. */
    suspend fun logoUrl(kind: String, id: Int): String? {
        val key = "$kind/$id"
        logoCache[key]?.let { return it.ifEmpty { null } }
        val path = try { limiter.withPermit { api.logo("$kind/$id") }.logo_path }
        catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        val url = if (path.isNullOrBlank()) "" else "https://image.tmdb.org/t/p/w300$path"
        logoCache[key] = url
        return url.ifEmpty { null }
    }
}
