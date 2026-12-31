package com.platinum.ott.presentation.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.domain.model.Movie
import com.platinum.ott.presentation.components.CardCollection
import com.platinum.ott.presentation.components.MovieCard
import com.platinum.ott.presentation.components.PosterListRow
import com.platinum.ott.ui.theme.CardSection
import com.platinum.ott.ui.theme.ZenithOnSurface

/**
 * Передаёт экрану «весь ряд» то, что было на главной: название, все карточки и (общий со всей главной) словарь
 * найденных постеров. Хранится в памяти: если система выгрузила приложение, экран просто закрывается.
 */
object CatalogRowHolder {
    @Volatile internal var title: String = ""
    @Volatile internal var movies: List<Movie> = emptyList()
    @Volatile internal var playlist: Boolean = false
    @Volatile internal var posters: Map<String, String> = emptyMap()

    fun open(title: String, movies: List<Movie>, playlist: Boolean, posters: Map<String, String>) {
        this.title = title; this.movies = movies; this.playlist = playlist; this.posters = posters
    }
}

/** «Ещё ›» у ряда каталога или плейлиста: все карточки ряда сеткой (вид — по настройке «Внешний вид»). */
@Composable
fun CatalogRowScreen(navController: NavHostController, isTv: Boolean) {
    val movies = CatalogRowHolder.movies
    val posters = CatalogRowHolder.posters
    val isPlaylist = CatalogRowHolder.playlist
    LaunchedEffect(movies.isEmpty()) { if (movies.isEmpty()) navController.popBackStack() }
    if (movies.isEmpty()) return

    fun posterOf(m: Movie) = posters[m.id] ?: m.poster
    fun subtitleOf(m: Movie) = listOfNotNull(
        m.year.takeIf { it > 0 }?.toString(),
        m.rating.takeIf { it > 0.0 }?.let { "★ %.1f".format(java.util.Locale.US, it) }
    ).joinToString(" · ").ifBlank { null }

    val start = if (isTv) ZenithDimens.tvOverscanPadding else ZenithDimens.paddingSM
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .padding(top = if (isTv) ZenithDimens.tvOverscanPadding else ZenithDimens.paddingS)
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = start), verticalAlignment = Alignment.CenterVertically) {
            if (!isTv) {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = ZenithOnSurface)
                }
            }
            Text(
                CatalogRowHolder.title, color = ZenithOnSurface, fontWeight = FontWeight.Bold,
                fontSize = if (isTv) 30.sp else 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(ZenithDimens.paddingS))
        CardCollection(
            items = movies,
            key = { it.id },
            section = CardSection.MOVIES,
            isTv = isTv,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = start, end = start, top = 8.dp, bottom = if (isTv) ZenithDimens.tvOverscanPadding else ZenithDimens.paddingM),
            horizontalGap = ZenithDimens.paddingS,
            verticalGap = ZenithDimens.paddingSM,
            listItem = { m, _ ->
                PosterListRow(
                    title = m.title, poster = posterOf(m), subtitle = subtitleOf(m),
                    onClick = { navController.navigate("detail/${m.id}") }
                )
            },
            cardItem = { m, _, wide ->
                MovieCard(
                    title = m.title, poster = posterOf(m), year = m.year, rating = m.rating.takeIf { it > 0.0 },
                    onClick = { navController.navigate("detail/${m.id}") },
                    contentScale = if (isPlaylist) androidx.compose.ui.layout.ContentScale.Fit else androidx.compose.ui.layout.ContentScale.Crop,
                    logoPadding = !isPlaylist && !wide,
                    wide = wide,
                    autoScale = isPlaylist || wide
                )
            }
        )
    }
}
