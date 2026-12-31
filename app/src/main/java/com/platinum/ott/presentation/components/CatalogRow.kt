package com.platinum.ott.presentation.components

import com.platinum.ott.ui.theme.ZenithOnSurface
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material3.Icon
import androidx.tv.material3.*
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.domain.model.Movie
import com.platinum.ott.ui.theme.ZenithSecondary

/**
 * Горизонтальный ряд каталога с заголовком секции.
 * LazyRow поддерживает D-pad навигацию и фокус из коробки.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun CatalogRow(
    title: String,
    movies: List<Movie>,
    onMovieClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    // ROADMAP.md п.11: TMDB-постеры в сетке каталога. Раньше карточки везде
    // показывали movie.poster напрямую (для backend-контента это чаще
    // скриншот кадра, не постер) — resolvedPosters/onResolvePoster
    // приходят от HomeViewModel (см. HomeScreen.kt), дефолты пустые, чтобы
    // CatalogRow не ломался для мест, где его вызывают без этой логики.
    resolvedPosters: Map<String, String> = emptyMap(),
    onResolvePoster: (Movie, Int) -> Unit = { _, _ -> },
    // Решение 4 PROMPT_HOME_FEED_REDESIGN.md — "Мой плейлист" визуально
    // отличается от рядов бэкенд-каталога: акцентная иконка/цвет заголовка.
    // По умолчанию false, чтобы не ломать другие места, вызывающие
    // CatalogRow без этой логики (сейчас — только HomeScreen.kt).
    isPlaylistRow: Boolean = false,
    // Ряд плейлиста: форма карточек (постер или широкая) выбирается ОДИН раз на весь ряд — по большинству обложек.
    // Остальные ряды берут форму из настройки «Внешний вид». Ключ нужен, чтобы запомнить выбор для ряда.
    autoShape: Boolean = false,
    // Форма из настроек источника (true — широкие, false — постеры); null — не задана.
    forceWide: Boolean? = null,
    rowKey: String = title,
    /** «Ещё ›» в заголовке: открыть весь ряд отдельным экраном; null — ряд показан целиком. */
    onMore: (() -> Unit)? = null
) {
    val density = LocalDensity.current
    // ZenithDimens.cardWidth — @Composable get() (адаптивен по WindowSize,
    // см. Platform.kt), его нельзя читать внутри лямбды remember{} (та не
    // @Composable-контекст, "invocations can only happen from..." на CI) —
    // читаем здесь, в теле composable-функции, а не внутри remember.
    val cardWidth = ZenithDimens.cardWidth
    // Форма карточек в рядах — настройка «Внешний вид» (Список в рядах не имеет смысла и считается постером).
    val wideStyle = com.platinum.ott.ui.theme.LocalAppearance.current.styleOf(com.platinum.ott.ui.theme.CardSection.MOVIES) == com.platinum.ott.ui.theme.CardStyle.WIDE
    val coversWide: Boolean? = if (autoShape) com.platinum.ott.presentation.screens.home.rememberCoversWide(rowKey, remember(movies) { movies.map { it.poster } }) else null
    val rowWide = forceWide ?: coversWide ?: wideStyle
    val posterWidthPx = remember(density, cardWidth) { with(density) { cardWidth.roundToPx() } }
    // Ряд помнит последнюю карточку с фокусом и прокрутку; экран — в каком ряду фокус стоял (возврат с карточки фильма).
    val focus = rememberTrackedRowFocus(rowKey)
    val distinctMovies = remember(movies) { movies.distinctBy { it.id } }

    Column(modifier = modifier) {
        com.platinum.ott.presentation.components.RowHeader(
            title = title, startPad = 56.dp, large = true,
            icon = if (isPlaylistRow) Icons.Default.PlaylistPlay else null,
            tint = if (isPlaylistRow) ZenithSecondary else ZenithOnSurface,
            onMore = onMore
        )

        LazyRow(
            state = focus.listState,
            modifier = Modifier.fillMaxWidth().rowEntry(focus),
            contentPadding         = PaddingValues(start = tvStartPad(56.dp), end = 56.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement  = Arrangement.spacedBy(16.dp)
        ) {
            itemsIndexed(
                items = distinctMovies,
                key   = { _, m -> m.id }   // стабильные ключи для Compose-рекомпозиции
            ) { index, movie ->
                // Срабатывает, когда карточка КОМПОЗИРУЕТСЯ — LazyRow композирует
                // только элементы рядом с видимой областью, так что это и есть
                // "запрос под видимые карточки" без отдельного viewport-трекинга.
                LaunchedEffect(movie.id) { onResolvePoster(movie, posterWidthPx) }
                MovieCard(
                    title    = movie.title,
                    year     = movie.year,
                    poster = resolvedPosters[movie.id] ?: movie.poster,
                    onClick  = { onMovieClick(movie.id) },
                    rating = movie.rating.takeIf { it > 0.0 },
                    contentScale = if (isPlaylistRow) androidx.compose.ui.layout.ContentScale.Fit else androidx.compose.ui.layout.ContentScale.Crop,
                    // Ряд плейлиста — серии/фильмы (широкие кадры): вписываем на всю ширину, без полей.
                    logoPadding = !isPlaylistRow && !rowWide,
                    // Форма — одна на весь ряд (rowWide); способ вписывания (Crop/Fit) — по реальной картинке.
                    wide = rowWide,
                    autoScale = isPlaylistRow || rowWide,
                    focusRequester = focus.requesterFor(index),
                    onFocused = { focus.lastIndex = index; focus.onFocus?.invoke() }
                )
            }
        }
    }
}
