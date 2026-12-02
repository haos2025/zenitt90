package com.platinum.ott.presentation.screens.feed

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.platinum.ott.core.platform.TmdbImage
import com.platinum.ott.feed.FeedCategory
import com.platinum.ott.feed.FeedEntry
import com.platinum.ott.feed.FeedItem
import com.platinum.ott.feed.FeedMode
import com.platinum.ott.feed.FeedTile
import com.platinum.ott.presentation.components.FocusRowCard
import com.platinum.ott.presentation.components.RowContentPadding
import com.platinum.ott.presentation.components.rememberRowFocusState
import com.platinum.ott.presentation.components.rowEntry
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant
import com.platinum.ott.ui.theme.ZenithSurface
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------------------------
// Общие элементы (работают и с пультом, и на сенсорном экране)
// ---------------------------------------------------------------------------------------------

/** Нажимаемая плашка с рамкой при фокусе (пульт) — основа чипов, строк настроек и кнопок. */
@Composable
private fun Pressable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    shape: Shape = RoundedCornerShape(50),
    content: @Composable RowScope.() -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    val bg = when {
        focused -> accent.copy(alpha = 0.30f)
        selected -> accent.copy(alpha = 0.18f)
        else -> Color.White.copy(alpha = 0.08f)
    }
    Row(
        modifier
            .clip(shape)
            .background(bg)
            .border(if (focused) 2.dp else 0.dp, accent, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
internal fun FeedChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Pressable(onClick, modifier, selected = selected) {
        Text(
            text, fontSize = 15.sp, maxLines = 1,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else ZenithOnSurface
        )
    }
}

@Composable
internal fun Poster(path: String?, title: String, widthPx: Int, heightPx: Int, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val request = remember(path, widthPx, heightPx) {
        TmdbImage.posterUrl(path, widthPx)?.let { ImageRequest.Builder(context).data(it).size(widthPx, heightPx).crossfade(true).build() }
    }
    if (request != null) {
        AsyncImage(
            model = request, contentDescription = title, contentScale = ContentScale.Crop, modifier = modifier,
            placeholder = ColorPainter(MaterialTheme.colorScheme.surface),
            error = ColorPainter(MaterialTheme.colorScheme.surfaceVariant)
        )
    }
}

@Composable
internal fun CardCaption(item: FeedItem, focused: Boolean, absent: Boolean = false) {
    Text(
        item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
        color = if (focused) ZenithOnSurface else ZenithOnSurface.copy(alpha = 0.8f)
    )
    val sub = buildString {
        if (item.year > 0) append(item.year)
        if (item.rating > 0.0) { if (isNotEmpty()) append(" · "); append("★ ").append(String.format(java.util.Locale.US, "%.1f", item.rating)) }
    }
    if (sub.isNotEmpty()) Text(sub, maxLines = 1, fontSize = 11.sp, color = ZenithOnSurfaceVariant)
    if (absent) Text("нет в каталоге", maxLines = 1, fontSize = 11.sp, color = ZenithOnSurfaceVariant.copy(alpha = 0.7f))
}

/** Красная метка «TV» в углу постера сериала. */
@Composable
internal fun TvBadge(modifier: Modifier = Modifier) {
    Box(
        modifier.padding(5.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFFD32F2F)).padding(horizontal = 5.dp, vertical = 1.dp)
    ) { Text("TV", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
}

internal fun categoryRoute(c: FeedCategory) =
    "feed_category?title=${Uri.encode(c.title)}&types=${c.types.joinToString(",")}&filter=${Uri.encode(c.filter)}&votes=${c.ratingVotes ?: 0}"

@Composable
internal fun PosterRow(
    entry: FeedEntry.Row, posterW: Dp, posterH: Dp, startPad: Dp,
    onItem: (FeedItem) -> Unit, onPerson: (Int) -> Unit,
    tvBadge: Boolean = false,
    onMore: ((FeedCategory) -> Unit)? = null,
    /** Результаты проверки каталога (FeedViewModel.catalog) и вызов проверки для карточки; null — пометок нет. */
    catalog: Map<String, String>? = null,
    onVisible: ((FeedItem) -> Unit)? = null
) {
    val focus = rememberRowFocusState()
    val density = LocalDensity.current
    val wPx = with(density) { posterW.roundToPx() }
    val hPx = with(density) { posterH.roundToPx() }
    Column {
        Text(
            entry.title, style = MaterialTheme.typography.titleMedium, color = ZenithOnSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = startPad + 6.dp, end = startPad)
        )
        Spacer(Modifier.height(4.dp))
        LazyRow(
            state = focus.listState,
            contentPadding = PaddingValues(start = startPad, end = startPad, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.rowEntry(focus)
        ) {
            itemsIndexed(entry.items, key = { i, it -> "${i}_${it.key}" }) { index, item ->
                if (onVisible != null) LaunchedEffect(item.key) { onVisible(item) }
                val absent = catalog?.get(item.key) == ""
                FocusRowCard(
                    width = posterW, imageHeight = posterH, state = focus, index = index,
                    onClick = { onItem(item) },
                    image = {
                        Poster(item.posterPath, item.title, wPx, hPx, Modifier.fillMaxSize().alpha(if (absent) 0.45f else 1f))
                        if (tvBadge && item.isTv) TvBadge(Modifier.align(Alignment.TopStart))
                    },
                    caption = { f -> CardCaption(item, f, absent) }
                )
            }
            val more = entry.more
            if (more != null && onMore != null) {
                item(key = "more_${entry.id}") {
                    FocusRowCard(
                        width = posterW, imageHeight = posterH, state = focus, index = entry.items.size,
                        onClick = { onMore(more) },
                        image = {
                            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
                                Text("Ещё  ›", color = ZenithOnSurface, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
                            }
                        },
                        caption = { }
                    )
                }
            }
            val pid = entry.personId
            if (pid != null) {
                item(key = "person_$pid") {
                    FocusRowCard(
                        width = posterW, imageHeight = posterH, state = focus, index = entry.items.size + 1,
                        onClick = { onPerson(pid) },
                        image = {
                            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
                                Text("Об актёре", color = ZenithOnSurface, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
                            }
                        },
                        caption = { }
                    )
                }
            }
        }
    }
}

@Composable
private fun TileFace(tile: FeedTile, vm: FeedViewModel) {
    var url by remember(tile.id) { mutableStateOf<String?>(null) }
    var resolved by remember(tile.id) { mutableStateOf(tile.logoKind == null || tile.logoId == null) }
    LaunchedEffect(tile.id) {
        val kind = tile.logoKind; val id = tile.logoId
        if (kind != null && id != null) { url = vm.logoUrl(kind, id); resolved = true }
    }
    val bg = when {
        tile.lightBackground -> Color(0xFFEDEDED)
        tile.logoKind == null -> Color.hsv(((tile.id.hashCode() and 0x7fffffff) % 360).toFloat(), 0.45f, 0.36f)
        else -> Color(0xFF22222B)
    }
    Box(Modifier.fillMaxSize().background(bg), contentAlignment = Alignment.Center) {
        val u = url
        if (u != null) {
            AsyncImage(
                model = u, contentDescription = tile.title, contentScale = ContentScale.Fit,
                colorFilter = if (tile.whiteLogo) ColorFilter.tint(Color.White) else null,
                modifier = Modifier.fillMaxSize().padding(14.dp)
            )
        } else if (resolved) {
            Text(
                tile.title, color = if (tile.lightBackground) Color(0xFF111111) else Color.White, fontWeight = FontWeight.Bold,
                fontSize = 15.sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(8.dp)
            )
        }
    }
}

@Composable
internal fun TileRow(entry: FeedEntry.Tiles, vm: FeedViewModel, startPad: Dp, onTile: (FeedTile) -> Unit) {
    val focus = rememberRowFocusState()
    Column {
        Text(
            entry.title, style = MaterialTheme.typography.titleMedium, color = ZenithOnSurface,
            modifier = Modifier.padding(start = startPad + 6.dp)
        )
        Spacer(Modifier.height(4.dp))
        LazyRow(
            state = focus.listState,
            contentPadding = PaddingValues(start = startPad, end = startPad, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.rowEntry(focus)
        ) {
            itemsIndexed(entry.tiles, key = { _, t -> t.id }) { index, tile ->
                FocusRowCard(
                    width = 150.dp, imageHeight = 84.dp, state = focus, index = index,
                    onClick = { onTile(tile) },
                    image = { TileFace(tile, vm) },
                    caption = { }
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Лента
// ---------------------------------------------------------------------------------------------

/**
 * Лента подборок (как плагин SURS для Lampa). Один экран и для ТВ, и для телефона; боковую панель / нижнюю
 * панель добавляет вызывающая сторона (ZenithNavHost).
 */
@Composable
fun FeedScreen(navController: NavHostController, isTv: Boolean, vm: FeedViewModel = hiltViewModel()) {
    val entries by vm.entries.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val loadingMore by vm.loadingMore.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    var showSettings by remember { mutableStateOf(false) }
    var opening by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    val chipRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) { vm.ensureStarted() }

    val startPad = if (isTv) 24.dp else 12.dp
    val posterW = if (isTv) 120.dp else 110.dp
    val posterH = if (isTv) 180.dp else 165.dp

    val openItem: (FeedItem) -> Unit = { item ->
        if (!opening) {
            opening = true
            scope.launch {
                try {
                    val id = vm.resolve(item)
                    navController.navigate(if (id != null) "detail/$id" else "tmdb/${if (item.isTv) "tv" else "movie"}/${item.tmdbId}")
                } finally { opening = false }
            }
        }
    }

    LaunchedEffect(listState, entries.size) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index to listState.layoutInfo.totalItemsCount }
            .collect { (last, total) -> if (last != null && last >= total - 3) vm.loadMore() }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .then(if (isTv) Modifier.padding(top = 16.dp) else Modifier.statusBarsPadding())
    ) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = startPad, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FeedMode.values().forEach { m ->
                item(key = m.id) {
                    FeedChip(
                        m.label, selected = m == mode, onClick = { vm.setMode(m) },
                        modifier = if (m == mode) Modifier.focusRequester(chipRequester) else Modifier
                    )
                }
            }
            item(key = "refresh") { FeedChip("Обновить", false, { vm.reload() }) }
            item(key = "settings") { FeedChip("Настройки", false, { showSettings = true }) }
        }
        if (opening) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = startPad))
        Spacer(Modifier.height(6.dp))

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                entries.isEmpty() && loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                entries.isEmpty() -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Не удалось собрать ленту", color = ZenithOnSurface)
                    Text("Проверьте интернет и ключ TMDB", color = ZenithOnSurfaceVariant, fontSize = 13.sp)
                    Spacer(Modifier.height(12.dp))
                    FeedChip("Повторить", false, { vm.reload() })
                }
                else -> LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier.onPreviewKeyEvent { e ->
                        // Вверх из верхнего ряда — на кнопки режимов, если штатный поиск фокуса ничего не нашёл.
                        if (isTv && e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp) {
                            if (!focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Up)) {
                                try { chipRequester.requestFocus() } catch (_: Exception) {}
                            }
                            true
                        } else false
                    }
                ) {
                    itemsIndexed(entries, key = { i, e -> "${i}_${e.id}" }) { _, entry ->
                        when (entry) {
                            is FeedEntry.Row -> PosterRow(entry, posterW, posterH, startPad, openItem, { pid -> navController.navigate("person/$pid") }, tvBadge = true, onMore = { c -> navController.navigate(categoryRoute(c)) })
                            is FeedEntry.Tiles -> TileRow(entry, vm, startPad) { tile -> navController.navigate(categoryRoute(tile.category)) }
                        }
                    }
                    if (loadingMore) item(key = "more") {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    }
                }
            }
        }
    }

    if (showSettings) FeedSettingsDialog(vm, onDismiss = { changed ->
        showSettings = false
        if (changed) vm.reload()
    })
}

// ---------------------------------------------------------------------------------------------
// Страница каталога (по плитке стриминга / жанра / студии)
// ---------------------------------------------------------------------------------------------

@Composable
fun FeedCategoryScreen(navController: NavHostController, isTv: Boolean, vm: FeedCategoryViewModel = hiltViewModel()) {
    val items by vm.items.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val type by vm.type.collectAsStateWithLifecycle()
    val sort by vm.sort.collectAsStateWithLifecycle()
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf(false) }
    val cat = vm.category
    val pad = if (isTv) 24.dp else 12.dp
    val cell = if (isTv) 130.dp else 108.dp

    LaunchedEffect(gridState, items.size) {
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
            .collect { last -> if (last != null && last >= items.size - 9) vm.loadMore() }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .then(if (isTv) Modifier.padding(top = 16.dp) else Modifier.statusBarsPadding())
    ) {
        Row(Modifier.padding(horizontal = pad), verticalAlignment = Alignment.CenterVertically) {
            if (!isTv) {
                FeedChip("←", false, { navController.popBackStack() })
                Spacer(Modifier.width(10.dp))
            }
            Text(cat.title, style = MaterialTheme.typography.titleLarge, color = ZenithOnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = pad, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (cat.types.size > 1) {
                cat.types.forEach { t -> item(key = "t_$t") { FeedChip(if (t == "movie") "Фильмы" else "Сериалы", t == type, { vm.setType(t) }) } }
            }
            vm.sorts().forEach { s -> item(key = "s_${s.key}_$type") { FeedChip(s.title, s.key == sort, { vm.setSort(s.key) }) } }
        }
        if (opening) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = pad))

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                items.isEmpty() && loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                items.isEmpty() -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (error) "Не удалось загрузить" else "Ничего не найдено", color = ZenithOnSurface)
                    Spacer(Modifier.height(12.dp))
                    FeedChip("Повторить", false, { vm.reload() })
                }
                else -> LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(cell),
                    contentPadding = PaddingValues(start = pad, end = pad, top = 8.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    gridItemsIndexed(items, key = { _, it -> it.key }) { _, item ->
                        GridPoster(item) {
                            if (!opening) {
                                opening = true
                                scope.launch {
                                    try {
                                        val id = vm.resolve(item)
                                        navController.navigate(if (id != null) "detail/$id" else "tmdb/${if (item.isTv) "tv" else "movie"}/${item.tmdbId}")
                                    } finally { opening = false }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GridPoster(item: FeedItem, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    val density = LocalDensity.current
    val wPx = with(density) { 150.dp.roundToPx() }
    val hPx = with(density) { 225.dp.roundToPx() }
    Column {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(if (focused) 3.dp else 0.dp, accent, RoundedCornerShape(10.dp))
                .onFocusChanged { focused = it.isFocused }
                .clickable(onClick = onClick)
        ) { Poster(item.posterPath, item.title, wPx, hPx, Modifier.fillMaxSize()) }
        Spacer(Modifier.height(4.dp))
        CardCaption(item, focused)
    }
}

// ---------------------------------------------------------------------------------------------
// Настройки ленты
// ---------------------------------------------------------------------------------------------

private val FlagGroups = listOf(
    "Тренды и стриминги" to listOf("trending" to "Тренды недели", "streaming" to "Глобальные стриминги", "streaming_rus" to "Российские стриминги"),
    "Фильмы" to listOf("movies_global" to "Мировые", "movies_rus" to "Российские", "top_movie" to "Топ по жанрам", "period_movie" to "Топ по периодам"),
    "Сериалы" to listOf("tv_global" to "Мировые", "tv_rus" to "Российские", "tv_kor" to "Корейские", "tv_tr" to "Турецкие", "top_tv" to "Топ по жанрам", "period_tv" to "Топ по периодам"),
    "Остальное" to listOf("keywords" to "По темам (космос, зомби…)", "collections" to "Франшизы", "persons" to "Актёры", "persons_rus" to "Российские актёры"),
    "Плитки" to listOf("tiles" to "Показывать плитки", "tiles_streaming" to "Стриминги", "tiles_genres" to "Жанры", "tiles_studios" to "Студии")
)
private val FlagDefaults = mapOf("tv_kor" to false)
private val VoteSteps = listOf(0, 5, 10, 25, 50, 100)
private val AgeSteps = listOf("", "0+", "6+", "12+", "16+", "18+")
private val AsianLabels = listOf("ничего", "мангу и донхуа", "мангу, донхуа и аниме")

@Composable
private fun SettingLine(label: String, value: String, onClick: () -> Unit) {
    Pressable(onClick, Modifier.fillMaxWidth().padding(vertical = 2.dp), shape = RoundedCornerShape(10.dp)) {
        Text(label, Modifier.weight(1f), color = ZenithOnSurface, fontSize = 15.sp)
        Text(value, color = MaterialTheme.colorScheme.primary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = ZenithOnSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
}

/** onDismiss(changed): changed = true, если что-то повлияло на набор рядов (ленту надо собрать заново). */
@Composable
internal fun FeedSettingsDialog(vm: FeedViewModel, onDismiss: (changed: Boolean) -> Unit) {
    val prefs = vm.prefs
    var changed by remember { mutableStateOf(false) }
    val flags = remember { mutableStateMapOf<String, Boolean>().apply { FlagGroups.flatMap { it.second }.forEach { (k, _) -> put(k, prefs.flag(k, FlagDefaults[k] ?: true)) } } }
    var minVotes by remember { mutableStateOf(prefs.minVotes) }
    var cyr by remember { mutableStateOf(prefs.cyrillicOnly) }
    var noAsian by remember { mutableStateOf(prefs.noKoreanIndian) }
    var obscure by remember { mutableStateOf(prefs.hideObscure) }
    var age by remember { mutableStateOf(prefs.age) }
    var asian by remember { mutableStateOf(prefs.excludeAsian) }
    var url by remember { mutableStateOf(vm.connectedUrl) }
    var connected by remember { mutableStateOf(vm.connectedUrl.isNotBlank()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Dialog(onDismissRequest = { onDismiss(changed) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                Modifier.fillMaxWidth(0.94f).widthIn(max = 640.dp).fillMaxHeight(0.92f)
                    .clip(RoundedCornerShape(16.dp)).background(ZenithSurface).padding(18.dp)
            ) {
                Text("Настройки ленты", style = MaterialTheme.typography.titleLarge, color = ZenithOnSurface)
                Text("Подборки ниже действуют в режиме «Основная».", color = ZenithOnSurfaceVariant, fontSize = 12.sp)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    FlagGroups.forEach { (group, list) ->
                        SectionTitle(group)
                        list.forEach { (key, label) ->
                            val on = flags[key] ?: true
                            SettingLine(label, if (on) "Вкл" else "Выкл") {
                                flags[key] = !on; prefs.setFlag(key, !on); changed = true
                            }
                        }
                    }
                    SectionTitle("Фильтры")
                    SettingLine("Без корейских и индийских", if (noAsian) "Вкл" else "Выкл") { noAsian = !noAsian; prefs.noKoreanIndian = noAsian; changed = true }
                    SettingLine("Без малоизвестных", if (obscure) "Вкл" else "Выкл") { obscure = !obscure; prefs.hideObscure = obscure; changed = true }
                    SettingLine("Минимум голосов", minVotes.toString()) {
                        minVotes = VoteSteps[(VoteSteps.indexOf(minVotes) + 1).mod(VoteSteps.size)]; prefs.minVotes = minVotes; changed = true
                    }
                    SettingLine("Только с русским названием или описанием", if (cyr) "Вкл" else "Выкл") { cyr = !cyr; prefs.cyrillicOnly = cyr; changed = true }
                    SettingLine("Возраст (Россия)", if (age.isEmpty()) "любой" else age) {
                        age = AgeSteps[(AgeSteps.indexOf(age) + 1).mod(AgeSteps.size)]; prefs.age = age; changed = true
                    }
                    SettingLine("Исключать", AsianLabels[asian.coerceIn(0, 2)]) {
                        asian = (asian + 1) % 3; prefs.excludeAsian = asian; changed = true
                    }
                    SectionTitle("Подключение своего набора")
                    Text(
                        "Ссылка на JSON-файл: списки стримингов, жанров, студий, франшиз и актёров. Недостающее берётся из встроенного набора.",
                        color = ZenithOnSurfaceVariant, fontSize = 12.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = url, onValueChange = { url = it }, singleLine = true,
                        placeholder = { Text("https://…/feed.json") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FeedChip(if (busy) "Подключаю…" else "Подключить", false, {
                            if (!busy && url.isNotBlank()) {
                                busy = true; status = ""
                                scope.launch {
                                    val r = vm.connect(url)
                                    busy = false
                                    r.onSuccess { status = it; connected = true; changed = true }
                                    r.onFailure { status = "Ошибка: " + (it.message ?: "не удалось") }
                                }
                            }
                        })
                        if (connected) FeedChip("Отключить", false, { vm.disconnect(); connected = false; url = ""; status = "Набор отключён"; changed = true })
                    }
                    if (status.isNotEmpty()) Text(status, color = ZenithOnSurface, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    FeedChip("Сбросить", false, {
                        vm.resetPrefs()
                        flags.keys.toList().forEach { flags[it] = FlagDefaults[it] ?: true }
                        minVotes = prefs.minVotes; noAsian = prefs.noKoreanIndian; obscure = prefs.hideObscure; cyr = prefs.cyrillicOnly; age = prefs.age; asian = prefs.excludeAsian
                        changed = true
                    })
                    Spacer(Modifier.width(8.dp))
                    FeedChip("Готово", true, { onDismiss(changed) })
                }
            }
        }
    }
}
