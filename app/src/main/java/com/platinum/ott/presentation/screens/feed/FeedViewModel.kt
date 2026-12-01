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
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Размер порции: сколько рядов запрашиваем за раз (как partNext в SURS). */
private const val PORTION = 9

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

    fun setMode(m: FeedMode) {
        if (m == _mode.value && _entries.value.isNotEmpty()) return
        prefs.mode = m
        _mode.value = m
        reload()
    }

    /** Заново собирает очередь рядов (смена режима, настроек, «обновить»). */
    fun reload() {
        job?.cancel()
        queue.clear()
        seenTitles.clear()
        _entries.value = emptyList()
        _loading.value = true
        _loadingMore.value = false
        job = viewModelScope.launch {
            try {
                repo.refreshConfigIfConnected()
                queue.addAll(repo.buildQueue(_mode.value))
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            loadPortions(minRows = 4)
            _loading.value = false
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
                coroutineScope { portion.map { spec -> async { try { spec.load() } catch (e: CancellationException) { throw e } catch (_: Exception) { null } } }.awaitAll() }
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
            if (fresh.isNotEmpty()) _entries.value = _entries.value + fresh
        }
    }

    /** Нажатие на карточку: ищем в каталоге по названию и году; нет — карточка из TMDB. */
    suspend fun resolve(item: FeedItem): String? {
        val results = try { graph.searchMoviesUseCase.execute(item.title).getOrNull() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            ?: return null
        if (item.year <= 0) return null
        return results.firstOrNull { it.year == item.year }?.id
            ?: results.firstOrNull { kotlin.math.abs(it.year - item.year) <= 1 }?.id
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
