package com.platinum.ott.presentation.phone.components

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.combinedClickable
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
        Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.07f))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = ZenithOnSurface, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun PhoneIconTile(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Column(
        Modifier.size(92.dp, 80.dp).clip(com.platinum.ott.ui.theme.ZenithShapeSmall)
            .background(if (selected) accent.copy(alpha = 0.16f) else SurfaceSoft)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { if (selected) stateDescription = "Включено" }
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
    onMode: (FeedMode) -> Unit, onSections: () -> Unit,
    onFilter: (HomeContentFilter) -> Unit, onRefresh: () -> Unit, onSettings: () -> Unit,
    pad: Dp = 16.dp
) {
    val accent = MaterialTheme.colorScheme.primary
    Column {
        PhoneHomeHeader(pad, onRefresh, onSettings)
        Spacer(Modifier.height(14.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = pad), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
        }
        Spacer(Modifier.height(12.dp))
        // Сегменты одинаковой ширины делят строку поровну: на любом экране (в т.ч. 320–360 dp) все четыре помещаются.
        Row(
            Modifier.padding(horizontal = pad).fillMaxWidth().clip(com.platinum.ott.ui.theme.ZenithShapePill).background(SurfaceSoft).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            HomeFilters.forEach { f ->
                val selected = f == filter
                Box(
                    Modifier.weight(1f).clip(com.platinum.ott.ui.theme.ZenithShapePill)
                        .background(if (selected) accent else Color.Transparent)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onFilter(f) })
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        shortLabel(f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary else ZenithOnSurfaceVariant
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
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhoneCard(
    title: String, subtitle: String?, poster: String, wide: Boolean, onClick: () -> Unit,
    progress: Float? = null,
    onLongClick: (() -> Unit)? = null
) {
    // Размер карточки — настройка «Внешний вид → размер» (как на ТВ): 0,85 / 1 / 1,15 / 1,3 от базового.
    val k = LocalAppearance.current.sizeMultiplier
    val w = (if (wide) 224.dp else 118.dp) * k
    val h = (if (wide) 126.dp else 177.dp) * k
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
    Column(Modifier.width(w).let { m -> if (onLongClick != null) m.combinedClickable(onClick = onClick, onLongClick = onLongClick) else m.clickable(onClick = onClick) }) {
        Box(Modifier.size(w, h).clip(com.platinum.ott.ui.theme.ZenithShapeSmall).background(SurfaceSoft)) {
            if (request != null) {
                AsyncImage(
                    model = request, contentDescription = title, contentScale = scale, modifier = Modifier.fillMaxSize(),
                    // Широкий кадр обрезается по верхнему краю: лица обычно в верхней части и не отрезаются.
                    alignment = if (wide) Alignment.TopCenter else Alignment.Center,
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
    icon: ImageVector? = null, tint: Color = ZenithOnSurface, pad: Dp = 16.dp,
    onLongClick: ((String) -> Unit)? = null,
    sourceLabels: Map<String, String> = emptyMap()
) {
    Column {
        RowHeader(title, startPad = pad, icon = icon, tint = tint)
        val distinctEntries = remember(entries) { entries.distinctBy { it.contentId } }
        LazyRow(contentPadding = PaddingValues(horizontal = pad, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(distinctEntries, key = { it.contentId }) { e ->
                PhoneCard(
                    title = e.title, subtitle = listOfNotNull(sourceLabels[e.contentId], remainingLabel(e)).joinToString(" · ").ifBlank { null }, poster = e.poster ?: "", wide = true,
                    onClick = { onClick(e.contentId) },
                    progress = if (e.durationMs > 0) (e.positionMs.toFloat() / e.durationMs).coerceIn(0f, 1f) else null,
                    onLongClick = onLongClick?.let { f -> { f(e.contentId) } }
                )
            }
        }
    }
}
