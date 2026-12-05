package com.platinum.ott.presentation.phone.components

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChildCare
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.platinum.ott.data.local.entity.WatchHistoryEntity
import com.platinum.ott.feed.FeedMode
import com.platinum.ott.presentation.components.RowHeader
import com.platinum.ott.presentation.screens.home.HomeContentFilter
import com.platinum.ott.presentation.screens.home.HomeFilters
import com.platinum.ott.presentation.screens.home.remainingLabel
import com.platinum.ott.ui.theme.ImageScaleMode
import com.platinum.ott.ui.theme.LocalAppearance
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant
import kotlin.math.abs

// ---------------------------------------------------------------------------------------------
// Новый внешний вид главной телефона (по макету): шапка, плитки с иконками, капсула фильтра,
// карточки двух форм (постер 118×177 и широкая 224×126) с подписью под картинкой.
// ---------------------------------------------------------------------------------------------

private val SurfaceSoft = Color.White.copy(alpha = 0.06f)

/** Шапка телефона: «Главная», круглые кнопки «Обновить» и «Настройки ленты». Поиск — в нижней панели. */
@Composable
fun PhoneHomeHeader(pad: Dp, onRefresh: () -> Unit, onSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = pad + 2.dp, end = pad, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Главная", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = ZenithOnSurface, modifier = Modifier.weight(1f))
        PhoneRoundButton(Icons.Outlined.Refresh, "Обновить", onRefresh)
        Spacer(Modifier.width(8.dp))
        PhoneRoundButton(Icons.Outlined.Tune, "Настройки ленты", onSettings)
    }
}

@Composable
private fun PhoneRoundButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.07f)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = ZenithOnSurface, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun PhoneIconTile(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Column(
        Modifier.size(92.dp, 80.dp).clip(RoundedCornerShape(18.dp))
            .background(if (selected) accent.copy(alpha = 0.16f) else SurfaceSoft)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) accent else ZenithOnSurface, modifier = Modifier.size(28.dp))
        Spacer(Modifier.height(5.dp))
        Text(
            label, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface,
            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis
        )
    }
}

private fun shortLabel(f: HomeContentFilter) = if (f == HomeContentFilter.PLAYLIST) "Плейлист" else f.label

/** Вся верхняя часть главной телефона: шапка, плитки, капсула «Всё · Фильмы · Сериалы · Плейлист». */
@Composable
fun PhoneHomeTop(
    mode: FeedMode, filter: HomeContentFilter,
    onMode: (FeedMode) -> Unit, onSections: () -> Unit, onChannels: () -> Unit,
    onFavorites: () -> Unit, onHistory: () -> Unit,
    onFilter: (HomeContentFilter) -> Unit, onRefresh: () -> Unit, onSettings: () -> Unit,
    pad: Dp = 16.dp
) {
    val accent = MaterialTheme.colorScheme.primary
    Column {
        PhoneHomeHeader(pad, onRefresh, onSettings)
        Spacer(Modifier.height(14.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = pad), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = "t_fav") { PhoneIconTile("Избранное", Icons.Outlined.FavoriteBorder, false, onFavorites) }
            item(key = "t_hist") { PhoneIconTile("История", Icons.Outlined.History, false, onHistory) }
            item(key = "t_sections") { PhoneIconTile("Разделы", Icons.Outlined.GridView, false, onSections) }
            item(key = "t_new") {
                PhoneIconTile("Новинки Мир", Icons.Outlined.Public, mode == FeedMode.NEW) { onMode(if (mode == FeedMode.NEW) FeedMode.MAIN else FeedMode.NEW) }
            }
            item(key = "t_rus") {
                PhoneIconTile("Новинки Россия", Icons.Outlined.Flag, mode == FeedMode.RUS) { onMode(if (mode == FeedMode.RUS) FeedMode.MAIN else FeedMode.RUS) }
            }
            item(key = "t_kids") {
                PhoneIconTile("Детское", Icons.Outlined.ChildCare, mode == FeedMode.KIDS) { onMode(if (mode == FeedMode.KIDS) FeedMode.MAIN else FeedMode.KIDS) }
            }
            item(key = "t_channels") { PhoneIconTile("Каналы", Icons.Outlined.Tv, false, onChannels) }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.padding(horizontal = pad).clip(RoundedCornerShape(999.dp)).background(SurfaceSoft).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            HomeFilters.forEach { f ->
                val selected = f == filter
                Box(
                    Modifier.clip(RoundedCornerShape(999.dp))
                        .background(if (selected) accent else Color.Transparent)
                        .clickable { onFilter(f) }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        shortLabel(f), fontSize = 14.sp, maxLines = 1,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary else Color(0xFFC9D3E5)
                    )
                }
            }
        }
    }
}

/**
 * Карточка телефона: картинка (постер 118×177 или широкая 224×126), под ней название и подпись.
 * Форма задаётся рядом ([wide]) и внутри ряда не меняется. [progress] — полоса просмотра внизу картинки.
 */
@Composable
fun PhoneCard(
    title: String, subtitle: String?, poster: String, wide: Boolean, onClick: () -> Unit,
    progress: Float? = null
) {
    val w = if (wide) 224.dp else 118.dp
    val h = if (wide) 126.dp else 177.dp
    val density = LocalDensity.current
    val context = LocalContext.current
    val wPx = with(density) { w.roundToPx() }
    val hPx = with(density) { h.roundToPx() }
    var aspect by remember(poster) { mutableStateOf<Float?>(null) }
    val cardAspect = w.value / h.value
    val scale = when (LocalAppearance.current.imageScale) {
        ImageScaleMode.FILL -> ContentScale.Crop
        ImageScaleMode.FIT -> ContentScale.Fit
        ImageScaleMode.AUTO -> {
            val a = aspect
            if (a == null || abs(a / cardAspect - 1f) < 0.4f) ContentScale.Crop else ContentScale.Fit
        }
    }
    val request = remember(poster, wPx, hPx) {
        if (poster.isBlank()) null else ImageRequest.Builder(context).data(poster).size(wPx, hPx).crossfade(true).build()
    }
    Column(Modifier.width(w).clickable(onClick = onClick)) {
        Box(Modifier.size(w, h).clip(RoundedCornerShape(14.dp)).background(SurfaceSoft)) {
            if (request != null) {
                AsyncImage(
                    model = request, contentDescription = title, contentScale = scale, modifier = Modifier.fillMaxSize(),
                    onSuccess = {
                        val d = it.result.drawable
                        if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) aspect = d.intrinsicWidth.toFloat() / d.intrinsicHeight
                    }
                )
            } else {
                Text(
                    title, color = ZenithOnSurfaceVariant, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 4,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.Center).padding(8.dp)
                )
            }
            if (progress != null && progress > 0f) {
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.22f))) {
                    Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!subtitle.isNullOrBlank()) {
            Text(subtitle, fontSize = 12.5.sp, color = ZenithOnSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/** Ряд «Продолжить …» на телефоне: широкие карточки с прогрессом и подписью «ещё N мин». */
@Composable
fun PhoneContinueRow(
    title: String, entries: List<WatchHistoryEntity>, onClick: (String) -> Unit,
    icon: ImageVector? = null, tint: Color = ZenithOnSurface, pad: Dp = 16.dp
) {
    Column {
        RowHeader(title, startPad = pad, icon = icon, tint = tint)
        LazyRow(contentPadding = PaddingValues(horizontal = pad, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(entries.distinctBy { it.contentId }, key = { it.contentId }) { e ->
                PhoneCard(
                    title = e.title, subtitle = remainingLabel(e), poster = e.poster ?: "", wide = true,
                    onClick = { onClick(e.contentId) },
                    progress = if (e.durationMs > 0) (e.positionMs.toFloat() / e.durationMs).coerceIn(0f, 1f) else null
                )
            }
        }
    }
}
