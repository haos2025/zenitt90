package com.platinum.ott.presentation.screens.home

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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import com.platinum.ott.presentation.components.NavSidebar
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
import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------------------------
// Единая главная (ТВ): лента подборок TMDB — основа, свои ряды (продолжить просмотр, выходы эпизодов,
// плейлист, каталог Zenith) стоят в ней рядами. Баннера нет — сверху полоса плиток.
// ---------------------------------------------------------------------------------------------

internal val HomeFilters = listOf(HomeContentFilter.ALL, HomeContentFilter.MOVIES, HomeContentFilter.SERIES)

/** Элемент общего списка главной. */
internal sealed interface HomeBlock { val key: String }
internal class TopBlock : HomeBlock { override val key = "top" }
internal class ContinueBlock : HomeBlock { override val key = "continue" }
internal class EpisodesBlock : HomeBlock { override val key = "episodes" }
internal class CatalogBlock(override val key: String, val title: String, val movies: List<Movie>, val playlist: Boolean) : HomeBlock
internal class FeedBlock(override val key: String, val entry: FeedEntry) : HomeBlock
internal class NoteBlock(override val key: String, val text: String, val actionLabel: String?, val action: (() -> Unit)?) : HomeBlock

/** Применяет фильтр «Фильмы/Сериалы» к ряду ленты; ряд, в котором осталось меньше трёх карточек, скрывается. */
internal fun FeedEntry.filtered(f: HomeContentFilter): FeedEntry? {
    val e = this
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
    onRetryFeed: () -> Unit
): List<HomeBlock> {
    val out = ArrayList<HomeBlock>()
    out.add(TopBlock())
    val own = mode == FeedMode.MAIN
    val movies = (uiState as? HomeUiState.Success)?.movies.orEmpty().filter { it.matchesFilter(filter) }
    val catalogRows = ArrayList<CatalogBlock>()
    if (own) {
        if (filter == HomeContentFilter.ALL) {
            if (continueWatching.isNotEmpty()) out.add(ContinueBlock())
            if (schedule.isNotEmpty()) out.add(EpisodesBlock())
        }
        val playlist = movies.filter { it.isPlaylistSourced }
        if (playlist.isNotEmpty()) out.add(CatalogBlock("playlist", "Мой плейлист", playlist, true))
        movies.filter { !it.isPlaylistSourced }
            .groupBy { it.genre.ifBlank { "Каталог" } }
            .entries.sortedByDescending { genrePriority[it.key] ?: 0 }
            .forEach { (g, list) -> catalogRows.add(CatalogBlock("catalog_$g", g, list, false)) }
        when (val st = uiState) {
            is HomeUiState.Error -> out.add(NoteBlock("note_catalog", "Каталог Zenith недоступен: ${st.message}", "Повторить", onRetryCatalog))
            is HomeUiState.Success -> if (playlist.isEmpty() && catalogRows.isEmpty() && continueWatching.isEmpty() && filter == HomeContentFilter.ALL) {
                out.add(NoteBlock("note_sources", "Добавьте источник (плейлист или Xtream), чтобы здесь появились ваши фильмы и сериалы.", "Источники", onSources))
            }
            else -> {}
        }
    }
    var ci = 0
    // Каталог Zenith: 1–2 жанровых ряда сразу после своих, дальше — по одному после каждых двух рядов TMDB.
    repeat(2) { if (ci < catalogRows.size) out.add(catalogRows[ci++]) }
    var tmdbRows = 0
    entries.forEachIndexed { i, e ->
        val f = e.filtered(filter) ?: return@forEachIndexed
        out.add(FeedBlock("${i}_${f.id}", f))
        if (f is FeedEntry.Row) {
            tmdbRows++
            if (tmdbRows % 2 == 0 && ci < catalogRows.size) out.add(catalogRows[ci++])
        }
    }
    if (entries.isEmpty() && !feedLoading) {
        out.add(NoteBlock("note_feed", "Не удалось собрать ленту TMDB. Проверьте интернет и ключ TMDB.", "Повторить", onRetryFeed))
    }
    return out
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
    val blocks: List<HomeBlock> = remember(uiState, continueWatching, schedule, entries, mode, filter, genrePriority, feedLoading) {
        buildHomeBlocks(
            uiState, continueWatching, schedule, entries, mode, filter, genrePriority, feedLoading,
            onRetryCatalog = { viewModel.loadCatalog() },
            onSources = { navController.navigate("sources") },
            onRetryFeed = { feedVm.reload() }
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
                feedVm.loadMore()
                if (modeNow == FeedMode.MAIN && filterNow == HomeContentFilter.ALL) viewModel.loadMore()
            }
        }
    }

    val showSpinner by remember(blocks, uiState, feedLoading, loadingMore) {
        derivedStateOf { loadingMore || feedLoading || (uiState is HomeUiState.Loading && mode == FeedMode.MAIN && blocks.size <= 1) }
    }

    Row(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        NavSidebar(navController)
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if (opening || (uiState as? HomeUiState.Success)?.isBackendLoading == true) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = ZenithDimens.paddingL))
            }
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingM),
                contentPadding = PaddingValues(top = ZenithDimens.paddingL, bottom = 24.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(blocks, key = { it.key }) { b ->
                    when (b) {
                        is TopBlock -> HomeTop(
                            mode = mode, filter = filter,
                            onMode = { feedVm.setMode(it) },
                            onSections = { showSections = true },
                            onChannels = { navController.navigate("channels") },
                            onFilter = { f -> filterIdx = if (f == filter) 0 else HomeFilters.indexOf(f) },
                            onRefresh = { feedVm.reload(); viewModel.loadCatalog() },
                            onSettings = { showSettings = true }
                        )
                        is ContinueBlock -> ContinueWatchingRow(entries = continueWatching, onClick = onMovieClick)
                        is EpisodesBlock -> EpisodesRow(schedule, continueWatching) { id -> navController.navigate("series/$id") }
                        is CatalogBlock -> CatalogRow(
                            title = b.title, movies = b.movies, onMovieClick = onMovieClick,
                            resolvedPosters = viewModel.resolvedPosters,
                            onResolvePoster = { movie, widthPx -> viewModel.resolvePosterIfNeeded(movie, widthPx) },
                            isPlaylistRow = b.playlist
                        )
                        is FeedBlock -> when (val e = b.entry) {
                            is FeedEntry.Row -> PosterRow(
                                e, 130.dp, 195.dp, 56.dp, openItem,
                                { pid -> navController.navigate("person/$pid") },
                                tvBadge = true,
                                onMore = { c -> navController.navigate(categoryRoute(c)) },
                                catalog = feedVm.catalog,
                                onVisible = { item -> feedVm.checkCatalog(item) }
                            )
                            is FeedEntry.Tiles -> TileRow(e, feedVm, 56.dp) { tile -> navController.navigate(categoryRoute(tile.category)) }
                        }
                        is NoteBlock -> Column(Modifier.padding(horizontal = 56.dp)) {
                            Text(b.text, color = ZenithOnSurfaceVariant, fontSize = 14.sp)
                            if (b.actionLabel != null && b.action != null) {
                                Spacer(Modifier.height(8.dp))
                                FeedChip(b.actionLabel, false, b.action)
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

// ---------------------------------------------------------------------------------------------
// Верх: плитки и чипы
// ---------------------------------------------------------------------------------------------

@Composable
internal fun HomeTop(
    mode: FeedMode, filter: HomeContentFilter,
    onMode: (FeedMode) -> Unit, onSections: () -> Unit, onChannels: () -> Unit,
    onFilter: (HomeContentFilter) -> Unit, onRefresh: () -> Unit, onSettings: () -> Unit,
    pad: Dp = 56.dp, tileSize: Dp = 118.dp,
    /** Дополнительные плитки (на телефоне: Избранное, История, Настройки) — название и действие. */
    extraTiles: List<Pair<String, () -> Unit>> = emptyList()
) {
    Column {
        LazyRow(
            contentPadding = PaddingValues(horizontal = pad, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "t_new") { HomeTile("Новинки\nМир", mode == FeedMode.NEW, { onMode(FeedMode.NEW) }, tileSize) }
            item(key = "t_rus") { HomeTile("Новинки\nРоссия", mode == FeedMode.RUS, { onMode(FeedMode.RUS) }, tileSize) }
            item(key = "t_kids") { HomeTile("Детское", mode == FeedMode.KIDS, { onMode(FeedMode.KIDS) }, tileSize) }
            item(key = "t_sections") { HomeTile("Разделы", false, onSections, tileSize) }
            item(key = "t_channels") { HomeTile("Каналы", false, onChannels, tileSize) }
            extraTiles.forEachIndexed { i, (label, action) -> item(key = "t_extra_$i") { HomeTile(label, false, action, tileSize) } }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = pad, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "c_main") { FeedChip("Главная", mode == FeedMode.MAIN, { onMode(FeedMode.MAIN) }) }
            item(key = "c_movies") { FeedChip("Фильмы", filter == HomeContentFilter.MOVIES, { onFilter(HomeContentFilter.MOVIES) }) }
            item(key = "c_series") { FeedChip("Сериалы", filter == HomeContentFilter.SERIES, { onFilter(HomeContentFilter.SERIES) }) }
            item(key = "c_refresh") { FeedChip("Обновить", false, onRefresh) }
            item(key = "c_settings") { FeedChip("Настройки", false, onSettings) }
        }
    }
}

/** Большая квадратная плитка верхней полосы. */
@Composable
internal fun HomeTile(title: String, selected: Boolean, onClick: () -> Unit, size: Dp = 118.dp) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, animationSpec = tween(120), label = "homeTileScale")
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(14.dp)
    val hue = ((title.hashCode() and 0x7fffffff) % 360).toFloat()
    Box(
        Modifier.size(size).zIndex(if (focused) 1f else 0f)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(Color.hsv(hue, 0.45f, if (selected) 0.46f else 0.34f))
            .border(if (focused) 3.dp else if (selected) 2.dp else 0.dp, accent, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.BottomStart
    ) {
        Text(
            title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(10.dp)
        )
    }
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

// «Продолжить просмотр»: записи истории (WatchHistoryUseCase.getRecentDeduped) тем же MovieCard, что и обычные ряды.
@Composable
private fun ContinueWatchingRow(entries: List<WatchHistoryEntity>, onClick: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = "Продолжить просмотр",
            style = MaterialTheme.typography.titleLarge,
            color = ZenithOnSurface,
            modifier = Modifier.padding(start = 56.dp, bottom = ZenithDimens.paddingSM)
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 56.dp),
            horizontalArrangement = Arrangement.spacedBy(ZenithDimens.paddingM)
        ) {
            items(entries.distinctBy { it.contentId }, key = { it.contentId }) { entry ->
                MovieCard(
                    title = entry.title, poster = entry.poster ?: "", year = 0, onClick = { onClick(entry.contentId) },
                    contentScale = com.platinum.ott.presentation.components.contentScaleForId(entry.contentId),
                    progress = if (entry.durationMs > 0) (entry.positionMs.toFloat() / entry.durationMs).coerceIn(0f, 1f) else null,
                    // Серии/фильмы из плейлиста — горизонтальная карточка, вид по реальной картинке.
                    wide = com.platinum.ott.presentation.components.isPlaylistVodId(entry.contentId),
                    autoScale = com.platinum.ott.presentation.components.isPlaylistVodId(entry.contentId)
                )
            }
        }
    }
}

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
    onOpen: (String) -> Unit
) {
    val now = System.currentTimeMillis()
    val ordered = remember(schedule) {
        val t = System.currentTimeMillis()
        (schedule.filter { it.nextEpisodeDate <= t }.sortedByDescending { it.nextEpisodeDate } +
            schedule.filter { it.nextEpisodeDate > t }.sortedBy { it.nextEpisodeDate }).take(20)
    }
    val focus = rememberRowFocusState()
    Column {
        Text(
            "Выходы эпизодов",
            style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge, color = ZenithOnSurface,
            modifier = Modifier.padding(start = pad, bottom = ZenithDimens.paddingSM)
        )
        LazyRow(
            state = focus.listState,
            contentPadding = PaddingValues(horizontal = pad, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
            modifier = Modifier.rowEntry(focus)
        ) {
            itemsIndexed(ordered, key = { _, s -> s.seriesId }) { index, s ->
                val poster = history.firstOrNull { it.seriesId == s.seriesId }?.poster?.takeIf { it.startsWith("http") }
                val hue = ((s.seriesName.hashCode() and 0x7fffffff) % 360).toFloat()
                FocusRowCard(
                    width = if (compact) 170.dp else 210.dp, imageHeight = if (compact) 96.dp else 118.dp, state = focus, index = index,
                    onClick = { onOpen(s.seriesId) },
                    image = {
                        Box(Modifier.fillMaxSize().background(Color.hsv(hue, 0.45f, 0.34f)))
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
                            style = MaterialTheme.typography.bodySmall,
                            color = if (f) ZenithOnSurface else ZenithOnSurface.copy(alpha = 0.8f)
                        )
                    }
                )
            }
        }
    }
}
