package com.platinum.ott.presentation.screens.feed

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.platinum.ott.core.SessionGraph
import com.platinum.ott.feed.FeedCategory
import com.platinum.ott.feed.FeedEntry
import com.platinum.ott.feed.FeedItem
import com.platinum.ott.feed.FeedMode
import com.platinum.ott.feed.FeedSort
import com.platinum.ott.feed.FeedSpec
import com.platinum.ott.feed.FeedTile
import com.platinum.ott.feed.TileKind
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Размер порции: сколько рядов запрашиваем за раз (как partNext в SURS). */
private const val PORTION = 9
private const val FAIL_COOLDOWN_MS = 60_000L

/** Сколько рядов ленты грузится одновременно: без ограничения порция из 9 рядов (×до 6 порций) давала всплеск запросов TMDB и ошибки 429. */
private const val ROW_LOAD_PARALLEL = 3

@HiltViewModel
class FeedViewModel @Inject constructor(private val graph: SessionGraph) : ViewModel() {
    private val repo get() = graph.feedRepository
    val prefs get() = graph.feedPreferences

    private val _entries = MutableStateFlow<List<FeedEntry>>(emptyList())
    val entries: StateFlow<List<FeedEntry>> = _entries

    /** true — идёт первая загрузка (экран пуст). */
    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading

    private val _loadingMore = MutableStateFlow(false)
    val loadingMore: StateFlow<Boolean> = _loadingMore

    private val _mode = MutableStateFlow(graph.feedPreferences.mode)
    val mode: StateFlow<FeedMode> = _mode

    private val queue = ArrayDeque<FeedSpec>()
    private var job: Job? = null
    private var started = false
    private val seenTitles = HashSet<String>()

    /** Первое открытие: грузит ленту один раз за жизнь ViewModel (повторный заход на вкладку не перегружает). */
    fun ensureStarted() {
        if (started) return
        started = true
        reload()
    }

    /** Единая главная: первый заход всегда начинает с режима «Основная»; повторный заход (возврат с экрана фильма) ничего не перегружает. */
    fun startHome() {
        if (started) return
        started = true
        prefs.mode = FeedMode.MAIN
        _mode.value = FeedMode.MAIN
        reload()
    }

    fun setMode(m: FeedMode) {
        if (m == _mode.value && _entries.value.isNotEmpty()) return
        prefs.mode = m
        _mode.value = m
        reload()
    }

    /**
     * «Обновить»: пересобирает ленту, но прежние ряды остаются на экране, пока не придёт первая свежая порция —
     * тогда список заменяется разом. Не загрузилось ничего (нет сети) — остаётся то, что было.
     */
    fun refresh() = reload(keepOld = true)

    /** Заново собирает очередь рядов (смена режима, настроек) — тут старое показывать нельзя, оно уже не подходит. */
    fun reload() = reload(keepOld = false)

    private fun reload(keepOld: Boolean) {
        job?.cancel()
        queue.clear()
        seenTitles.clear()
        replacePending = keepOld && _entries.value.isNotEmpty()
        if (!replacePending) _entries.value = emptyList()
        _loading.value = !replacePending
        _loadingMore.value = false
        job = viewModelScope.launch {
            try {
                repo.refreshConfigIfConnected()
                queue.addAll(repo.buildQueue(_mode.value))
                if (_mode.value == FeedMode.MAIN) insertHomeRows()
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            loadPortions(minRows = 4)
            replacePending = false // ничего не загрузилось — оставляем прежнее
            _loading.value = false
        }
    }

    /** true — на экране прежние ряды, первая свежая порция заменит их целиком. */
    private var replacePending = false

    /** Заголовки последних просмотренных и избранных — основа ряда «Для вас». */
    private suspend fun seedTitles(): List<String> {
        val hist = try { graph.watchHistoryUseCase.getRecentDeduped(8).first() } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        val fav = try { graph.favoritesUseCase.getAllFavorites().first() } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        // Запись истории сериала называется «Сериал — Серия»: для рекомендаций нужно название самого сериала.
        return (hist.map { if (it.seriesId != null) it.title.substringBefore(" — ") else it.title } + fav.map { it.title })
            .map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(6)
    }

    /** Ряды единой главной поверх обычной ленты: «Для вас», «Огонь!», «Топ 100» (в ритме SURS). */
    private suspend fun insertHomeRows() {
        val seeds = seedTitles()
        // Вставляем с конца к началу, чтобы индексы не сдвигали друг друга.
        queue.add(minOf(14, queue.size), repo.top100Spec("tv"))
        queue.add(minOf(9, queue.size), repo.top100Spec("movie"))
        queue.add(minOf(5, queue.size), repo.fireSpec())
        if (seeds.isNotEmpty()) queue.add(minOf(3, queue.size), repo.forYouSpec(seeds))
    }

    /** Плитки стриминговых сервисов для раздела «Стриминги» на главной. */
    fun streamingTiles(): List<FeedTile> {
        val cfg = repo.config
        return (cfg.tilesGlobal + cfg.tilesRus).map { s ->
            FeedTile("st_${s.id}", s.title, TileKind.STREAMING, "network", s.id, false, false,
                FeedCategory(s.title, listOf("tv"), "with_networks=${s.id}", 50))
        }
    }

    /** Подгрузка следующей порции при прокрутке к концу. */
    fun loadMore() {
        if (_loading.value || _loadingMore.value || queue.isEmpty()) return
        _loadingMore.value = true
        job = viewModelScope.launch {
            try { loadPortions(minRows = 3) } finally { _loadingMore.value = false }
        }
    }

    /** Берёт порции по [PORTION] рядов, пока не наберётся хотя бы minRows карточечных рядов или очередь не кончится. */
    private suspend fun loadPortions(minRows: Int) {
        var gotRows = 0
        var guard = 0
        while (queue.isNotEmpty() && gotRows < minRows && guard < 6) {
            guard++
            val portion = ArrayList<FeedSpec>()
            while (portion.size < PORTION && queue.isNotEmpty()) portion.add(queue.removeFirst())
            val loaded: List<FeedEntry?> = try {
                val limiter = Semaphore(ROW_LOAD_PARALLEL)
                coroutineScope { portion.map { spec -> async { limiter.withPermit { try { spec.load() } catch (e: CancellationException) { throw e } catch (_: Exception) { null } } } }.awaitAll() }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
            val fresh = ArrayList<FeedEntry>()
            for (e in loaded) {
                if (e == null) continue
                if (e is FeedEntry.Row) {
                    // Одинаковые по названию ряды (разные запросы дали одну и ту же подборку) не дублируем.
                    if (!seenTitles.add(e.title)) continue
                    gotRows++
                }
                fresh.add(e)
            }
            if (fresh.isNotEmpty()) {
                _entries.value = if (replacePending) fresh else _entries.value + fresh
                replacePending = false
            }
        }
    }

    /**
     * Наличие карточки TMDB в каталоге: ключ — [FeedItem.key], значение — id в каталоге или "" (проверено, в каталоге нет).
     * Нет ключа — ещё не проверяли. Состояние Compose: карточка перерисовывается сама, когда ответ готов.
     */
    val catalog = mutableStateMapOf<String, String>()
    private val checking = HashSet<String>()
    private val checkLimiter = Semaphore(3)
    /** Неудачные проверки (сеть, пустой ответ): не пытаемся снова минуту — иначе прокрутка туда-обратно сыплет запросами. */
    private val failedAt = HashMap<String, Long>()
    private val lookupCache get() = prefs.lookups

    override fun onCleared() { lookupCache.flush(); super.onCleared() }

    /** Лениво проверяет одну карточку (зовётся, когда она попала в видимую область ряда); повторно не спрашивает. */
    fun checkCatalog(item: FeedItem) {
        if (catalog.containsKey(item.key)) return
        lookupCache.get(item.key)?.let { catalog[item.key] = it; return }
        val failed = failedAt[item.key]
        if (failed != null && System.currentTimeMillis() - failed < FAIL_COOLDOWN_MS) return
        if (!checking.add(item.key)) return
        viewModelScope.launch {
            try {
                val r = checkLimiter.withPermit { lookup(item) }
                if (r != null) { catalog[item.key] = r; lookupCache.put(item.key, r) }
                else failedAt[item.key] = System.currentTimeMillis()
            } finally { checking.remove(item.key) }
        }
    }

    /** id в каталоге / "" — в каталоге нет / null — не удалось узнать (сеть, нет года): ничего не запоминаем. */
    private suspend fun lookup(item: FeedItem): String? {
        if (item.year <= 0) return null
        val results = try { graph.searchMoviesUseCase.execute(item.title).getOrNull() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            ?: return null
        return results.firstOrNull { it.year == item.year }?.id
            ?: results.firstOrNull { kotlin.math.abs(it.year - item.year) <= 1 }?.id
            ?: ""
    }

    /** Нажатие на карточку: id из каталога (по названию и году) или null — тогда открывается карточка TMDB без «Смотреть». */
    suspend fun resolve(item: FeedItem): String? {
        catalog[item.key]?.let { return it.ifEmpty { null } }
        lookupCache.get(item.key)?.let { catalog[item.key] = it; return it.ifEmpty { null } }
        val r = lookup(item)
        if (r != null) { catalog[item.key] = r; lookupCache.put(item.key, r) }
        return r?.ifEmpty { null }
    }

    suspend fun logoUrl(kind: String, id: Int): String? = repo.logoUrl(kind, id)

    // ---- подключение набора
    suspend fun connect(url: String): Result<String> {
        val r = repo.connectConfig(url)
        return r
    }
    fun disconnect() = repo.disconnectConfig()
    val connectedUrl: String get() = prefs.configUrl
    fun resetPrefs() = prefs.resetAll()
}

/** Страница каталога из плитки (стриминг/жанр/студия): кнопки сортировки и типа, страницы по прокрутке. */
@HiltViewModel
class FeedCategoryViewModel @Inject constructor(
    private val graph: SessionGraph,
    saved: SavedStateHandle
) : ViewModel() {
    val category = FeedCategory(
        title = saved.get<String>("title").orEmpty(),
        types = saved.get<String>("types").orEmpty().split(',').filter { it == "movie" || it == "tv" }.ifEmpty { listOf("movie", "tv") },
        filter = saved.get<String>("filter").orEmpty(),
        ratingVotes = saved.get<Int>("votes")?.takeIf { it > 0 }
    )

    private val _type = MutableStateFlow(category.types.first())
    val type: StateFlow<String> = _type
    private val _sort = MutableStateFlow("popular")
    val sort: StateFlow<String> = _sort
    private val _items = MutableStateFlow<List<FeedItem>>(emptyList())
    val items: StateFlow<List<FeedItem>> = _items
    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading
    private val _error = MutableStateFlow(false)
    val error: StateFlow<Boolean> = _error

    private var page = 0
    private var totalPages = 1
    private var job: Job? = null

    init { reload() }

    fun sorts(): List<FeedSort> = graph.feedRepository.sortsFor(_type.value)

    fun setType(t: String) {
        if (t == _type.value) return
        _type.value = t
        if (graph.feedRepository.sortsFor(t).none { it.key == _sort.value }) _sort.value = "popular"
        reload()
    }

    fun setSort(key: String) {
        if (key == _sort.value) return
        _sort.value = key
        reload()
    }

    fun reload() {
        job?.cancel()
        job = null
        page = 0; totalPages = 1
        _items.value = emptyList()
        _error.value = false
        _loading.value = true
        loadMore()
    }

    fun loadMore() {
        if (job?.isActive == true) return
        if (page >= totalPages) { _loading.value = false; return }
        val next = page + 1
        job = viewModelScope.launch {
            _loading.value = true
            val res = graph.feedRepository.categoryPage(category, _type.value, _sort.value, next)
            if (res == null) { _error.value = _items.value.isEmpty() }
            else {
                page = next; totalPages = res.totalPages
                val known = _items.value.map { it.key }.toHashSet()
                _items.value = _items.value + res.items.filter { known.add(it.key) }
            }
            _loading.value = false
        }
    }

    suspend fun resolve(item: FeedItem): String? {
        val results = try { graph.searchMoviesUseCase.execute(item.title).getOrNull() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            ?: return null
        if (item.year <= 0) return null
        return results.firstOrNull { it.year == item.year }?.id
            ?: results.firstOrNull { kotlin.math.abs(it.year - item.year) <= 1 }?.id
    }
}
