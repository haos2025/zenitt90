package com.platinum.ott.presentation.phone.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.filled.Movie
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
import com.platinum.ott.navigation.navigateToTab
import com.platinum.ott.presentation.components.MovieCard
import com.platinum.ott.presentation.phone.components.PhoneCatalogRow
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
import com.platinum.ott.presentation.screens.home.HomeTop
import com.platinum.ott.presentation.screens.home.HomeUiState
import com.platinum.ott.presentation.screens.home.HomeViewModel
import com.platinum.ott.presentation.screens.home.NoteBlock
import com.platinum.ott.presentation.screens.home.SectionsDialog
import com.platinum.ott.presentation.screens.home.TopBlock
import com.platinum.ott.presentation.screens.home.buildHomeBlocks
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
    val blocks = remember(uiState, continueWatching, schedule, entries, mode, filter, genrePriority, feedLoading) {
        buildHomeBlocks(
            uiState, continueWatching, schedule, entries, mode, filter, genrePriority, feedLoading,
            onRetryCatalog = { viewModel.loadCatalog() },
            onSources = { navController.navigate("sources") },
            onRetryFeed = { feedVm.reload() }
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
                feedVm.loadMore()
                if (modeNow == FeedMode.MAIN && filterNow == HomeContentFilter.ALL) viewModel.loadMore()
            }
        }
    }
    val showSpinner by remember(blocks, uiState, feedLoading, loadingMore) {
        derivedStateOf { loadingMore || feedLoading || (uiState is HomeUiState.Loading && mode == FeedMode.MAIN && blocks.size <= 1) }
    }

    Scaffold(
        // «Поиск» живёт в нижней панели, «Сериалы» — отдельный экран, поэтому здесь только значок сериалов.
        topBar = {
            TopAppBar(
                title = { Text("ZENITH", color = MaterialTheme.colorScheme.primary) },
                actions = {
                    IconButton(onClick = { navController.navigateToTab("series") }) { Icon(Icons.Default.Movie, "Сериалы") }
                }
            )
        },
        bottomBar = { PhoneBottomBar(navController) }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).background(MaterialTheme.colorScheme.background)) {
            if (opening || (uiState as? HomeUiState.Success)?.isBackendLoading == true) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingM),
                contentPadding = PaddingValues(top = ZenithDimens.paddingS, bottom = ZenithDimens.paddingM),
                modifier = Modifier.fillMaxSize()
            ) {
                items(blocks, key = { it.key }) { b ->
                    when (b) {
                        is TopBlock -> HomeTop(
                            mode = mode, filter = filter,
                            onMode = { feedVm.setMode(it) },
                            onSections = { showSections = true },
                            onChannels = { navController.navigateToTab("channels") },
                            onFilter = { f -> filterIdx = if (f == filter) 0 else HomeFilters.indexOf(f) },
                            onRefresh = { feedVm.reload(); viewModel.loadCatalog() },
                            onSettings = { showSettings = true },
                            pad = 12.dp, tileSize = 92.dp,
                            extraTiles = listOf<Pair<String, () -> Unit>>(
                                "Избранное" to { navController.navigateToTab("favorites") },
                                "История" to { navController.navigateToTab("history") },
                                "Настройки" to { navController.navigateToTab("settings") }
                            )
                        )
                        is ContinueBlock -> PhoneContinueWatchingRow(entries = continueWatching, onClick = { navController.navigate("detail/$it") })
                        is EpisodesBlock -> EpisodesRow(schedule, continueWatching, pad = 12.dp, compact = true) { id -> navController.navigate("series/$id") }
                        is CatalogBlock -> PhoneCatalogRow(
                            title = b.title, movies = b.movies, onMovieClick = { navController.navigate("detail/$it") },
                            resolvedPosters = viewModel.resolvedPosters,
                            onResolvePoster = { movie, widthPx -> viewModel.resolvePosterIfNeeded(movie, widthPx) },
                            isPlaylistRow = b.playlist
                        )
                        is FeedBlock -> when (val e = b.entry) {
                            is FeedEntry.Row -> PosterRow(
                                e, 110.dp, 165.dp, 12.dp, openItem,
                                { pid -> navController.navigate("person/$pid") },
                                tvBadge = true,
                                onMore = { c -> navController.navigate(categoryRoute(c)) },
                                catalog = feedVm.catalog,
                                onVisible = { item -> feedVm.checkCatalog(item) }
                            )
                            is FeedEntry.Tiles -> TileRow(e, feedVm, 12.dp) { tile -> navController.navigate(categoryRoute(tile.category)) }
                        }
                        is NoteBlock -> Column(Modifier.padding(horizontal = 12.dp)) {
                            Text(b.text, color = ZenithOnSurfaceVariant)
                            if (b.actionLabel != null && b.action != null) {
                                Spacer(Modifier.height(8.dp))
                                FeedChip(b.actionLabel, false, b.action)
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

@Composable
private fun PhoneContinueWatchingRow(entries: List<WatchHistoryEntity>, onClick: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = "Продолжить просмотр",
            style = MaterialTheme.typography.titleMedium,
            color = ZenithOnSurface,
            modifier = Modifier.padding(horizontal = ZenithDimens.paddingM, vertical = ZenithDimens.paddingS)
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = ZenithDimens.paddingM),
            horizontalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS)
        ) {
            items(entries, key = { it.contentId }) { entry ->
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
