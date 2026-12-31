package com.platinum.ott.presentation.screens.home

import com.platinum.ott.presentation.components.focusHalo
import com.platinum.ott.presentation.components.focusRingColor

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import com.platinum.ott.presentation.components.FocusMemory
import com.platinum.ott.presentation.components.LocalFocusMemory
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import coil.compose.AsyncImage
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.data.local.entity.SeriesScheduleEntity
import com.platinum.ott.data.local.entity.WatchHistoryEntity
import com.platinum.ott.domain.model.Movie
import com.platinum.ott.feed.FeedEntry
import com.platinum.ott.feed.FeedItem
import com.platinum.ott.feed.FeedMode
import com.platinum.ott.presentation.components.CatalogRow
import com.platinum.ott.presentation.components.FocusRowCard
import com.platinum.ott.presentation.components.MovieCard
import com.platinum.ott.data.repository.HomeRowSort
import com.platinum.ott.data.repository.HomeCardShape
import com.platinum.ott.data.repository.SourceHomeSettings
import com.platinum.ott.presentation.components.NavSidebar
import com.platinum.ott.presentation.components.RowHeader
import com.platinum.ott.presentation.components.isPlaylistVodId
import com.platinum.ott.presentation.components.rememberRowFocusState
import com.platinum.ott.presentation.components.rowEntry
import com.platinum.ott.presentation.screens.feed.FeedChip
import com.platinum.ott.presentation.screens.feed.FeedSettingsDialog
import com.platinum.ott.presentation.screens.feed.FeedViewModel
import com.platinum.ott.presentation.screens.feed.PosterRow
import com.platinum.ott.presentation.screens.feed.TileRow
import com.platinum.ott.presentation.screens.feed.TvBadge
import com.platinum.ott.presentation.screens.feed.categoryRoute
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithSecondary
import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------------------------------------
// Единая главная (ТВ): лента подборок TMDB — основа, свои ряды (продолжить просмотр, выходы эпизодов,
// плейлист, каталог Zenith) стоят в ней рядами. Баннера нет — сверху полоса плиток.
// ---------------------------------------------------------------------------------------------

internal val HomeFilters = listOf(HomeContentFilter.ALL, HomeContentFilter.MOVIES, HomeContentFilter.SERIES, HomeContentFilter.PLAYLIST)

/** Элемент общего списка главной. */
internal sealed interface HomeBlock { val key: String }
internal class TopBlock : HomeBlock { override val key = "top" }
/** Ряд «Продолжить»: [playlist] = false — из каталога Zenith («Продолжить просмотр»), true — из своего плейлиста («Продолжить из плейлиста»). */
internal class ContinueBlock(
    val playlist: Boolean, val entries: List<WatchHistoryEntity>,
    /** contentId → название источника; заполнено, только когда источников плейлиста несколько. */
    val labels: Map<String, String> = emptyMap()
) : HomeBlock {
    override val key = if (playlist) "continue_playlist" else "continue"
}
internal class EpisodesBlock : HomeBlock { override val key = "episodes" }
internal class CatalogBlock(
    override val key: String, val title: String, val movies: List<Movie>, val playlist: Boolean,
    val autoShape: Boolean = false,
    /** Форма карточек, заданная в настройках источника: true — широкие, false — постеры, null — не задана. */
    val forceWide: Boolean? = null,
    /** Весь ряд целиком, если на главной он обрезан до «Карточек в ряду» (для «Ещё ›»); null — ряд показан полностью. */
    val all: List<Movie>? = null
) : HomeBlock
internal class FeedBlock(override val key: String, val entry: FeedEntry) : HomeBlock
internal class NoteBlock(
    override val key: String, val text: String, val actionLabel: String?, val action: (() -> Unit)?,
    /** Вторая кнопка заметки (например «Настройки»); null — нет. */
    val action2Label: String? = null, val action2: (() -> Unit)? = null
) : HomeBlock

/** Настройки показа источников на главной ([HomeSourceStore]) и названия источников (по порядку приоритета). */
internal class HomeSources(
    val settings: Map<String, SourceHomeSettings> = emptyMap(),
    val labels: Map<String, String> = emptyMap(),
    /** Настройки веб-архива (каталог Zenith): включён ли, фильтры, форма и порядок рядов. */
    val web: com.platinum.ott.data.repository.WebCatalogConfig = com.platinum.ott.data.repository.WebCatalogConfig(),
    /** Дополнительные каталоги веб-архива (все, включая выключенные) с загруженными тайтлами. */
    val extras: List<ExtraCatalogData> = emptyList(),
    val onRetryExtras: () -> Unit = {},
    /** п.10: досмотренная серия → запись про следующую (null — серии кончились); нет ключа — не выяснено. */
    val nextEpisodes: Map<String, WatchHistoryEntity?> = emptyMap(),
    /** Открыть настройки (для заметки «ключ TMDB»). */
    val onOpenSettings: () -> Unit = {},
    /** Сбросить фильтр и режим (кнопка в заметке «пусто»). */
    val onResetFilter: () -> Unit = {}
) {
    /** Настройки каталога, которому принадлежит запись истории/избранного; null — не запись каталога или каталог удалён. */
    fun configOf(id: String): com.platinum.ott.data.repository.WebCatalogConfig? {
        val cid = com.platinum.ott.domain.ContentIdKind.webCatalogIdOf(id) ?: return null
        return if (cid == web.id) web else extras.firstOrNull { it.config.id == cid }?.config
    }
}

/** Ряды одного каталога веб-архива: фильтры → ряды по жанрам (порядок пользователя, затем по интересам) → сортировка и лимит ряда. */
private fun webCatalogRows(
    cfg: com.platinum.ott.data.repository.WebCatalogConfig,
    source: List<Movie>,
    genrePriority: Map<String, Int>,
    watched: Set<String>,
    additional: Boolean
): List<CatalogBlock> {
    val forceWide: Boolean? = when (cfg.shape) { HomeCardShape.AUTO -> null; HomeCardShape.POSTER -> false; HomeCardShape.WIDE -> true }
    val byGenre = source.filter { cfg.allows(it) && it.id !in watched }.groupBy { it.genre.ifBlank { "Каталог" } }
    val ordered = byGenre.entries.sortedWith(
        compareBy<Map.Entry<String, List<Movie>>> { cfg.genreOrder.indexOf(it.key).let { i -> if (i < 0) Int.MAX_VALUE else i } }
            .thenByDescending { genrePriority[it.key] ?: 0 }
    )
    val rows = ArrayList<CatalogBlock>()
    for ((g, list) in ordered) {
        val full = cfg.sorted(list)
        val row = if (cfg.perRow > 0) full.take(cfg.perRow) else full
        if (row.isEmpty()) continue
        // Главный каталог — ряды по названию жанра; дополнительные подписаны именем каталога.
        val key = if (additional) "catalog_${cfg.id}_$g" else "catalog_$g"
        val title = if (!additional) g else if (g == "Каталог") cfg.name else "${cfg.name} · $g"
        rows.add(CatalogBlock(key, title, row, false, false, forceWide, full.takeIf { it.size > row.size }))
    }
    return rows
}

private fun historyProgress(e: WatchHistoryEntity): Float =
    if (e.durationMs > 0) (e.positionMs.toFloat() / e.durationMs).coerceIn(0f, 1f) else 0f

private fun sortPlaylist(list: List<Movie>, sort: HomeRowSort): List<Movie> = when (sort) {
    // Номер записи в id («…_m3u_17», «xt_123») — порядок следования в плейлисте.
    HomeRowSort.PLAYLIST -> list.sortedBy { it.id.substringAfterLast('_').toIntOrNull() ?: Int.MAX_VALUE }
    HomeRowSort.TITLE -> list.sortedBy { it.title.lowercase() }
    HomeRowSort.YEAR -> list.sortedByDescending { it.year }
}

/** Применяет фильтр «Фильмы/Сериалы» к ряду ленты; ряд, в котором осталось меньше трёх карточек, скрывается. */
internal fun FeedEntry.filtered(f: HomeContentFilter): FeedEntry? {
    val e = this
    // «Мой плейлист» — только свои ряды, подборки TMDB скрыты.
    if (f == HomeContentFilter.PLAYLIST) return null
    if (e !is FeedEntry.Row || f == HomeContentFilter.ALL) return e
    val items = e.items.filter { if (f == HomeContentFilter.SERIES) it.isTv else !it.isTv }
    return if (items.size >= 3) e.copy(items = items) else null
}

/** Общий список блоков главной (ТВ и телефон): свои ряды + лента TMDB, жанровые ряды Zenith вперемешку. */
internal fun buildHomeBlocks(
    uiState: HomeUiState,
    continueWatching: List<WatchHistoryEntity>,
    schedule: List<SeriesScheduleEntity>,
    entries: List<FeedEntry>,
    mode: FeedMode,
    filter: HomeContentFilter,
    genrePriority: Map<String, Int>,
    feedLoading: Boolean,
    onRetryCatalog: () -> Unit,
    onSources: () -> Unit,
    onRetryFeed: () -> Unit,
    sources: HomeSources = HomeSources()
): List<HomeBlock> {
    val out = ArrayList<HomeBlock>()
    out.add(TopBlock())
    // Сервер каталога не ответил, на экране — сохранённые данные: говорим об этом и даём «Повторить».
    if ((uiState as? HomeUiState.Success)?.isOffline == true && sources.web.enabled && sources.web.showOnHome) {
        out.add(NoteBlock("note_offline", "Каталог не ответил — показаны сохранённые данные.", "Повторить", onRetryCatalog))
    }
    val web = sources.web
    val own = mode == FeedMode.MAIN
    val ownOnly = filter == HomeContentFilter.PLAYLIST
    val movies = (uiState as? HomeUiState.Success)?.movies.orEmpty().filter { it.matchesFilter(filter) }
    // Ряды каталогов веб-архива раскладываются по месту, выбранному в настройках каждого каталога.
    val mixedRows = ArrayList<CatalogBlock>()
    val afterRows = ArrayList<CatalogBlock>()
    val endRows = ArrayList<CatalogBlock>()
    fun route(cfg: com.platinum.ott.data.repository.WebCatalogConfig, rows: List<CatalogBlock>) {
        when (cfg.placement) {
            com.platinum.ott.data.repository.WebPlacement.MIXED -> mixedRows.addAll(rows)
            com.platinum.ott.data.repository.WebPlacement.AFTER_OWN -> afterRows.addAll(rows)
            com.platinum.ott.data.repository.WebPlacement.END -> endRows.addAll(rows)
        }
    }
    if (own) {
        fun settingsOf(id: String?): SourceHomeSettings = if (id == null) SourceHomeSettings() else sources.settings[id] ?: SourceHomeSettings()
        // Какому источнику принадлежит запись истории: по каталогу (id эпизода / сериала), иначе по префиксу id.
        val all = (uiState as? HomeUiState.Success)?.movies.orEmpty()
        val sourceById = HashMap<String, String>()
        val sourceBySeries = HashMap<String, String>()
        all.forEach { m ->
            val sid = m.sourceId ?: return@forEach
            sourceById[m.id] = sid
            m.seriesId?.let { sourceBySeries[it] = sid }
        }
        fun entrySource(e: WatchHistoryEntity): String? =
            sourceById[e.contentId] ?: e.seriesId?.let { sourceBySeries[it] } ?: run {
                val id = e.contentId
                when {
                    id.contains("_m3u_") -> id.substringBefore("_m3u_")
                    id.contains("_xt_") -> id.substringBefore("_xt_")
                    else -> null
                }
            }

        // «Продолжить»: каталог Zenith и свой плейлист — РАЗНЫЕ ряды; каналы сюда не попадают.
        val resumable = continueWatching
            .filter { e -> !e.contentId.startsWith("ch_") }
            .mapNotNull { e -> if (e.completed && e.contentId in sources.nextEpisodes) sources.nextEpisodes[e.contentId] else e }
            .distinctBy { it.contentId }
        if (filter == HomeContentFilter.ALL) {
            // Просмотренный до конца фильм скрыт (у сериала остаётся запись последней серии).
            // Записи веб-архива скрыты, пока он выключен, и подчиняются его фильтрам (источник, скрытые тайтлы, «досмотренное»).
            fun webOk(e: WatchHistoryEntity): Boolean {
                if (!com.platinum.ott.domain.ContentIdKind.isWebCatalogContent(e.contentId)) return true
                val cfg = sources.configOf(e.contentId) ?: return true // каталог удалён — запись остаётся
                if (!cfg.enabled || !cfg.allowsKind(e.contentId) || e.contentId in cfg.hiddenTitles) return false
                return !(cfg.hideWatched && (e.completed || historyProgress(e) > 0.95f))
            }
            val fromCatalog = resumable.filter { !isPlaylistVodId(it.contentId) && !(it.completed && it.seriesId == null) && webOk(it) }
            if (fromCatalog.isNotEmpty()) out.add(ContinueBlock(false, fromCatalog.take(CONTINUE_ROW_MAX)))
        }
        if (filter == HomeContentFilter.ALL || ownOnly) {
            val fromPlaylist = resumable.filter { e ->
                if (!isPlaylistVodId(e.contentId)) return@filter false
                val st = settingsOf(entrySource(e))
                if (!st.showOnHome || !st.continueRow) return@filter false
                val watched = e.completed || historyProgress(e) > 0.95f
                !(watched && (st.hideWatched || e.seriesId == null))
            }
            if (fromPlaylist.isNotEmpty()) {
                val shown = fromPlaylist.take(CONTINUE_ROW_MAX)
                val labels = if (sources.labels.size > 1) shown.mapNotNull { e -> entrySource(e)?.let { sid -> sources.labels[sid]?.let { e.contentId to it } } }.toMap() else emptyMap()
                out.add(ContinueBlock(true, shown, labels))
            }
        }
        if (filter == HomeContentFilter.ALL && schedule.isNotEmpty()) out.add(EpisodesBlock())

        // Свой плейлист: ряды по источнику → (включённые группы) → тип (фильмы / сериалы). Форма карточек —
        // одна на ряд: из настроек источника или по большинству обложек. Источников больше одного — ряды подписаны их именами.
        val playlist = movies.filter { it.isPlaylistSourced && settingsOf(it.sourceId).showOnHome }
        val buckets = playlist.groupBy { it.sourceId.orEmpty() }
            .toList().sortedBy { (sid, _) -> sources.labels.keys.indexOf(sid).let { if (it < 0) Int.MAX_VALUE else it } }
        val multi = buckets.size > 1
        for ((sid, items) in buckets) {
            val st = settingsOf(sid.ifEmpty { null })
            val base = if (multi) (sources.labels[sid] ?: "Источник") else "Мой плейлист"
            val sorted = sortPlaylist(items, st.sort)
            val autoShape = st.shape == HomeCardShape.AUTO
            val forceWide: Boolean? = when (st.shape) { HomeCardShape.AUTO -> null; HomeCardShape.POSTER -> false; HomeCardShape.WIDE -> true }
            fun limit(l: List<Movie>) = if (st.perRow > 0) l.take(st.perRow) else l
            fun addRow(key: String, title: String, list: List<Movie>) {
                if (list.isNotEmpty()) {
                    val shown = limit(list)
                    out.add(CatalogBlock("pl_${sid}_$key", title, shown, true, autoShape, forceWide, list.takeIf { it.size > shown.size }))
                }
            }
            // Включённые группы — каждая отдельным рядом, в порядке, выбранном пользователем.
            val groupNames = st.groupOrder.filter { it in st.enabledGroups } + st.enabledGroups.filter { it !in st.groupOrder }
            for (g in groupNames) {
                val inGroup = sorted.filter { it.genre == g }
                val gm = inGroup.filter { it.seriesId == null }
                val gs = inGroup.filter { it.seriesId != null }
                if (gm.isNotEmpty() && gs.isNotEmpty()) {
                    addRow("g_${g}_m", "$base · $g · Фильмы", gm)
                    addRow("g_${g}_s", "$base · $g · Сериалы", gs)
                } else addRow("g_$g", "$base · $g", inGroup)
            }
            val rest = sorted.filter { it.genre !in st.enabledGroups }
            addRow("movies", "$base · Фильмы", rest.filter { it.seriesId == null })
            addRow("series", "$base · Сериалы", rest.filter { it.seriesId != null })
        }
        if (!ownOnly) {
            fun watchedOf(cfg: com.platinum.ott.data.repository.WebCatalogConfig): Set<String> =
                if (cfg.hideWatched) continueWatching.filter { it.completed || historyProgress(it) > 0.95f }.map { it.contentId }.toSet() else emptySet()
            // Главный каталог.
            if (web.enabled && web.showOnHome) {
                route(web, webCatalogRows(web, movies.filter { !it.isPlaylistSourced }, genrePriority, watchedOf(web), false))
            }
            // Дополнительные каталоги — в порядке списка.
            for (x in sources.extras) {
                val cfg = x.config
                if (!cfg.enabled || !cfg.showOnHome) continue
                route(cfg, webCatalogRows(cfg, x.movies.filter { it.matchesFilter(filter) }, genrePriority, watchedOf(cfg), true))
                if (x.error != null && x.movies.isEmpty()) {
                    out.add(NoteBlock("note_${cfg.id}", "Каталог «${cfg.name}» недоступен: ${x.error}", "Повторить", sources.onRetryExtras))
                }
            }
        }
        when (val st = uiState) {
            is HomeUiState.Error -> if (web.enabled && web.showOnHome) out.add(NoteBlock("note_catalog", "Каталог «${web.name}» недоступен: ${st.message}", "Повторить", onRetryCatalog))
            is HomeUiState.Success -> if (all.none { it.isPlaylistSourced } && mixedRows.isEmpty() && afterRows.isEmpty() && endRows.isEmpty() && resumable.isEmpty() && (filter == HomeContentFilter.ALL || ownOnly)) {
                out.add(NoteBlock("note_sources", "Добавьте источник (плейлист или Xtream), чтобы здесь появились ваши фильмы и сериалы.", "Источники", onSources))
            }
            else -> {}
        }
    }
    // «После моих рядов» — сразу за своими; «Вперемешку» — 1–2 ряда сразу после своих, дальше по одному после каждых двух
    // рядов TMDB (что не поместилось — в конец, когда лента загружена); «В самом конце» — после рядов TMDB.
    afterRows.forEach { out.add(it) }
    var ci = 0
    repeat(2) { if (ci < mixedRows.size) out.add(mixedRows[ci++]) }
    var tmdbRows = 0
    // Ключ блока — id ряда (не позиция): порядок меняется, а Compose сохраняет фокус и прокрутку ряда.
    // Повтор id получает суффикс — дубль ключа в LazyColumn роняет приложение.
    val usedKeys = HashSet<String>()
    entries.forEach { e ->
        val f = e.filtered(filter) ?: return@forEach
        var k = "feed_${f.id}"
        var n = 2
        while (!usedKeys.add(k)) k = "feed_${f.id}_${n++}"
        out.add(FeedBlock(k, f))
        if (f is FeedEntry.Row) {
            tmdbRows++
            if (tmdbRows % 2 == 0 && ci < mixedRows.size) out.add(mixedRows[ci++])
        }
    }
    if (!feedLoading) while (ci < mixedRows.size) out.add(mixedRows[ci++])
    endRows.forEach { out.add(it) }
    if (entries.isEmpty() && !feedLoading && !ownOnly) {
        out.add(NoteBlock("note_feed", "Не удалось собрать ленту TMDB. Проверьте интернет и ключ TMDB.", "Повторить", onRetryFeed, "Настройки", sources.onOpenSettings))
    }
    // Пусто из-за фильтра или режима («Детское», «Фильмы»…): говорим об этом и даём выход.
    val nothingToShow = out.none { it !is TopBlock && it !is NoteBlock }
    if (nothingToShow && !feedLoading && (filter != HomeContentFilter.ALL || mode != FeedMode.MAIN) && uiState !is HomeUiState.Loading) {
        out.add(NoteBlock("note_empty", "В этом разделе пока ничего нет.", "Сбросить фильтр", sources.onResetFilter))
    }
    return out
}

/** Сколько карточек максимум в каждом из двух рядов «Продолжить» (каждый набирается отдельно, один не вытесняет другой). */
private const val CONTINUE_ROW_MAX = 20

/**
 * Список блоков главной: первый раз строится сразу (чтобы при возврате с экрана фильма прокрутка восстановилась),
 * все следующие пересчёты идут в фоновом потоке — на Стике большой плейлист (группировка, сортировка) раньше
 * считался прямо в кадре и подвешивал экран при каждой подгрузке ленты или смене истории.
 * Пока считается новое, на экране остаётся прежний список. [keys] — всё, от чего зависит результат.
 */
@Composable
internal fun rememberHomeBlocks(vararg keys: Any?, build: () -> List<HomeBlock>): State<List<HomeBlock>> {
    val buildNow by rememberUpdatedState(build)
    val blocks = remember { mutableStateOf(build()) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(*keys) {
        if (first) { first = false; return@LaunchedEffect }
        val fresh = withContext(Dispatchers.Default) { buildNow() }
        blocks.value = fresh
    }
    return blocks
}

@Composable
fun HomeScreen(
    navController: NavHostController,
    onMovieClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = hiltViewModel(),
    feedVm: FeedViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val continueWatching by viewModel.continueWatching.collectAsStateWithLifecycle()
    val schedule by viewModel.episodeSchedule.collectAsStateWithLifecycle()
    val entries by feedVm.entries.collectAsStateWithLifecycle()
    val feedLoading by feedVm.loading.collectAsStateWithLifecycle()
    val loadingMore by feedVm.loadingMore.collectAsStateWithLifecycle()
    val mode by feedVm.mode.collectAsStateWithLifecycle()

    var filterIdx by rememberSaveable { mutableIntStateOf(0) }
    val filter = HomeFilters[filterIdx.coerceIn(0, HomeFilters.lastIndex)]
    var showSettings by remember { mutableStateOf(false) }
    var showSections by remember { mutableStateOf(false) }
    // «Обновить»: 1 — идёт загрузка (крутилка на кнопке), 2 — готово («Обновлено» на пару секунд), 0 — покой.
    var refreshTick by remember { mutableIntStateOf(0) }
    var refreshState by remember { mutableIntStateOf(0) }
    var opening by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) { feedVm.startHome() }

    val openItem: (FeedItem) -> Unit = { item ->
        if (!opening) {
            opening = true
            scope.launch {
                try {
                    val id = feedVm.resolve(item)
                    navController.navigate(if (id != null) "detail/$id" else "tmdb/${if (item.isTv) "tv" else "movie"}/${item.tmdbId}")
                } finally { opening = false }
            }
        }
    }

    // ---- сборка общего списка
    val genrePriority = viewModel.genrePriority
    val homeSettings by viewModel.homeSettings.collectAsStateWithLifecycle()
    val webCatalog by viewModel.webCatalog.collectAsStateWithLifecycle()
    val extraCatalogs by viewModel.extraCatalogs.collectAsStateWithLifecycle()
    val sourceLabels = viewModel.sourceLabels
    val nextEpisodes by viewModel.nextEpisodes.collectAsStateWithLifecycle()
    LaunchedEffect(continueWatching) { viewModel.resolveNextEpisodes(continueWatching) }
    // Ключи пересчёта — содержимое, а не само состояние: флаги «грузится ещё» (isLoadingMore/isBackendLoading)
    // не должны заново группировать и сортировать весь плейлист.
    val ui = uiState
    val blocks: List<HomeBlock> by rememberHomeBlocks(
        (ui as? HomeUiState.Success)?.movies, (ui as? HomeUiState.Error)?.message, ui is HomeUiState.Loading,
        (ui as? HomeUiState.Success)?.isOffline,
        continueWatching, schedule, entries, mode, filter, genrePriority, feedLoading, homeSettings, sourceLabels, webCatalog, extraCatalogs, nextEpisodes
    ) {
        buildHomeBlocks(
            ui, continueWatching, schedule, entries, mode, filter, genrePriority, feedLoading,
            onRetryCatalog = { viewModel.loadCatalog() },
            onSources = { navController.navigate("sources") },
            onRetryFeed = { feedVm.refresh() },
            sources = HomeSources(homeSettings, sourceLabels, webCatalog, extraCatalogs, { viewModel.loadExtras() }, nextEpisodes, onOpenSettings = { navController.navigate("settings") }, onResetFilter = { if (mode != FeedMode.MAIN) feedVm.setMode(FeedMode.MAIN); filterIdx = 0 })
        )
    }

    // ---- подгрузка вниз: лента TMDB и страницы каталога Zenith
    val modeNow by androidx.compose.runtime.rememberUpdatedState(mode)
    val filterNow by androidx.compose.runtime.rememberUpdatedState(filter)
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: -1) to info.totalItemsCount
        }.collect { (last, total) ->
            if (last >= 0 && last >= total - 3) {
                if (filterNow != HomeContentFilter.PLAYLIST) feedVm.loadMore()
                if (modeNow == FeedMode.MAIN && filterNow == HomeContentFilter.ALL) viewModel.loadMore()
            }
        }
    }

    val loadingNow by rememberUpdatedState(feedLoading || uiState is HomeUiState.Loading || (uiState as? HomeUiState.Success)?.isBackendLoading == true)
    LaunchedEffect(refreshTick) {
        if (refreshTick == 0) return@LaunchedEffect
        refreshState = 1
        kotlinx.coroutines.delay(400) // дать загрузке стартовать
        kotlinx.coroutines.withTimeoutOrNull(30_000) { snapshotFlow { loadingNow }.first { !it } }
        refreshState = 2
        kotlinx.coroutines.delay(2_000)
        refreshState = 0
    }

    val showSpinner by remember(blocks, uiState, feedLoading, loadingMore, filter) {
        derivedStateOf { (filter != HomeContentFilter.PLAYLIST && (loadingMore || feedLoading)) || (uiState is HomeUiState.Loading && mode == FeedMode.MAIN && blocks.size <= 1) }
    }

    // Память фокуса: в каком ряду стоял фокус. После возврата с карточки фильма (экран собирается заново с сохранённой
    // прокруткой) фокус возвращается на ту же карточку того же ряда, а не на верхнюю плитку.
    val focusMemory = rememberSaveable(
        saver = androidx.compose.runtime.saveable.Saver<FocusMemory, String>(
            save = { it.lastKey ?: "" },
            restore = { s -> FocusMemory().also { m -> m.lastKey = s.ifEmpty { null } } }
        )
    ) { FocusMemory() }
    LaunchedEffect(Unit) {
        val key = focusMemory.lastKey ?: return@LaunchedEffect
        val index = kotlinx.coroutines.withTimeoutOrNull(4_000) {
            snapshotFlow { blocks.indexOfFirst { it.key == key } }.first { it >= 0 }
        } ?: return@LaunchedEffect
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) listState.scrollToItem(index)
        // Ряд регистрирует своё состояние, когда попадает в композицию.
        repeat(40) {
            val st = focusMemory.stateOf(key)
            if (st != null) { st.restoreFocus(); return@LaunchedEffect }
            kotlinx.coroutines.delay(50)
        }
    }

    androidx.compose.runtime.CompositionLocalProvider(LocalFocusMemory provides focusMemory) {
    Row(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        NavSidebar(navController)
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if (opening || (uiState as? HomeUiState.Success)?.isBackendLoading == true) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = ZenithDimens.paddingL))
            }
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingM),
                contentPadding = PaddingValues(top = 56.dp, bottom = 56.dp), // безопасные поля ТВ (п.32); горизонтальные 56 dp уже в рядах
                modifier = Modifier.fillMaxSize()
            ) {
                items(blocks, key = { it.key }) { b ->
                    when (b) {
                        is TopBlock -> HomeTopTv(
                            mode = mode, filter = filter,
                            onMode = { feedVm.setMode(it) },
                            onSections = { showSections = true },
                            onFilter = { f ->
                                // Фильтры «Всё/Фильмы/Сериалы» действуют внутри выбранного режима («Детское», «Новинки»);
                                // «Мой плейлист» — это только свои источники, поэтому он возвращает основную ленту.
                                if (mode != FeedMode.MAIN && f == HomeContentFilter.PLAYLIST) feedVm.setMode(FeedMode.MAIN)
                                filterIdx = HomeFilters.indexOf(f).coerceAtLeast(0)
                            },
                            onRefresh = { feedVm.refresh(); viewModel.loadCatalog(); refreshTick++ },
                            onSettings = { showSettings = true },
                            refreshState = refreshState,
                            focusKey = b.key
                        )
                        is ContinueBlock -> if (b.playlist) ContinueRow(
                            title = "Продолжить из плейлиста", entries = b.entries, sourceLabels = b.labels, focusKey = b.key,
                            onClick = { navController.navigate("player/$it") }, onLongClick = onMovieClick,
                            icon = Icons.Default.PlaylistPlay, tint = ZenithSecondary
                        ) else ContinueRow(
                            title = "Продолжить просмотр", entries = b.entries, sourceLabels = b.labels, focusKey = b.key,
                            onClick = { navController.navigate("player/$it") }, onLongClick = onMovieClick
                        )
                        is EpisodesBlock -> EpisodesRow(schedule, continueWatching, focusKey = b.key) { id -> navController.navigate("series/$id") }
                        is CatalogBlock -> CatalogRow(
                            title = b.title, movies = b.movies, onMovieClick = onMovieClick,
                            resolvedPosters = viewModel.resolvedPosters,
                            onResolvePoster = { movie, widthPx -> viewModel.resolvePosterIfNeeded(movie, widthPx) },
                            isPlaylistRow = b.playlist,
                            autoShape = b.autoShape,
                            forceWide = b.forceWide,
                            rowKey = b.key,
                            onMore = b.all?.let { all -> { CatalogRowHolder.open(b.title, all, b.playlist, viewModel.resolvedPosters); navController.navigate("catalog_row") } }
                        )
                        is FeedBlock -> when (val e = b.entry) {
                            is FeedEntry.Row -> PosterRow(
                                e, ZenithDimens.cardWidth, ZenithDimens.cardWidth * 1.5f, 56.dp, openItem,
                                { pid -> navController.navigate("person/$pid") },
                                tvBadge = true,
                                onMore = { c -> navController.navigate(categoryRoute(c)) },
                                catalog = feedVm.catalog,
                                onVisible = { item -> feedVm.checkCatalog(item) },
                                large = true,
                                focusKey = b.key
                            )
                            is FeedEntry.Tiles -> TileRow(e, feedVm, 56.dp, large = true) { tile -> navController.navigate(categoryRoute(tile.category)) }
                        }
                        is NoteBlock -> Column(Modifier.padding(start = com.platinum.ott.presentation.components.tvStartPad(56.dp), end = 56.dp)) {
                            Text(b.text, color = ZenithOnSurfaceVariant, fontSize = 14.sp)
                            if (b.actionLabel != null && b.action != null) {
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    FeedChip(b.actionLabel, false, b.action)
                                    if (b.action2Label != null && b.action2 != null) FeedChip(b.action2Label, false, b.action2)
                                }
                            }
                        }
                    }
                }
                if (showSpinner) item(key = "spinner") {
                    Box(Modifier.fillMaxWidth().padding(ZenithDimens.paddingL), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
            }
        }
    }
    }

    if (showSections) SectionsDialog(
        streaming = remember(showSections) { feedVm.streamingTiles() },
        onDismiss = { showSections = false },
        onMovies = { filterIdx = HomeFilters.indexOf(HomeContentFilter.MOVIES); showSections = false },
        onSeries = { filterIdx = HomeFilters.indexOf(HomeContentFilter.SERIES); showSections = false },
        onKids = { feedVm.setMode(FeedMode.KIDS); showSections = false },
        onStreaming = { c -> showSections = false; navController.navigate(categoryRoute(c)) }
    )
    if (showSettings) FeedSettingsDialog(feedVm, onDismiss = { changed ->
        showSettings = false
        if (changed) feedVm.reload()
    })
}

/** Правая панель «Разделы»: Фильмы, Сериалы, Для детей и список стриминговых сервисов. */
@Composable
internal fun SectionsDialog(
    streaming: List<com.platinum.ott.feed.FeedTile>,
    onDismiss: () -> Unit, onMovies: () -> Unit, onSeries: () -> Unit, onKids: () -> Unit,
    onStreaming: (com.platinum.ott.feed.FeedCategory) -> Unit
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { try { first.requestFocus() } catch (_: Exception) { } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
            Column(
                Modifier.width(340.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface).padding(16.dp)
            ) {
                Text("Разделы", style = MaterialTheme.typography.titleLarge, color = ZenithOnSurface)
                Spacer(Modifier.height(10.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { FeedChip("Фильмы", false, onMovies, Modifier.fillMaxWidth().focusRequester(first)) }
                    item { FeedChip("Сериалы", false, onSeries, Modifier.fillMaxWidth()) }
                    item { FeedChip("Для детей", false, onKids, Modifier.fillMaxWidth()) }
                    if (streaming.isNotEmpty()) {
                        item { Text("Стриминги", color = ZenithOnSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }
                        items(streaming, key = { it.id }) { t -> FeedChip(t.title, false, { onStreaming(t.category) }, Modifier.fillMaxWidth()) }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Свои ряды
// ---------------------------------------------------------------------------------------------

private const val DAY_MS = 24L * 3600_000L

private fun dayStart(ms: Long): Long {
    val c = java.util.Calendar.getInstance()
    c.timeInMillis = ms
    c.set(java.util.Calendar.HOUR_OF_DAY, 0); c.set(java.util.Calendar.MINUTE, 0)
    c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0)
    return c.timeInMillis
}

private fun whenLabel(date: Long, now: Long): String {
    val days = Math.round((dayStart(date) - dayStart(now)).toDouble() / DAY_MS).toInt()
    return when {
        days == 0 -> "сегодня"
        days == 1 -> "завтра"
        days > 1 -> "через $days дн."
        days == -1 -> "вчера"
        else -> "${-days} дн. назад"
    }
}

/** «Выходы эпизодов»: недавно вышедшие и ближайшие серии сериалов из избранного (локальное расписание). */
@Composable
internal fun EpisodesRow(
    schedule: List<SeriesScheduleEntity>, history: List<WatchHistoryEntity>, pad: Dp = 56.dp, compact: Boolean = false,
    focusKey: String? = null,
    onOpen: (String) -> Unit
) {
    // «Сейчас» обновляется раз в минуту: при долго открытой главной подписи «через 2 ч» не застывают.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(60_000); now = System.currentTimeMillis() } }
    val ordered = remember(schedule) {
        val t = System.currentTimeMillis()
        (schedule.filter { it.nextEpisodeDate <= t }.sortedByDescending { it.nextEpisodeDate } +
            schedule.filter { it.nextEpisodeDate > t }.sortedBy { it.nextEpisodeDate }).take(20)
    }
    val focus = com.platinum.ott.presentation.components.rememberTrackedRowFocus(focusKey)
    Column {
        RowHeader("Выходы эпизодов", startPad = pad, large = !compact)
        LazyRow(
            state = focus.listState,
            contentPadding = PaddingValues(start = com.platinum.ott.presentation.components.tvStartPad(pad), end = pad, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
            modifier = Modifier.rowEntry(focus)
        ) {
            itemsIndexed(ordered, key = { _, s -> s.seriesId }) { index, s ->
                val poster = history.firstOrNull { it.seriesId == s.seriesId }?.poster?.takeIf { it.startsWith("http") }
                val tint = com.platinum.ott.presentation.screens.feed.accentTint(s.seriesName, 0.34f)
                FocusRowCard(
                    width = if (compact) 170.dp else 210.dp, imageHeight = if (compact) 96.dp else 118.dp, state = focus, index = index,
                    onClick = { onOpen(s.seriesId) },
                    image = {
                        Box(Modifier.fillMaxSize().background(tint))
                        if (poster != null) AsyncImage(model = poster, contentDescription = s.seriesName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (poster != null) 0.35f else 0f)))
                        Text(
                            s.seriesName, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                            maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Start,
                            modifier = Modifier.align(Alignment.BottomStart).padding(10.dp)
                        )
                        TvBadge(Modifier.align(Alignment.TopStart))
                    },
                    caption = { f ->
                        val ep = if (s.seasonNum > 0 || s.episodeNum > 0) String.format(java.util.Locale.US, "S%02dE%02d · ", s.seasonNum, s.episodeNum) else ""
                        Text(
                            ep + whenLabel(s.nextEpisodeDate, now), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall, fontSize = 14.sp,
                            color = if (f) ZenithOnSurface else ZenithOnSurface.copy(alpha = 0.8f)
                        )
                    }
                )
            }
        }
    }
}
