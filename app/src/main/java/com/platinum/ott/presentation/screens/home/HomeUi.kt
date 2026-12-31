package com.platinum.ott.presentation.screens.home

import com.platinum.ott.presentation.components.focusHalo
import com.platinum.ott.presentation.components.tvStartPad
import com.platinum.ott.presentation.components.focusRingColor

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
import androidx.compose.foundation.lazy.itemsIndexed
import com.platinum.ott.presentation.components.rememberTrackedRowFocus
import com.platinum.ott.presentation.components.rowEntry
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
import androidx.compose.ui.focus.focusRequester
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
// Телефонная главная — свои компоненты в presentation/phone/screens/PhoneHomeUi.kt.
// ---------------------------------------------------------------------------------------------

private val SurfaceSoft = Color.White.copy(alpha = 0.05f)

/** Шапка: «Главная · Zenith», часы и дата, круглые кнопки «Обновить» и «Настройки». Поиска здесь нет — он слева в панели. */
@Composable
internal fun HomeHeaderTv(pad: Dp, onRefresh: () -> Unit, onSettings: () -> Unit, refreshState: Int = 0) {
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
        SimpleDateFormat("EEE, d MMM", locale).format(Date(now)).replaceFirstChar { it.uppercase() }
    }
    Row(
        Modifier.fillMaxWidth().padding(start = tvStartPad(pad), end = pad, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Главная", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = ZenithOnSurface)
        Text(
            "Zenith", fontSize = 18.sp, fontWeight = FontWeight.Medium, color = ZenithOnSurfaceVariant,
            modifier = Modifier.padding(start = 14.dp, top = 6.dp)
        )
        Spacer(Modifier.weight(1f))
        // Часы и дата — одной компактной строкой (раньше два яруса по 28 и 15 sp занимали почти всю высоту шапки).
        Text(time, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface)
        Text("  ·  $date", fontSize = 16.sp, color = ZenithOnSurfaceVariant, maxLines = 1)
        Spacer(Modifier.width(24.dp))
        if (refreshState == 2) {
            Text("Обновлено", fontSize = 16.sp, color = ZenithOnSurfaceVariant, modifier = Modifier.padding(end = 12.dp))
        }
        RoundIconButton(Icons.Outlined.Refresh, "Обновить", onRefresh, busy = refreshState == 1)
        Spacer(Modifier.width(12.dp))
        RoundIconButton(Icons.Outlined.Settings, "Настройки главной", onSettings)
    }
}

@Composable
private fun RoundIconButton(icon: ImageVector, description: String, onClick: () -> Unit, busy: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.08f else 1f, animationSpec = tween(120), label = "roundBtnScale")
    val accent = MaterialTheme.colorScheme.primary
    Box(
        Modifier.size(56.dp).zIndex(if (focused) 1f else 0f)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .focusHalo(focused, CircleShape)
            .clip(CircleShape)
            .background(if (focused) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.07f))
            .border(if (focused) 3.dp else 0.dp, focusRingColor(), CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (busy) {
            // Идёт обновление: вместо значка — крутилка (повторное нажатие пока допустимо, оно просто перезапустит загрузку).
            androidx.compose.material3.CircularProgressIndicator(
                modifier = Modifier.size(26.dp), strokeWidth = 3.dp, color = if (focused) accent else ZenithOnSurface
            )
        } else {
            Icon(icon, contentDescription = description, tint = if (focused) accent else ZenithOnSurface, modifier = Modifier.size(28.dp))
        }
    }
}

/** Тёмная плитка верхней полосы: большая линейная иконка и подпись. Выбранная (режим ленты) подсвечена акцентом. */
@Composable
internal fun HomeIconTile(
    label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit,
    width: Dp = 196.dp, height: Dp = 84.dp,
    focusRequester: androidx.compose.ui.focus.FocusRequester? = null,
    onFocused: () -> Unit = {}
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, animationSpec = tween(120), label = "iconTileScale")
    val accent = MaterialTheme.colorScheme.primary
    val shape: Shape = com.platinum.ott.ui.theme.ZenithShapeSmall
    Box(
        Modifier.size(width, height).zIndex(if (focused) 1f else 0f)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .focusHalo(focused, shape)
            .clip(shape)
            .background(
                when {
                    focused -> accent.copy(alpha = 0.20f)
                    selected -> accent.copy(alpha = 0.14f)
                    else -> SurfaceSoft
                }
            )
            .border(if (focused) 3.dp else if (selected) 1.5.dp else 0.dp, if (focused) focusRingColor() else accent, shape)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }
            .clickable(onClick = onClick)
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Icon(icon, contentDescription = null, tint = if (selected || focused) accent else ZenithOnSurface, modifier = Modifier.size(30.dp))
            Text(label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Капсула «Всё · Фильмы · Сериалы · Мой плейлист». */
@Composable
internal fun HomeFilterCapsule(filter: HomeContentFilter, onFilter: (HomeContentFilter) -> Unit, pad: Dp) {
    Row(Modifier.fillMaxWidth().padding(start = tvStartPad(pad), end = pad, top = 6.dp, bottom = 6.dp)) {
        Row(
            Modifier.clip(com.platinum.ott.ui.theme.ZenithShapePill).background(SurfaceSoft).padding(4.dp),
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
    val shape = com.platinum.ott.ui.theme.ZenithShapePill
    Box(
        Modifier.height(44.dp).clip(shape)
            .background(
                when {
                    selected -> accent
                    focused -> Color.White.copy(alpha = 0.14f)
                    else -> Color.Transparent
                }
            )
            .border(if (focused) 2.dp else 0.dp, if (selected) Color.White else focusRingColor(), shape)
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
    onMode: (FeedMode) -> Unit, onSections: () -> Unit,
    onFilter: (HomeContentFilter) -> Unit, onRefresh: () -> Unit, onSettings: () -> Unit,
    pad: Dp = 56.dp,
    /** 0 — ничего, 1 — идёт обновление, 2 — только что обновлено. */
    refreshState: Int = 0,
    /** Ключ блока для памяти фокуса экрана: после возврата с карточки фокус встаёт на ту же плитку. */
    focusKey: String? = null
) {
    val focus = rememberTrackedRowFocus(focusKey)
    Column {
        HomeHeaderTv(pad, onRefresh, onSettings, refreshState)
        Spacer(Modifier.height(10.dp))
        LazyRow(
            state = focus.listState,
            modifier = Modifier.rowEntry(focus),
            contentPadding = PaddingValues(start = tvStartPad(pad), end = pad, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "t_sections") {
                HomeIconTile("Разделы", Icons.Outlined.GridView, false, onSections,
                    focusRequester = focus.requesterFor(0), onFocused = { focus.lastIndex = 0; focus.onFocus?.invoke() })
            }
            item(key = "t_new") {
                HomeIconTile("Новинки Мир", Icons.Outlined.Public, mode == FeedMode.NEW, { onMode(if (mode == FeedMode.NEW) FeedMode.MAIN else FeedMode.NEW) },
                    focusRequester = focus.requesterFor(1), onFocused = { focus.lastIndex = 1; focus.onFocus?.invoke() })
            }
            item(key = "t_rus") {
                HomeIconTile("Новинки Россия", Icons.Outlined.Flag, mode == FeedMode.RUS, { onMode(if (mode == FeedMode.RUS) FeedMode.MAIN else FeedMode.RUS) },
                    focusRequester = focus.requesterFor(2), onFocused = { focus.lastIndex = 2; focus.onFocus?.invoke() })
            }
            item(key = "t_kids") {
                HomeIconTile("Детское", Icons.Outlined.ChildCare, mode == FeedMode.KIDS, { onMode(if (mode == FeedMode.KIDS) FeedMode.MAIN else FeedMode.KIDS) },
                    focusRequester = focus.requesterFor(3), onFocused = { focus.lastIndex = 3; focus.onFocus?.invoke() })
            }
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
    pad: Dp = 56.dp, icon: ImageVector? = null, tint: Color = ZenithOnSurface,
    /** Долгое нажатие на карточку (открыть карточку фильма/сериала); onClick — запуск с места остановки. */
    onLongClick: ((String) -> Unit)? = null,
    /** Ключ ряда для памяти фокуса экрана (возврат с карточки фильма на ту же карточку). */
    focusKey: String? = null,
    /** contentId → название источника (подпись на карточке, если источников плейлиста несколько). */
    sourceLabels: Map<String, String> = emptyMap()
) {
    val focus = rememberTrackedRowFocus(focusKey)
    val distinctEntries = remember(entries) { entries.distinctBy { it.contentId } }
    Column {
        RowHeader(title, startPad = pad, large = true, icon = icon, tint = tint)
        LazyRow(
            state = focus.listState,
            modifier = Modifier.rowEntry(focus),
            contentPadding = PaddingValues(start = tvStartPad(pad), end = pad, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            itemsIndexed(distinctEntries, key = { _, e -> e.contentId }) { index, entry ->
                MovieCard(
                    title = entry.title, poster = entry.poster ?: "", year = 0, onClick = { onClick(entry.contentId) },
                    progress = if (entry.durationMs > 0) (entry.positionMs.toFloat() / entry.durationMs).coerceIn(0f, 1f) else null,
                    subtitle = listOfNotNull(sourceLabels[entry.contentId], remainingLabel(entry)).joinToString(" · ").ifBlank { null },
                    // Все карточки ряда — одной формы (широкие); вписывание — по реальной картинке.
                    wide = true,
                    autoScale = true,
                    onLongClick = onLongClick?.let { f -> { f(entry.contentId) } },
                    focusRequester = focus.requesterFor(index),
                    onFocused = { focus.lastIndex = index; focus.onFocus?.invoke() }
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

    // Форма ряда по стабильным адресам обложек не меняется — помним её и между запусками (30 дней),
    // чтобы ряд плейлиста с первого кадра имел верную сетку, а не перестраивался после опроса картинок.
    @Volatile private var disk: com.platinum.ott.core.TimedDiskCache? = null
    private fun disk(context: Context): com.platinum.ott.core.TimedDiskCache =
        disk ?: synchronized(this) {
            disk ?: com.platinum.ott.core.TimedDiskCache(context, "cover_shapes", 30L * 24 * 3600 * 1000, 300).also { disk = it }
        }

    fun cached(context: Context, key: String): Boolean? {
        cache[key]?.let { return it }
        val v = disk(context).get(key) ?: return null
        return (v == "1").also { cache[key] = it }
    }

    /** true — большинство обложек горизонтальные (кадр 16:9), false — вертикальные постеры. */
    suspend fun detect(context: Context, key: String, urls: List<String>): Boolean {
        cached(context, key)?.let { return it }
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
        if (result != null) { cache[key] = result; disk(context).put(key, if (result) "1" else "0") }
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
    var wide by remember(cacheKey) { mutableStateOf(CoverShape.cached(context.applicationContext, cacheKey) ?: true) }
    LaunchedEffect(cacheKey) {
        if (sample.isEmpty()) return@LaunchedEffect
        wide = CoverShape.detect(context.applicationContext, cacheKey, sample)
    }
    return wide
}
