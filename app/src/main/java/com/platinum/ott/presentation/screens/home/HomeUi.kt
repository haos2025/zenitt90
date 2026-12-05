package com.platinum.ott.presentation.screens.home

import android.content.Context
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
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.platinum.ott.data.local.entity.WatchHistoryEntity
import com.platinum.ott.feed.FeedMode
import com.platinum.ott.presentation.components.MovieCard
import com.platinum.ott.presentation.components.RowHeader
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------------------------------------
// Новый внешний вид главной (ТВ): шапка, плитки с линейными иконками, капсула фильтра, ряды продолжения.
// Телефонная главная пока использует прежние HomeTop/HomeTile из HomeScreen.kt (переделка — отдельный этап).
// ---------------------------------------------------------------------------------------------

private val SurfaceSoft = Color.White.copy(alpha = 0.05f)

/** Шапка: «Главная · Zenith», часы и дата, круглые кнопки «Обновить» и «Настройки». Поиска здесь нет — он слева в панели. */
@Composable
internal fun HomeHeaderTv(pad: Dp, onRefresh: () -> Unit, onSettings: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(15_000)
        }
    }
    val minute = now / 60_000
    val locale = remember { Locale.forLanguageTag("ru") }
    val time = remember(minute) { SimpleDateFormat("HH:mm", locale).format(Date(now)) }
    val date = remember(minute) {
        SimpleDateFormat("EEEE, d MMMM", locale).format(Date(now)).replaceFirstChar { it.uppercase() }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Главная", fontSize = 38.sp, fontWeight = FontWeight.Bold, color = ZenithOnSurface)
        Text(
            "Zenith", fontSize = 20.sp, fontWeight = FontWeight.Medium, color = ZenithOnSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, top = 8.dp)
        )
        Spacer(Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End) {
            Text(time, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface)
            Text(date, fontSize = 15.sp, color = ZenithOnSurfaceVariant, maxLines = 1)
        }
        Spacer(Modifier.width(28.dp))
        RoundIconButton(Icons.Outlined.Refresh, "Обновить", onRefresh)
        Spacer(Modifier.width(12.dp))
        RoundIconButton(Icons.Outlined.Settings, "Настройки главной", onSettings)
    }
}

@Composable
private fun RoundIconButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.08f else 1f, animationSpec = tween(120), label = "roundBtnScale")
    val accent = MaterialTheme.colorScheme.primary
    Box(
        Modifier.size(56.dp).zIndex(if (focused) 1f else 0f)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(if (focused) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.07f))
            .border(if (focused) 3.dp else 0.dp, accent, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = if (focused) accent else ZenithOnSurface, modifier = Modifier.size(28.dp))
    }
}

/** Тёмная плитка верхней полосы: большая линейная иконка и подпись. Выбранная (режим ленты) подсвечена акцентом. */
@Composable
internal fun HomeIconTile(
    label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit,
    width: Dp = 196.dp, height: Dp = 112.dp
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, animationSpec = tween(120), label = "iconTileScale")
    val accent = MaterialTheme.colorScheme.primary
    val shape: Shape = RoundedCornerShape(22.dp)
    Box(
        Modifier.size(width, height).zIndex(if (focused) 1f else 0f)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(
                when {
                    focused -> accent.copy(alpha = 0.20f)
                    selected -> accent.copy(alpha = 0.14f)
                    else -> SurfaceSoft
                }
            )
            .border(if (focused) 3.dp else if (selected) 1.5.dp else 0.dp, accent, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Icon(icon, contentDescription = null, tint = if (selected || focused) accent else ZenithOnSurface, modifier = Modifier.size(40.dp))
            Text(label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Капсула «Всё · Фильмы · Сериалы · Мой плейлист». */
@Composable
internal fun HomeFilterCapsule(filter: HomeContentFilter, onFilter: (HomeContentFilter) -> Unit, pad: Dp) {
    Row(Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 6.dp)) {
        Row(
            Modifier.clip(RoundedCornerShape(28.dp)).background(SurfaceSoft).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            HomeFilters.forEach { f -> CapsuleSegment(f.label, f == filter) { onFilter(f) } }
        }
    }
}

@Composable
private fun CapsuleSegment(text: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(24.dp)
    Box(
        Modifier.height(44.dp).clip(shape)
            .background(
                when {
                    selected -> accent
                    focused -> Color.White.copy(alpha = 0.14f)
                    else -> Color.Transparent
                }
            )
            .border(if (focused) 2.dp else 0.dp, if (selected) Color.White else accent, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, fontSize = 17.sp, maxLines = 1,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else ZenithOnSurface
        )
    }
}

/** Вся верхняя часть главной ТВ: шапка, плитки, капсула. */
@Composable
internal fun HomeTopTv(
    mode: FeedMode, filter: HomeContentFilter,
    onMode: (FeedMode) -> Unit, onSections: () -> Unit, onChannels: () -> Unit,
    onFavorites: () -> Unit, onHistory: () -> Unit,
    onFilter: (HomeContentFilter) -> Unit, onRefresh: () -> Unit, onSettings: () -> Unit,
    pad: Dp = 56.dp
) {
    Column {
        HomeHeaderTv(pad, onRefresh, onSettings)
        Spacer(Modifier.height(10.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = pad, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "t_fav") { HomeIconTile("Избранное", Icons.Outlined.FavoriteBorder, false, onFavorites) }
            item(key = "t_hist") { HomeIconTile("История", Icons.Outlined.History, false, onHistory) }
            item(key = "t_sections") { HomeIconTile("Разделы", Icons.Outlined.GridView, false, onSections) }
            item(key = "t_new") {
                HomeIconTile("Новинки Мир", Icons.Outlined.Public, mode == FeedMode.NEW, { onMode(if (mode == FeedMode.NEW) FeedMode.MAIN else FeedMode.NEW) })
            }
            item(key = "t_rus") {
                HomeIconTile("Новинки Россия", Icons.Outlined.Flag, mode == FeedMode.RUS, { onMode(if (mode == FeedMode.RUS) FeedMode.MAIN else FeedMode.RUS) })
            }
            item(key = "t_kids") {
                HomeIconTile("Детское", Icons.Outlined.ChildCare, mode == FeedMode.KIDS, { onMode(if (mode == FeedMode.KIDS) FeedMode.MAIN else FeedMode.KIDS) })
            }
            item(key = "t_channels") { HomeIconTile("Каналы", Icons.Outlined.Tv, false, onChannels) }
        }
        HomeFilterCapsule(filter, onFilter, pad)
    }
}

// ---------------------------------------------------------------------------------------------
// Ряды «Продолжить …»
// ---------------------------------------------------------------------------------------------

/** «ещё 25 мин» / «ещё 1 ч 20 мин»; для просмотренного — «Просмотрено». */
internal fun remainingLabel(e: WatchHistoryEntity): String? {
    if (e.completed) return "Просмотрено"
    if (e.durationMs <= 0L) return null
    val left = ((e.durationMs - e.positionMs) / 60_000L).coerceAtLeast(1L)
    return if (left >= 60) "ещё ${left / 60} ч ${left % 60} мин" else "ещё $left мин"
}

/** Один ряд «Продолжить»: только широкие карточки, прогресс внизу, подпись «ещё N мин». */
@Composable
internal fun ContinueRow(
    title: String, entries: List<WatchHistoryEntity>, onClick: (String) -> Unit,
    pad: Dp = 56.dp, icon: ImageVector? = null, tint: Color = ZenithOnSurface
) {
    Column {
        RowHeader(title, startPad = pad, large = true, icon = icon, tint = tint)
        LazyRow(
            contentPadding = PaddingValues(horizontal = pad, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            items(entries.distinctBy { it.contentId }, key = { it.contentId }) { entry ->
                MovieCard(
                    title = entry.title, poster = entry.poster ?: "", year = 0, onClick = { onClick(entry.contentId) },
                    progress = if (entry.durationMs > 0) (entry.positionMs.toFloat() / entry.durationMs).coerceIn(0f, 1f) else null,
                    subtitle = remainingLabel(entry),
                    // Все карточки ряда — одной формы (широкие); вписывание — по реальной картинке.
                    wide = true,
                    autoScale = true
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Форма карточек ряда плейлиста: выбирается один раз на весь ряд — по большинству обложек
// ---------------------------------------------------------------------------------------------

private object CoverShape {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    fun cached(key: String): Boolean? = cache[key]

    /** true — большинство обложек горизонтальные (кадр 16:9), false — вертикальные постеры. */
    suspend fun detect(context: Context, key: String, urls: List<String>): Boolean {
        cache[key]?.let { return it }
        val result = withContext(Dispatchers.IO) {
            val loader = context.imageLoader
            var wide = 0
            var total = 0
            for (u in urls) {
                val req = ImageRequest.Builder(context).data(u).size(160, 160).allowHardware(false).build()
                val res = withTimeoutOrNull(4_000L) { loader.execute(req) }
                val d = (res as? SuccessResult)?.drawable ?: continue
                if (d.intrinsicHeight > 0 && d.intrinsicWidth > 0) {
                    total++
                    if (d.intrinsicWidth.toFloat() / d.intrinsicHeight > 1.2f) wide++
                }
            }
            // Ничего не удалось загрузить — вид по умолчанию (широкий), в кэш не пишем: попробуем в следующий раз.
            if (total == 0) null else wide * 2 >= total
        }
        if (result != null) cache[key] = result
        return result ?: true
    }
}

/**
 * Форма карточек ряда плейлиста по первым обложкам: true — широкие, false — постеры.
 * Пока обложки не опрошены (или их нет) — широкие, как раньше; результат запоминается на сессию.
 */
@Composable
fun rememberCoversWide(rowKey: String, covers: List<String>): Boolean {
    val context = LocalContext.current
    val sample = remember(covers) { covers.filter { it.startsWith("http") }.take(8) }
    val cacheKey = "$rowKey|${sample.firstOrNull().orEmpty()}|${sample.size}"
    var wide by remember(cacheKey) { mutableStateOf(CoverShape.cached(cacheKey) ?: true) }
    LaunchedEffect(cacheKey) {
        if (sample.isEmpty()) return@LaunchedEffect
        wide = CoverShape.detect(context.applicationContext, cacheKey, sample)
    }
    return wide
}
