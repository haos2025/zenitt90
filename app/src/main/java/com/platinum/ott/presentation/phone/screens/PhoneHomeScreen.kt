package com.platinum.ott.presentation.phone.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.data.local.entity.WatchHistoryEntity
import com.platinum.ott.feed.FeedEntry
import com.platinum.ott.feed.FeedItem
import com.platinum.ott.feed.FeedMode
import com.platinum.ott.presentation.components.MovieCard
import com.platinum.ott.presentation.phone.components.PhoneCatalogRow
import com.platinum.ott.presentation.phone.components.PhoneContinueRow
import com.platinum.ott.presentation.phone.components.PhoneHomeTop
import com.platinum.ott.presentation.screens.feed.FeedChip
import com.platinum.ott.presentation.screens.feed.FeedSettingsDialog
import com.platinum.ott.presentation.screens.feed.FeedViewModel
import com.platinum.ott.presentation.screens.feed.PosterRow
import com.platinum.ott.presentation.screens.feed.TileRow
import com.platinum.ott.presentation.screens.feed.categoryRoute
import com.platinum.ott.presentation.screens.home.CatalogBlock
import com.platinum.ott.presentation.screens.home.ContinueBlock
import com.platinum.ott.presentation.screens.home.EpisodesBlock
import com.platinum.ott.presentation.screens.home.EpisodesRow
import com.platinum.ott.presentation.screens.home.FeedBlock
import com.platinum.ott.presentation.screens.home.HomeContentFilter
import com.platinum.ott.presentation.screens.home.HomeFilters
import com.platinum.ott.presentation.screens.home.HomeSources
import com.platinum.ott.presentation.screens.home.HomeTop
import com.platinum.ott.presentation.screens.home.HomeUiState
import com.platinum.ott.presentation.screens.home.HomeViewModel
import com.platinum.ott.presentation.screens.home.NoteBlock
import com.platinum.ott.presentation.screens.home.SectionsDialog
import com.platinum.ott.presentation.screens.home.TopBlock
import com.platinum.ott.presentation.screens.home.buildHomeBlocks
import com.platinum.ott.presentation.screens.home.CatalogRowHolder
import com.platinum.ott.presentation.screens.home.rememberHomeBlocks
import com.platinum.ott.ui.theme.ZenithSecondary
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant
import kotlinx.coroutines.launch

/**
 * Единая главная телефона — тот же набор блоков, что и на ТВ (см. HomeScreen.kt, buildHomeBlocks):
 * плитки сверху, свои ряды, лента TMDB, жанровые ряды каталога Zenith вперемешку. Баннера нет.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneHomeScreen(
    navController: NavHostController,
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

    val genrePriority = viewModel.genrePriority
    val homeSettings by viewModel.homeSettings.collectAsStateWithLifecycle()
    val webCatalog by viewModel.webCatalog.collectAsStateWithLifecycle()
    val extraCatalogs by viewModel.extraCatalogs.collectAsStateWithLifecycle()
    val sourceLabels = viewModel.sourceLabels
    val nextEpisodes by viewModel.nextEpisodes.collectAsStateWithLifecycle()
    LaunchedEffect(continueWatching) { viewModel.resolveNextEpisodes(continueWatching) }
    val ui = uiState
    val blocks by rememberHomeBlocks(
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

    val modeNow by rememberUpdatedState(mode)
    val filterNow by rememberUpdatedState(filter)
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
    val showSpinner by remember(blocks, uiState, feedLoading, loadingMore, filter) {
        derivedStateOf { (filter != HomeContentFilter.PLAYLIST && (loadingMore || feedLoading)) || (uiState is HomeUiState.Loading && mode == FeedMode.MAIN && blocks.size <= 1) }
    }

    // «Обновить» и жест «потянуть вниз» — одно действие; индикатор тянущегося жеста висит, пока идёт загрузка.
    var refreshing by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    val loadingNow by rememberUpdatedState(feedLoading || uiState is HomeUiState.Loading || (uiState as? HomeUiState.Success)?.isBackendLoading == true)
    fun doRefresh() { feedVm.refresh(); viewModel.loadCatalog(); refreshTick++ }
    LaunchedEffect(refreshTick) {
        if (refreshTick == 0) return@LaunchedEffect
        refreshing = true
        kotlinx.coroutines.delay(400)
        kotlinx.coroutines.withTimeoutOrNull(30_000) { snapshotFlow { loadingNow }.first { !it } }
        refreshing = false
    }

    Scaffold(
        // Шапка («Главная», обновить, настройки) — первым блоком списка; поиск живёт в нижней панели.
        bottomBar = { PhoneBottomBar(navController) }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).background(MaterialTheme.colorScheme.background)) {
            if (opening || (uiState as? HomeUiState.Success)?.isBackendLoading == true) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            androidx.compose.material3.pulltorefresh.PullToRefreshBox(
                isRefreshing = refreshing, onRefresh = { doRefresh() }, modifier = Modifier.fillMaxSize()
            ) {
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingM),
                contentPadding = PaddingValues(top = ZenithDimens.paddingS, bottom = ZenithDimens.paddingM),
                modifier = Modifier.fillMaxSize()
            ) {
                items(blocks, key = { it.key }) { b ->
                    when (b) {
                        is TopBlock -> PhoneHomeTop(
                            mode = mode, filter = filter,
                            onMode = { feedVm.setMode(it) },
                            onSections = { showSections = true },
                            onFilter = { f ->
                                if (mode != FeedMode.MAIN && f == HomeContentFilter.PLAYLIST) feedVm.setMode(FeedMode.MAIN)
                                filterIdx = HomeFilters.indexOf(f).coerceAtLeast(0)
                            },
                            onRefresh = { doRefresh() },
                            onSettings = { showSettings = true }
                        )
                        is ContinueBlock -> if (b.playlist) PhoneContinueRow(
                            title = "Продолжить из плейлиста", entries = b.entries, sourceLabels = b.labels,
                            onClick = { navController.navigate("player/$it") },
                            onLongClick = { navController.navigate("detail/$it") },
                            icon = Icons.Default.PlaylistPlay, tint = ZenithSecondary
                        ) else PhoneContinueRow(
                            title = "Продолжить просмотр", entries = b.entries, sourceLabels = b.labels,
                            onClick = { navController.navigate("player/$it") },
                            onLongClick = { navController.navigate("detail/$it") }
                        )
                        is EpisodesBlock -> EpisodesRow(schedule, continueWatching, pad = 16.dp, compact = true) { id -> navController.navigate("series/$id") }
                        is CatalogBlock -> PhoneCatalogRow(
                            title = b.title, movies = b.movies, onMovieClick = { navController.navigate("detail/$it") },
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
                                e, 118.dp, 177.dp, 16.dp, openItem,
                                { pid -> navController.navigate("person/$pid") },
                                tvBadge = true,
                                onMore = { c -> navController.navigate(categoryRoute(c)) },
                                catalog = feedVm.catalog,
                                onVisible = { item -> feedVm.checkCatalog(item) }
                            )
                            is FeedEntry.Tiles -> TileRow(e, feedVm, 16.dp) { tile -> navController.navigate(categoryRoute(tile.category)) }
                        }
                        is NoteBlock -> Column(Modifier.padding(horizontal = 16.dp)) {
                            Text(b.text, color = ZenithOnSurfaceVariant)
                            if (b.actionLabel != null && b.action != null) {
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    FeedChip(b.actionLabel, false, b.action)
                                    if (b.action2Label != null && b.action2 != null) FeedChip(b.action2Label, false, b.action2)
                                }
                            }
                        }
                    }
                }
                if (showSpinner) item(key = "spinner") {
                    Box(Modifier.fillMaxWidth().padding(ZenithDimens.paddingM), Alignment.Center) { CircularProgressIndicator() }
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
