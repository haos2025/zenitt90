package com.platinum.ott.presentation.phone.screens

import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant
import com.platinum.ott.navigation.navigateContent
import com.platinum.ott.ui.theme.ZenithOnSurface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.platinum.ott.domain.model.TmdbMetadata
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.platinum.ott.core.platform.TmdbImage
import androidx.compose.ui.unit.dp
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.presentation.components.CastRow
import com.platinum.ott.presentation.components.RecommendationsRow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavHostController
import com.platinum.ott.presentation.screens.detail.DetailUiState
import com.platinum.ott.presentation.screens.detail.DetailViewModel
import com.platinum.ott.presentation.screens.favorites.MoveToFolderDialog
import com.platinum.ott.ui.theme.*
import android.widget.Toast
import kotlinx.coroutines.launch

@Composable
fun PhoneDetailScreen(movieId: String, navController: NavHostController, seriesId: String? = null, tmdbId: Int? = null, tmdbIsTv: Boolean = false, viewModel: DetailViewModel = hiltViewModel()) {
    // Сериал открывается в этом же окне (seriesId != null): шапка как у фильма, ниже серии (PhoneSeriesDetail).
    LaunchedEffect(movieId, seriesId, tmdbId) {
        when {
            seriesId != null -> viewModel.loadSeries(seriesId)
            tmdbId != null -> viewModel.loadTmdb(tmdbId, tmdbIsTv)
            else -> viewModel.load(movieId)
        }
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val folders by viewModel.folders.collectAsStateWithLifecycle(initialValue = emptyList())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Как и на TV: диалог выбора папки только при добавлении, снятие с
    // избранного — сразу (PROMPT_FAVORITES_REDESIGN.md, п.2).
    var showAddFavoriteDialog by remember(movieId) { mutableStateOf(false) }
    val seriesState = (uiState as? DetailUiState.Success)?.takeIf { it.series != null }
    // Сериал — свой ленивый список (сотни серий), а не общий verticalScroll: вложить LazyColumn в прокрутку нельзя.
    if (seriesState != null) PhoneSeriesDetail(seriesState, seriesState.series!!, seriesId ?: movieId, navController, viewModel)
    else Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(ZenithDimens.paddingM)) {
        when (val state = uiState) {
            is DetailUiState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            // Эпизод сериала — сразу уводим на общий экран сериала вместо
            // отдельной детальной карточки (см. DetailViewModel.load()).
            // popUpTo убирает саму карточку-редирект из бэкстека — иначе
            // "Назад" с экрана сериала вернул бы на пустой промежуточный шаг.
            is DetailUiState.RedirectToSeries -> LaunchedEffect(state.seriesId) {
                navController.navigate("series/${state.seriesId}") { popUpTo("detail/{movieId}") { inclusive = true } }
            }
            is DetailUiState.Error -> Text("⚠ ${state.message}", color = MaterialTheme.colorScheme.error)
            is DetailUiState.Success -> {
                // Раньше здесь тоже не было ни одной картинки — только текст.
                // hasRealBackdrop разделяет два принципиально разных случая:
                // настоящий TMDB backdrop_path — это широкое кадрированное
                // изображение, ему Crop идёт естественно. А когда TMDB-метаданных
                // нет (для M3U/Xtream-каналов это почти всегда так — это не
                // фильмы, TMDB их не находит) и мы просто берём movie.poster —
                // это маленький квадратный логотип канала, и Crop на всю
                // ширину экрана растягивал/обрезал его до неузнаваемости
                // (видно на скриншотах — обрезанные по краям буквы логотипа).
                val context = LocalContext.current
                val density = LocalDensity.current
                val widthPx = with(density) { (LocalConfiguration.current.screenWidthDp.dp - ZenithDimens.paddingM * 2).roundToPx() }
                val heightPx = with(density) { 220.dp.roundToPx() }
                val hasRealBackdrop = !state.metadata?.backdropPath.isNullOrBlank()
                // Та же ступень, что и в TV DetailScreen.kt: перед тем как
                // падать на movie.poster (для Xtream/M3U — почти всегда
                // streamIcon, скриншот кадра от провайдера, не постер),
                // пробуем настоящий постер TMDB — он часто есть даже когда
                // backdrop_path пуст.
                val tmdbPosterUrl = TmdbImage.posterUrl(state.metadata?.posterPath, (widthPx * 0.6f).toInt())
                val imageUrl = TmdbImage.backdropUrl(state.metadata?.backdropPath, widthPx)
                    ?: tmdbPosterUrl
                    ?: state.movie.poster.ifBlank { null }
                val request = remember(imageUrl, widthPx, heightPx) {
                    imageUrl?.let { ImageRequest.Builder(context).data(it).size(widthPx, heightPx).crossfade(true).build() }
                }
                if (request != null) {
                    AsyncImage(
                        model = request,
                        contentDescription = state.movie.title,
                        contentScale = if (hasRealBackdrop) ContentScale.Crop else ContentScale.Fit,
                        placeholder = ColorPainter(MaterialTheme.colorScheme.surface),
                        error = ColorPainter(MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth().height(220.dp).clip(ZenithShapeMedium)
                            .background(MaterialTheme.colorScheme.surface)
                    )
                    Spacer(Modifier.height(ZenithDimens.paddingM))
                }
                Text(state.movie.title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.ExtraBold, color = ZenithOnSurface)
                state.metadata?.let { m ->
                    // Год / длительность / рейтинг / жанры — «таблетки», как на TV
                    // (DetailScreen.kt). Пустые части пропускаем; ряд прокручивается
                    // по горизонтали, чтобы длинный список жанров не ломал экран.
                    val pills = listOfNotNull(
                        state.movie.year.takeIf { it > 0 }?.toString(),
                        state.movie.duration.takeIf { it.isNotBlank() }
                    )
                    val genres = m.genres.orEmpty().split(',', '/').map { it.trim() }.filter { it.isNotEmpty() }.take(4)
                    if (pills.isNotEmpty() || m.voteAverage != null || genres.isNotEmpty()) {
                        Row(
                            modifier = Modifier.padding(top = ZenithDimens.paddingS).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS)
                        ) {
                            m.voteAverage?.let { PhoneDetailPill("★ $it", ZenithWarning, ZenithWarning.copy(alpha = 0.16f)) }
                            pills.forEach { PhoneDetailPill(it, ZenithOnSurface, ZenithSurfaceVariant) }
                            genres.forEach { PhoneDetailPill(it, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)) }
                        }
                    }
                    m.overview?.let { overview ->
                        // Тот же паттерн, что и в DetailScreen.kt (TV) —
                        // клэмп в 4 строки + "Показать полностью"/"Свернуть",
                        // тумблер только когда текст реально обрезается
                        // (onTextLayout.hasVisualOverflow). На телефоне
                        // тумблер — обычный clickable, фокуса пультом здесь
                        // нет, реальный тап работает всегда.
                        var isOverviewExpanded by remember(movieId) { mutableStateOf(false) }
                        var isOverviewExpandable by remember(movieId) { mutableStateOf(false) }
                        Text(
                            overview,
                            color = ZenithOnSurface.copy(0.8f),
                            modifier = Modifier.padding(top = ZenithDimens.paddingS),
                            maxLines = if (isOverviewExpanded) Int.MAX_VALUE else 4,
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = { if (!isOverviewExpanded) isOverviewExpandable = it.hasVisualOverflow }
                        )
                        if (isOverviewExpandable) {
                            Text(
                                if (isOverviewExpanded) "Свернуть" else "Показать полностью",
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = ZenithDimens.paddingXS).clickable { isOverviewExpanded = !isOverviewExpanded }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(ZenithDimens.paddingM))
                Row(horizontalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS)) {
                    Button(onClick = { navController.navigate("player/$movieId") }, enabled = !state.tmdbOnly, modifier = Modifier.weight(1f)) { Text(if (state.tmdbOnly) "Нет в каталоге" else if (state.watchProgress != null) "Продолжить" else "Смотреть") }
                    // Добавление показывает выбор папки, снятие — сразу, без
                    // диалога. Отметка "аниме" убрана с этого экрана — теперь
                    // только в едином меню на карточке в FavoritesScreen
                    // (PROMPT_FAVORITES_REDESIGN.md, п.1/п.3).
                    if (!state.tmdbOnly) com.platinum.ott.presentation.components.PhoneFavoritePill(isFavorite = state.isFavorite, onClick = {
                        when {
                            state.isFavorite -> viewModel.removeFavorite(movieId)
                            folders.isEmpty() -> viewModel.addFavorite(movieId, state.movie.title, state.movie.poster, null)
                            else -> showAddFavoriteDialog = true
                        }
                    })
                }
                if (!state.tmdbOnly && com.platinum.ott.domain.ContentIdKind.isWebCatalogContent(movieId)) {
                    androidx.compose.material3.TextButton(onClick = {
                        viewModel.hideFromWebArchive(movieId, state.movie.title)
                        Toast.makeText(context, "Скрыто из веб-архива. Вернуть: Источники → Веб-архив", Toast.LENGTH_LONG).show()
                        navController.popBackStack()
                    }) { Text("Скрыть из веб-архива") }
                }
                // Карусель актёров (п.4) — как на TV, не рисуется, если пусто.
                if (state.metadata?.cast?.isNotEmpty() == true) {
                    Spacer(Modifier.height(ZenithDimens.paddingM))
                    CastRow(state.metadata.cast, onMemberClick = { member -> navController.navigateContent("person/${member.id}") })
                }
                // "Смотрите также" (п.5) — только когда TMDB нашёл совпадение.
                if (state.recommendations.isNotEmpty()) {
                    Spacer(Modifier.height(ZenithDimens.paddingM))
                    RecommendationsRow(state.recommendations, onItemClick = { rec ->
                        scope.launch {
                            val foundId = viewModel.findInCatalog(rec)
                            if (foundId != null) navController.navigateContent("detail/$foundId")
                            else navController.navigateContent("tmdb/${if (rec.isTv) "tv" else "movie"}/${rec.tmdbId}")
                        }
                    })
                }
                if (showAddFavoriteDialog) {
                    MoveToFolderDialog(
                        folders = folders,
                        onSelect = { folderId ->
                            viewModel.addFavorite(movieId, state.movie.title, state.movie.poster, folderId)
                            showAddFavoriteDialog = false
                        },
                        onDismiss = { showAddFavoriteDialog = false }
                    )
                }
            }
        }
    }
}

/** Таблетка метаданных на экране фильма (год, длительность, рейтинг, жанр). */
@Composable
internal fun PhoneDetailPill(text: String, textColor: Color, background: Color) {
    Text(
        text,
        color = textColor,
        maxLines = 1,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(background)
            .padding(horizontal = 12.dp, vertical = 5.dp)
    )
}
