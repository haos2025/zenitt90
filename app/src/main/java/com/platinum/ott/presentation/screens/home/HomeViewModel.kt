package com.platinum.ott.presentation.screens.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.platinum.ott.core.SessionGraph
import com.platinum.ott.core.platform.TmdbImage
import com.platinum.ott.data.local.entity.WatchHistoryEntity
import com.platinum.ott.domain.model.CatalogPage
import com.platinum.ott.domain.model.Movie
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Дополнительный каталог на главной: его настройки, загруженные тайтлы первой страницы, ошибка и признак загрузки. */
data class ExtraCatalogData(
    val config: com.platinum.ott.data.repository.WebCatalogConfig,
    val movies: List<Movie> = emptyList(),
    val error: String? = null,
    val loading: Boolean = false
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    sessionGraph: SessionGraph
) : ViewModel() {
    private val getCatalog = sessionGraph.getCatalogUseCase
    private val getPlaylistCatalog = sessionGraph.getPlaylistCatalogUseCase
    // Настройки веб-архива (Источники → Веб-архив): включён ли, какие ряды и жанры показывать.
    private val webStore = sessionGraph.webCatalogStore
    val webCatalog: StateFlow<com.platinum.ott.data.repository.WebCatalogConfig> = webStore.state
    private val catalogHub = sessionGraph.catalogHub

    // Дополнительные каталоги: каждый грузится сам по себе (первая страница), сбой одного не трогает остальные.
    private val extraLoaded = MutableStateFlow<Map<String, ExtraCatalogData>>(emptyMap())
    val extraCatalogs: StateFlow<List<ExtraCatalogData>> =
        kotlinx.coroutines.flow.combine(webStore.catalogs, extraLoaded) { cfgs, loaded ->
            cfgs.drop(1).map { cfg ->
                val l = loaded[cfg.id]
                ExtraCatalogData(cfg, l?.movies.orEmpty(), l?.error, l?.loading ?: false)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val tmdbRepository = sessionGraph.tmdbRepository
    private val watchHistoryUseCase = sessionGraph.watchHistoryUseCase
    private val favoritesUseCase = sessionGraph.favoritesUseCase
    private val seriesTrackerUseCase = sessionGraph.seriesTrackerUseCase
    private val _uiState = MutableStateFlow<HomeUiState>(HomeUiState.Loading)
    val uiState: StateFlow<HomeUiState> = _uiState

    // До 100 записей без каналов: ряд делится на «Продолжить просмотр» (каталог) и «Продолжить из плейлиста»,
    // каждый потом обрезается отдельно (см. buildHomeBlocks) — один не вытесняет другой.
    // Решение 2 (PROMPT_HOME_FEED_REDESIGN.md) — «Продолжить просмотр»
    // переиспользует уже готовую группировку серий сериала в одну запись
    // (WatchHistoryUseCase.getRecentDeduped(), вынесена туда из
    // HistoryViewModel специально ради этого — см. WatchHistoryUseCase.kt),
    // а не изобретает вторую копию того же алгоритма. Живёт отдельным
    // потоком, а не частью HomeUiState.Success — история просмотра должна
    // обновляться сама по себе (например, сразу после выхода из плеера),
    // не только при повторной loadCatalog().
    val continueWatching: StateFlow<List<WatchHistoryEntity>> =
        watchHistoryUseCase.getRecentDedupedNoChannels(100)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // НОВОЕ (Home-полоса вместо HeroBanner, "Вариант 2" — с блоком "Новая
    // серия"): см. SeriesTrackerUseCase.getRecentlyAired()/
    // SeriesScheduleDao.getMostRecentlyAired().
    val recentlyAiredEpisode: StateFlow<com.platinum.ott.data.local.entity.SeriesScheduleEntity?> =
        seriesTrackerUseCase.getRecentlyAired()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // Ряд «Выходы эпизодов» единой главной: расписание из локальной таблицы (серии избранных сериалов).
    val episodeSchedule: StateFlow<List<com.platinum.ott.data.local.entity.SeriesScheduleEntity>> =
        seriesTrackerUseCase.getEpisodeWindow()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Решение 3 — персонализация по жанрам без ML: простой счётчик, какие
    // жанры чаще встречаются в истории просмотра/избранном пользователя,
    // такие жанровые ряды идут выше остальных (см. сортировку grouped в
    // HomeScreen.kt). Пересчитывается один раз на загрузку ленты
    // (loadCatalog()), не на каждую рекомпозицию — см. computeGenrePriority.
    var genrePriority: Map<String, Int> by mutableStateOf(emptyMap())
        private set

    // Настройки показа плейлистов на главной (Мой плейлист → Настройки на главной) и названия включённых источников
    // по порядку приоритета — ряды плейлиста подписываются именем источника, когда их больше одного.
    val homeSettings: StateFlow<Map<String, com.platinum.ott.data.repository.SourceHomeSettings>> = sessionGraph.homeSourceStore.state
    private val playlistSourceRepository = sessionGraph.playlistSourceRepository
    var sourceLabels: Map<String, String> by mutableStateOf(emptyMap())
        private set

    // ROADMAP.md п.11 (TMDB-постеры в сетке каталога) — раньше сознательно
    // не делалось: 30-50 карточек одновременно на экране означало бы TMDB-
    // запрос на каждую разом. LazyRow/LazyColumn в CatalogRow.kt/
    // PhoneCatalogRow.kt и так композируют только карточки рядом с
    // видимой областью (плюс небольшой запас на прокрутку) — LaunchedEffect
    // внутри самого элемента списка (см. CatalogRow.kt) де-факто и есть
    // "загрузка под видимые карточки" без отдельной системы отслеживания
    // видимости. Держим как SnapshotStateMap (не StateFlow<Map<>>), чтобы
    // разрешение ОДНОГО постера рекомпозировало только его карточку, а не
    // весь список — TmdbRepository.getMetadata() уже кэширует результат в
    // Room на 24ч (см. TmdbRepositoryImpl), это только сессионный кэш
    // поверх него, чтобы не перезапускать корутину на каждую рекомпозицию.
    val resolvedPosters = mutableStateMapOf<String, String>()

    // п.10: для досмотренной серии в «Продолжить» показываем следующую. contentId завершённой серии → запись про
    // следующую серию (null — серии кончились, карточка из ряда убирается). Нет ключа — не выяснено (оставляем как есть).
    private val _nextEpisodes = MutableStateFlow<Map<String, WatchHistoryEntity?>>(emptyMap())
    val nextEpisodes: StateFlow<Map<String, WatchHistoryEntity?>> = _nextEpisodes
    private val nextChecked = HashSet<String>()
    private val episodesRepo = sessionGraph.playlistRepository

    fun resolveNextEpisodes(entries: List<WatchHistoryEntity>) {
        val todo = entries.filter { it.completed && it.seriesId != null && nextChecked.add(it.contentId) }
        if (todo.isEmpty()) return
        viewModelScope.launch {
            val found = HashMap<String, WatchHistoryEntity?>()
            for (e in todo) {
                val episodes = try { episodesRepo.getEpisodesForSeries(e.seriesId!!) } catch (_: Exception) { emptyList() }
                val idx = episodes.indexOfFirst { it.id == e.contentId }
                if (idx < 0) continue // серия не из плейлиста (или каталога нет) — не знаем, оставляем как есть
                val next = episodes.getOrNull(idx + 1)
                found[e.contentId] = next?.let {
                    WatchHistoryEntity(
                        contentId = it.id, title = it.title, poster = it.poster.ifBlank { e.poster },
                        positionMs = 0, durationMs = 0, watchedAt = e.watchedAt, completed = false, seriesId = e.seriesId
                    )
                }
            }
            if (found.isNotEmpty()) _nextEpisodes.update { it + found }
        }
    }
    // id → момент последней попытки: неудачу (сеть, TMDB не нашёл) повторяем не раньше чем через POSTER_RETRY_MS,
    // а не «до перезапуска приложения».
    private val posterAttempted = HashMap<String, Long>()
    private val posterDisk = sessionGraph.feedPreferences.posterUrls

    /**
     * Подкладывает в [resolvedPosters] адреса, найденные раньше и сохранённые на диске, ДО публикации списка:
     * первый кадр сразу рисует итоговый постер, а не картинку источника, которая через секунду сменится.
     */
    private fun seedPosters(movies: List<Movie>) {
        for (m in movies) {
            if (resolvedPosters.containsKey(m.id)) continue
            if (!com.platinum.ott.domain.ContentIdKind.isZenithBackendContent(m.id)) continue
            posterDisk.get(m.id)?.let { resolvedPosters[m.id] = it }
        }
    }

    override fun onCleared() {
        posterDisk.flush()
        super.onCleared()
    }

    // TMDB-постеры ищем только для контента zenith-backend (ContentIdKind.isZenithBackendContent): плейлист
    // (m3u_/xt_) — собственные каналы/фильмы пользователя, поиск по их названиям дал бы случайные совпадения.

    fun resolvePosterIfNeeded(movie: Movie, targetWidthPx: Int) {
        // ФИКС (аудит): вынесено в ContentIdKind.kt — тот же чек теперь
        // используется и в DetailViewModel/SeriesTrackerUseCase, чтобы не
        // держать одну и ту же логику в четырёх местах по отдельности.
        if (!com.platinum.ott.domain.ContentIdKind.isZenithBackendContent(movie.id)) return
        if (resolvedPosters.containsKey(movie.id)) return
        val now = System.currentTimeMillis()
        val last = posterAttempted[movie.id]
        if (last != null && now - last < POSTER_RETRY_MS) return // недавно пробовали — не повторяем на каждую рекомпозицию
        posterAttempted[movie.id] = now
        viewModelScope.launch {
            val meta = try { tmdbRepository.getMetadata(movie.id, movie.title, movie.year).getOrNull() } catch (_: Exception) { null }
            val url = meta?.posterPath?.let { TmdbImage.posterUrl(it, targetWidthPx) }
            if (url != null) {
                resolvedPosters[movie.id] = url
                posterDisk.put(movie.id, url)
            }
        }
    }

    // Плейлист подмешивается только на первую загрузку (loadCatalog) —
    // loadMore() дальше дозаписывает только страницы backend, не трогая
    // эту часть списка повторно на каждый вызов.
    private var cachedPlaylistMovies: List<Movie> = emptyList()

    companion object {
        private const val POSTER_RETRY_MS = 5 * 60 * 1000L
        @Volatile private var lastSuccess: HomeUiState.Success? = null
        // Подпись набора источников, при котором снят lastSuccess: сменились источники или настройки каталога —
        // сохранённый экран уже не про них и повторно не показывается.
        @Volatile private var lastSuccessSig: String? = null
    }

    // Текущая загрузка и «поколение»: новый loadCatalog() отменяет прежний и подгрузку страницы, а запоздавший
    // ответ loadMore() от прошлого поколения игнорируется — он не может дописать страницу в уже заменённый список.
    private var loadJob: Job? = null
    private var moreJob: Job? = null
    @Volatile private var generation = 0

    init {
        loadCatalog()
        // Время холодного старта до первой ленты — в журнал («Скорость»), заодно reportFullyDrawn() для системы.
        viewModelScope.launch {
            _uiState.first { it is HomeUiState.Success }
            com.platinum.ott.core.PerfMonitor.homeReady()
        }
    }

    // Веб-архив включили/выключили, сменили тип, адрес или ряды — каталог перезагружается сразу, без перезапуска.
    init {
        viewModelScope.launch {
            webStore.state.map { c -> listOf(c.enabled, c.showOnHome, c.type, c.url, c.feedUrl, c.perRow, c.rows) }.distinctUntilChanged().drop(1).collect {
                lastSuccess = null
                loadCatalog()
            }
        }
        // Дополнительные каталоги: перезагрузка при добавлении/удалении, включении, смене источника.
        viewModelScope.launch {
            webStore.catalogs
                .map { list -> list.drop(1).map { c -> listOf(c.id, c.enabled && c.showOnHome, c.type, c.url, c.feedUrl, c.perRow, c.rows) } }
                .distinctUntilChanged()
                .collectLatest { loadExtrasNow() }
        }
    }

    /** Загружает первую страницу каждого включённого дополнительного каталога (и «Повторить» после ошибки). */
    fun loadExtras() {
        viewModelScope.launch { loadExtrasNow() }
    }

    private suspend fun loadExtrasNow() = kotlinx.coroutines.coroutineScope {
        val targets = webStore.extras().filter { it.enabled && it.showOnHome && it.isConfigured }
        // Удалённые и выключенные каталоги больше не держим в памяти.
        extraLoaded.update { m -> m.filterKeys { id -> targets.any { it.id == id } } }
        targets.map { cfg ->
            async {
                extraLoaded.update { m -> m + (cfg.id to ExtraCatalogData(cfg, m[cfg.id]?.movies.orEmpty(), null, true)) }
                catalogHub.loadHome(cfg)
                    .onSuccess { list ->
                        webStore.noteGenres(cfg.id, list.map { it.genre.ifBlank { "Каталог" } })
                        extraLoaded.update { m -> m + (cfg.id to ExtraCatalogData(cfg, list.distinctBy { it.id })) }
                    }
                    .onFailure { e ->
                        extraLoaded.update { m -> m + (cfg.id to ExtraCatalogData(cfg, m[cfg.id]?.movies.orEmpty(), com.platinum.ott.data.catalog.CatalogErrors.describe(e))) }
                    }
            }
        }.forEach { it.await() }
    }

    fun loadCatalog(page: Int = 1) {
        loadJob?.cancel()
        moreJob?.cancel()
        generation++
        loadJob = viewModelScope.launch {
            // Повторный заход на главную: сразу показываем последний удачный каталог (в памяти процесса),
            // а обновление идёт в фоне — без вечной «загрузки», если backend спит или отвечает медленно.
            val srcs = try { playlistSourceRepository.getAll().filter { it.enabled } } catch (_: Exception) { null }
            if (srcs != null) sourceLabels = srcs.associate { it.id to it.label }
            val cfgNow = webStore.state.value
            val sig = listOf(
                cfgNow.enabled, cfgNow.showOnHome, cfgNow.type, cfgNow.url, cfgNow.feedUrl, cfgNow.perRow, cfgNow.rows,
                srcs?.map { it.id }?.sorted()
            ).toString()
            val previous = lastSuccess?.takeIf { lastSuccessSig == sig }
            if (previous != null) seedPosters(previous.movies)
            _uiState.value = if (page == 1 && previous != null) previous else HomeUiState.Loading

            // Раньше M3U/Xtream-логин был "калиткой" без последствий — сохранял
            // учётные данные, но ни один экран не превращал их в контент.
            // Плейлист показывается целиком, не постранично (в отличие от
            // backend-каталога) — мешать две разные схемы пагинации в одном
            // курсоре было бы источником багов, плейлисты и не поддерживают
            // постраничность в общем случае.
            //
            // Раньше плейлист (быстрый, свой сервер) и backend-каталог
            // (zenith-backend на Render free tier — может "спать" по 15-60с)
            // запускались ПОСЛЕДОВАТЕЛЬНО: await плейлиста, потом await
            // backend'а. Даже если плейлист отвечал мгновенно, экран всё
            // равно ждал ответа backend'а (до полного таймаута из Настроек,
            // ×2 на readTimeout) прежде чем показать хоть что-то — отсюда
            // ощущение "приложение без бэкенда не работает", хотя формально
            // свой источник загружался нормально. Теперь оба запроса идут
            // параллельно через async{} — общее время ожидания равно
            // МЕДЛЕННЕЙШЕМУ из двух, а не их сумме.
            // PROMPT_HOME_LOADING_FIX.md, п.4 — сериал из плейлиста теперь
            // одной карточкой, не N плоскими эпизодами (см.
            // PlaylistRepository.getCatalogGroupedBySeries()).
            val playlistDeferred = async { try { getPlaylistCatalog.executeGroupedBySeries() } catch (_: Exception) { emptyList() } }
            // Основной каталог выключен (или скрыт с главной) — к серверу не ходим вовсе: ни лишнего трафика
            // (Render на бесплатном тарифе «просыпается» до минуты), ни ложной ошибки про каталог, который отключён.
            val webCfg = webStore.state.value
            val catalogEnabled = webCfg.enabled && webCfg.showOnHome
            val catalogDeferred = async {
                if (!catalogEnabled) Result.success(CatalogPage(emptyList(), 1, 1, 0))
                else kotlinx.coroutines.withTimeoutOrNull(45_000L) { getCatalog.execute(page) }
                    ?: Result.failure(Exception("Сервер долго не отвечает"))
            }

            cachedPlaylistMovies = playlistDeferred.await()

            // Повторный заход: показан сохранённый каталог, но плейлист уже свежий (добавили/убрали источник,
            // обновили список) — подменяем его часть сразу, не дожидаясь ответа сервера (он может отвечать до 45 с).
            if (page == 1 && previous != null) {
                val staleBackend = previous.movies.filter { !it.isPlaylistSourced }
                _uiState.value = previous.copy(
                    movies = (cachedPlaylistMovies + staleBackend).distinctBy { m -> m.id },
                    isBackendLoading = catalogEnabled,
                    isOffline = false
                )
            }

            // PROMPT_HOME_LOADING_FIX.md, п.1 — раньше здесь ничего не
            // обновлялось до ответа backend'а, хотя async{} выше уже сделал
            // оба запроса параллельными: async/awaitAll всё равно one-shot,
            // экран показывался только когда готовы ОБА. Плейлист (Room,
            // локально) обычно готов почти мгновенно — показываем его сразу
            // отдельным промежуточным состоянием (isBackendLoading=true, не
            // полноценный Success без оговорок), backend-ряды домешиваются
            // ниже вторым обновлением _uiState, когда действительно ответят.
            if (cachedPlaylistMovies.isNotEmpty() && !(page == 1 && previous != null)) {
                _uiState.value = HomeUiState.Success(
                    movies = cachedPlaylistMovies,
                    page = 1,
                    totalPages = 1,
                    isBackendLoading = true
                )
                computeGenrePriority(cachedPlaylistMovies)
            }

            catalogDeferred.await().onSuccess {
                if (catalogEnabled) webStore.noteGenres(it.movies.map { m -> m.genre.ifBlank { "Каталог" } })
                // distinctBy: backend (Archive.org) может вернуть один и тот же id дважды — дубль в LazyRow роняет приложение.
                val allMovies = (cachedPlaylistMovies + it.movies).distinctBy { m -> m.id }
                seedPosters(allMovies)
                val ok = HomeUiState.Success(
                    movies = allMovies,
                    page = it.currentPage,
                    totalPages = it.totalPages
                )
                if (page == 1) { lastSuccess = ok; lastSuccessSig = sig }
                _uiState.value = ok
                computeGenrePriority(allMovies)
            }.onFailure { error ->
                // Backend недоступен, но свой плейлист может быть жив —
                // не превращать это в полный отказ экрана, если есть хоть что-то
                val keep = previous
                if (page == 1 && keep != null) {
                    // Сервер не ответил, но есть прошлый каталог: оставляем его, плейлистную часть берём свежую,
                    // и честно говорим на экране, что данные сохранённые (isOffline → заметка «Повторить»).
                    val merged = keep.copy(
                        movies = (cachedPlaylistMovies + keep.movies.filter { !it.isPlaylistSourced }).distinctBy { m -> m.id },
                        isBackendLoading = false, isLoadingMore = false, isOffline = true
                    )
                    lastSuccess = merged
                    lastSuccessSig = sig
                    _uiState.value = merged
                } else if (cachedPlaylistMovies.isNotEmpty()) {
                    // Уже показан выше (промежуточное состояние) — просто
                    // снимаем isBackendLoading, не превращаем в общий Error.
                    _uiState.value = HomeUiState.Success(cachedPlaylistMovies, 1, 1, isOffline = true)
                } else {
                    _uiState.value = HomeUiState.Error(com.platinum.ott.data.catalog.CatalogErrors.describe(error))
                }
            }
        }
    }

    // Ни WatchHistoryEntity, ни FavoriteEntity не хранят жанр контента —
    // только contentId/title/poster. Единственный источник жанра — уже
    // загруженный на этот момент каталог (allMovies), поэтому сопоставляем
    // по id и просто пропускаем записи, которых там нет (старый просмотр/
    // избранное вне текущей загруженной части каталога) — считать то, чего
    // не знаем, было бы гаданием, не персонализацией.
    private suspend fun computeGenrePriority(movies: List<Movie>) {
        val genreById = movies.associate { it.id to it.genre.ifBlank { "Каталог" } }
        val historyIds = try { watchHistoryUseCase.getRecent(50).first() } catch (_: Exception) { emptyList() }.map { it.contentId }
        val favoriteIds = try { favoritesUseCase.getAllFavorites().first() } catch (_: Exception) { emptyList() }.map { it.contentId }
        val counts = HashMap<String, Int>()
        (historyIds + favoriteIds).forEach { id ->
            val genre = genreById[id] ?: return@forEach
            counts[genre] = (counts[genre] ?: 0) + 1
        }
        genrePriority = counts
    }

    /**
     * Раньше HomeScreen ни разу не вызывал loadCatalog() со страницей > 1 —
     * пользователь всегда видел только первую страницу backend (у
     * Archive.org это 20 фильмов, rows=20 на стороне плагина), хотя backend
     * честно считает totalPages по numFound и готов отдавать следующие
     * страницы по запросу by design. HomeScreen вызывает это при приближении
     * к концу списка (см. HomeScreen.kt, LaunchedEffect по listState).
     */
    fun loadMore() {
        val current = _uiState.value as? HomeUiState.Success ?: return
        if (current.isLoadingMore || current.page >= current.totalPages) return

        // РАНЬШЕ isLoadingMore=true выставлялся ПЕРВОЙ строкой внутри
        // viewModelScope.launch{} — то есть асинхронно, на следующей
        // диспетчеризации корутины, а не сразу. HomeScreen.kt триггерит
        // loadMore() из snapshotFlow{}.collect{} на КАЖДОЕ изменение
        // последнего видимого индекса — во время быстрого скролла это
        // несколько вызовов за доли секунды, и все они успевали прочитать
        // ещё не обновлённый _uiState (isLoadingMore всё ещё false) прежде
        // чем первый launch вообще начинал выполняться — отсюда
        // "пагинация работает с перебоями" (несколько параллельных
        // загрузок одной и той же страницы, гонка за тем, чей результат
        // запишется в state последним). Флаг теперь выставляется
        // синхронно, до launch — второй вызов увидит isLoadingMore=true
        // и выйдет по guard'у выше ещё до того, как попадёт в корутину.
        _uiState.value = current.copy(isLoadingMore = true)

        val gen = generation
        moreJob = viewModelScope.launch {
            getCatalog.execute(current.page + 1)
                .onSuccess { result ->
                    if (gen != generation) return@onSuccess // за это время каталог перезагрузили — страница устарела
                    val existing = _uiState.value as? HomeUiState.Success ?: return@onSuccess
                    seedPosters(result.movies)
                    _uiState.value = existing.copy(
                        movies = (existing.movies + result.movies).distinctBy { m -> m.id },
                        page = result.currentPage,
                        isLoadingMore = false
                    )
                }
                .onFailure {
                    if (gen != generation) return@onFailure
                    // Тихо не удалось догрузить следующую страницу — не
                    // рушим уже показанный и рабочий список ошибкой на весь экран.
                    val existing = _uiState.value as? HomeUiState.Success ?: return@onFailure
                    _uiState.value = existing.copy(isLoadingMore = false)
                }
        }
    }
}
