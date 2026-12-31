package com.platinum.ott.presentation.screens.sources

import com.platinum.ott.presentation.components.focusRingColor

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.data.repository.SourceHomeSettings
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant

// ---------------------------------------------------------------------------------------------
// «Мой плейлист → Настройки на главной» (ТВ). Телефонная версия — PhoneSourceHomeSettingsScreen.
// ---------------------------------------------------------------------------------------------


@Composable
fun SourceHomeSettingsScreen(onBack: () -> Unit, viewModel: SourceHomeSettingsViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val st = ui.settings
    val first = remember { FocusRequester() }
    LaunchedEffect(ui.loading, ui.selectedId) { if (!ui.loading && ui.selectedId != null) runCatching { first.requestFocus() } }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .padding(start = ZenithDimens.tvOverscanPadding, end = ZenithDimens.tvOverscanPadding, top = 36.dp, bottom = 24.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TvRoundButton(Icons.Default.ArrowBack, "Назад", onBack)
            Spacer(Modifier.width(20.dp))
            Text("Мой плейлист", fontSize = 38.sp, fontWeight = FontWeight.Bold, color = ZenithOnSurface)
            Spacer(Modifier.width(16.dp))
            Text("Настройки на главной", fontSize = 20.sp, color = ZenithOnSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        }
        Spacer(Modifier.height(18.dp))

        when {
            ui.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            ui.sources.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Нет источников с фильмами и сериалами. Добавьте плейлист в «Источниках».", color = ZenithOnSurfaceVariant, fontSize = 20.sp)
            }
            else -> {
                if (ui.sources.size > 1) {
                    LazyRow(contentPadding = PaddingValues(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(ui.sources, key = { it.first }) { (id, label) ->
                            TvChip(label, id == ui.selectedId) { viewModel.select(id) }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        TvSettingRow("Показывать на главной", "Выключено: источник работает в каналах и поиске, но на главной его нет",
                            checked = st.showOnHome, onClick = { viewModel.setShowOnHome(!st.showOnHome) }, modifier = Modifier.focusRequester(first))
                        TvSettingRow("Ряд «Продолжить из плейлиста»", "Отдельно от «Продолжить просмотр» каталога",
                            checked = st.continueRow, onClick = { viewModel.setContinueRow(!st.continueRow) })
                        TvSettingRow("Не показывать досмотренное", "Скрывать из «Продолжить», когда просмотрено более 95%",
                            checked = st.hideWatched, onClick = { viewModel.setHideWatched(!st.hideWatched) })
                        TvSettingRow("Форма карточек", "Авто выбирает по большинству обложек и не меняется внутри ряда",
                            value = st.shape.title, onClick = { viewModel.cycleShape() })
                        TvSettingRow("Сортировка в рядах", null, value = st.sort.title, onClick = { viewModel.cycleSort() })
                        TvSettingRow("Карточек в ряду", null, value = if (st.perRow == 0) "Все" else st.perRow.toString(), onClick = { viewModel.cyclePerRow() })
                        Text(
                            "ОБНОВЛЕНИЕ", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFF6F7C94), letterSpacing = 1.4.sp,
                            modifier = Modifier.padding(start = 22.dp, top = 18.dp, bottom = 4.dp)
                        )
                        TvSettingRow(
                            "Обновить сейчас", formatLastRefreshed(ui.lastRefreshedAt) + ". Сам обновляется при заходе на главную не чаще раза в час",
                            value = if (ui.refreshing) "Обновляю…" else null, onClick = { viewModel.refreshNow() }
                        )
                        Text(ui.stats, fontSize = 17.sp, color = ZenithOnSurfaceVariant, modifier = Modifier.padding(start = 22.dp, top = 12.dp))
                    }
                    Column(Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(24.dp)).background(Color.White.copy(alpha = 0.04f)).padding(start = 22.dp, end = 22.dp, top = 22.dp)) {
                        Text("Группы на главной", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = ZenithOnSurface)
                        Text(
                            "Включённая группа — отдельный ряд на главной. Остальное идёт общими рядами «Фильмы» и «Сериалы». Порядок меняется стрелками.",
                            fontSize = 16.sp, color = ZenithOnSurfaceVariant, lineHeight = 22.sp, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp)
                        )
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxSize()) {
                            items(ui.groups, key = { it.name }) { g ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(g.name, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${g.count} шт.", fontSize = 15.sp, color = ZenithOnSurfaceVariant)
                                    }
                                    TvRoundButton(Icons.Default.KeyboardArrowUp, "Выше", { viewModel.moveGroup(g.name, -1) }, size = 44.dp)
                                    Spacer(Modifier.width(6.dp))
                                    TvRoundButton(Icons.Default.KeyboardArrowDown, "Ниже", { viewModel.moveGroup(g.name, 1) }, size = 44.dp)
                                    Spacer(Modifier.width(10.dp))
                                    TvToggle(g.enabled, { viewModel.toggleGroup(g.name) })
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
internal fun TvRoundButton(icon: ImageVector, description: String, onClick: () -> Unit, size: androidx.compose.ui.unit.Dp = 56.dp) {
    var focused by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(if (focused) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.07f))
            .border(if (focused) 3.dp else 0.dp, focusRingColor(), CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = if (focused) accent else ZenithOnSurface, modifier = Modifier.size(size * 0.5f))
    }
}

@Composable
internal fun TvChip(text: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(50)
    Box(
        Modifier.clip(shape)
            .background(if (selected) accent else if (focused) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.07f))
            .border(if (focused) 3.dp else 0.dp, if (selected) Color.White else focusRingColor(), shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 10.dp)
    ) {
        Text(text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = if (selected) MaterialTheme.colorScheme.onPrimary else ZenithOnSurface, maxLines = 1)
    }
}

/** Переключатель по макету: дорожка 60×34, акцент при включении. */
@Composable
internal fun TvToggle(checked: Boolean, onClick: (() -> Unit)?, focusable: Boolean = true) {
    var focused by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(17.dp)
    var m = Modifier.size(60.dp, 34.dp).clip(shape).background(if (checked) accent else Color.White.copy(alpha = 0.16f))
    if (focusable && onClick != null) m = m.border(if (focused) 3.dp else 0.dp, focusRingColor(), shape).onFocusChanged { focused = it.isFocused }.clickable(onClick = onClick)
    Box(m) {
        Box(
            Modifier.padding(start = if (checked) 30.dp else 4.dp, top = 4.dp).size(26.dp).clip(CircleShape)
                .background(if (checked) Color(0xFF06121F) else Color(0xFFC9D3E5))
        )
    }
}

/** Строка настройки: заголовок, подсказка, справа переключатель (checked) или значение (value). Нажатие — переключить / сменить значение. */
@Composable
internal fun TvSettingRow(
    label: String, hint: String?, onClick: () -> Unit, modifier: Modifier = Modifier,
    checked: Boolean? = null, value: String? = null
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier.fillMaxWidth().padding(vertical = 2.dp).clip(shape)
            .background(if (focused) Color.White.copy(alpha = 0.12f) else Color.Transparent)
            .border(if (focused) 3.dp else 0.dp, focusRingColor(), shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 23.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface)
            if (hint != null) Text(hint, fontSize = 16.sp, color = ZenithOnSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
        }
        Spacer(Modifier.width(16.dp))
        if (checked != null) TvToggle(checked, null, focusable = false)
        if (value != null) {
            Box(Modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.08f)).padding(horizontal = 18.dp, vertical = 8.dp)) {
                Text(value, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface)
            }
        }
    }
}
