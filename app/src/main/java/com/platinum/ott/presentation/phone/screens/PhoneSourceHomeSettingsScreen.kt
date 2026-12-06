package com.platinum.ott.presentation.phone.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.platinum.ott.presentation.screens.sources.SourceHomeSettingsViewModel
import com.platinum.ott.presentation.screens.sources.formatLastRefreshed
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant

/** «Мой плейлист → Настройки на главной» (телефон). Те же настройки и модель, что на ТВ. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneSourceHomeSettingsScreen(navController: NavHostController, viewModel: SourceHomeSettingsViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val st = ui.settings
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Мой плейлист", fontWeight = FontWeight.Bold)
                        Text("Настройки на главной", fontSize = 13.sp, color = ZenithOnSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = { navController.popBackStack() }) { Icon(Icons.Default.ArrowBack, "Назад") } }
            )
        }
    ) { padding ->
        when {
            ui.loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            ui.sources.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding).padding(24.dp), contentAlignment = Alignment.Center) {
                Text("Нет источников с фильмами и сериалами. Добавьте плейлист в «Источниках».", color = ZenithOnSurfaceVariant)
            }
            else -> LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
                if (ui.sources.size > 1) item(key = "chips") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                        items(ui.sources, key = { it.first }) { (id, label) ->
                            val sel = id == ui.selectedId
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .background(if (sel) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.08f))
                                    .clickable { viewModel.select(id) }.padding(horizontal = 16.dp, vertical = 8.dp)
                            ) {
                                Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                                    color = if (sel) MaterialTheme.colorScheme.onPrimary else ZenithOnSurface)
                            }
                        }
                    }
                }
                item(key = "show") { SwitchRow("Показывать на главной", "Выключено: источник остаётся в каналах и поиске", st.showOnHome) { viewModel.setShowOnHome(it) } }
                item(key = "cont") { SwitchRow("Ряд «Продолжить из плейлиста»", null, st.continueRow) { viewModel.setContinueRow(it) } }
                item(key = "hide") { SwitchRow("Не показывать досмотренное", "Скрывать из «Продолжить», когда просмотрено более 95%", st.hideWatched) { viewModel.setHideWatched(it) } }
                item(key = "shape") { ValueRow("Форма карточек", st.shape.title) { viewModel.cycleShape() } }
                item(key = "sort") { ValueRow("Сортировка в рядах", st.sort.title) { viewModel.cycleSort() } }
                item(key = "per") { ValueRow("Карточек в ряду", if (st.perRow == 0) "Все" else st.perRow.toString()) { viewModel.cyclePerRow() } }
                item(key = "gh") {
                    Column(Modifier.padding(top = 18.dp)) {
                        Text("Группы на главной", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = ZenithOnSurface)
                        Text(
                            "Включённая группа — отдельный ряд. Остальное идёт общими рядами «Фильмы» и «Сериалы».",
                            fontSize = 13.sp, color = ZenithOnSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
                        )
                    }
                }
                items(ui.groups, key = { "g_" + it.name }) { g ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(g.name, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${g.count} шт.", fontSize = 12.5.sp, color = ZenithOnSurfaceVariant)
                        }
                        IconButton(onClick = { viewModel.moveGroup(g.name, -1) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.KeyboardArrowUp, "Выше") }
                        IconButton(onClick = { viewModel.moveGroup(g.name, 1) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.KeyboardArrowDown, "Ниже") }
                        Switch(checked = g.enabled, onCheckedChange = { viewModel.toggleGroup(g.name) })
                    }
                    HorizontalDivider(color = Color.White.copy(alpha = 0.07f))
                }
                item(key = "refresh") {
                    Column(Modifier.padding(top = 16.dp, bottom = 12.dp)) {
                        Button(onClick = { viewModel.refreshNow() }, enabled = !ui.refreshing, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                            Text(if (ui.refreshing) "Обновляю…" else "Обновить сейчас")
                        }
                        Text(
                            formatLastRefreshed(ui.lastRefreshedAt) + " · " + ui.stats,
                            fontSize = 13.sp, color = ZenithOnSurfaceVariant, modifier = Modifier.padding(top = 8.dp)
                        )
                        Text("Сам обновляется при заходе на главную не чаще раза в час.", fontSize = 12.sp, color = ZenithOnSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun SwitchRow(label: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface)
                if (hint != null) Text(hint, fontSize = 12.5.sp, color = ZenithOnSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = checked, onCheckedChange = onChange)
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.07f))
    }
}

@Composable
internal fun ValueRow(label: String, value: String, onClick: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface, modifier = Modifier.weight(1f))
            Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.08f)).padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface)
            }
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.07f))
    }
}
