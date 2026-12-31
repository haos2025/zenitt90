package com.platinum.ott.presentation.phone.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.platinum.ott.domain.model.Movie
import com.platinum.ott.presentation.components.RowHeader
import com.platinum.ott.presentation.screens.home.rememberCoversWide
import com.platinum.ott.ui.theme.CardSection
import com.platinum.ott.ui.theme.CardStyle
import com.platinum.ott.ui.theme.LocalAppearance
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithSecondary

/**
 * Ряд каталога / плейлиста на телефоне. Карточки — PhoneCard (подпись под картинкой), форма одна на весь ряд:
 * для рядов Zenith — из настройки «Внешний вид», для рядов плейлиста ([autoShape]) — по большинству обложек.
 */
@Composable
fun PhoneCatalogRow(
    title: String,
    movies: List<Movie>,
    onMovieClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    resolvedPosters: Map<String, String> = emptyMap(),
    onResolvePoster: (Movie, Int) -> Unit = { _, _ -> },
    isPlaylistRow: Boolean = false,
    autoShape: Boolean = false,
    // Форма из настроек источника (true — широкие, false — постеры); null — не задана.
    forceWide: Boolean? = null,
    rowKey: String = title,
    onMore: (() -> Unit)? = null
) {
    val density = LocalDensity.current
    val wideStyle = LocalAppearance.current.styleOf(CardSection.MOVIES) == CardStyle.WIDE
    val coversWide: Boolean? = if (autoShape) rememberCoversWide(rowKey, remember(movies) { movies.map { it.poster } }) else null
    val rowWide = forceWide ?: coversWide ?: wideStyle
    val posterWidthPx = remember(density) { with(density) { 118.dp.roundToPx() } }
    val distinctMovies = remember(movies) { movies.distinctBy { it.id } }

    Column(modifier = modifier) {
        RowHeader(
            title = title, startPad = 16.dp,
            icon = if (isPlaylistRow) Icons.Default.PlaylistPlay else null,
            tint = if (isPlaylistRow) ZenithSecondary else ZenithOnSurface,
            onMore = onMore
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(distinctMovies, key = { it.id }) { movie ->
                LaunchedEffect(movie.id) { onResolvePoster(movie, posterWidthPx) }
                PhoneCard(
                    title = movie.title,
                    subtitle = listOfNotNull(movie.year.takeIf { it > 0 }?.toString(), movie.rating.takeIf { it > 0.0 }?.let { "★ %.1f".format(it) }).joinToString(" · "),
                    poster = resolvedPosters[movie.id] ?: movie.poster,
                    wide = rowWide,
                    onClick = { onMovieClick(movie.id) }
                )
            }
        }
    }
}
