package com.platinum.ott.presentation.phone.screens

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.platinum.ott.data.repository.CatalogType
import com.platinum.ott.presentation.screens.sources.ArchivePresetsDialog
import com.platinum.ott.presentation.screens.sources.ArchiveRowDialog
import com.platinum.ott.presentation.screens.sources.CatalogDeleteDialog
import com.platinum.ott.presentation.screens.sources.CatalogNameDialog
import com.platinum.ott.presentation.screens.sources.CatalogTypeDialog
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.platinum.ott.presentation.screens.sources.WebCatalogResetDialog
import com.platinum.ott.presentation.screens.sources.WebCatalogSettingsViewModel
import com.platinum.ott.presentation.screens.sources.WebCatalogUrlDialog
import com.platinum.ott.presentation.screens.sources.shortUrl
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant

/** «Источники → Веб-архив» (телефон). Те же настройки и модель, что на ТВ. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneWebCatalogSettingsScreen(navController: NavHostController, viewModel: WebCatalogSettingsViewModel = hiltViewModel()) {
    val cfg by viewModel.config.collectAsStateWithLifecycle()
    val probe by viewModel.probe.collectAsStateWithLifecycle()
    val toast by viewModel.toast.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(toast) { toast?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show(); viewModel.toastShown() } }

    val exists by viewModel.exists.collectAsStateWithLifecycle()
    LaunchedEffect(exists) { if (!exists) navController.popBackStack() }

    var showType by remember { mutableStateOf(false) }
    var showName by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showPresets by remember { mutableStateOf(false) }
    // Диалог ряда Archive.org: null — закрыт, -1 — новый ряд, иначе номер ряда.
    var rowDialog by remember { mutableStateOf<Int?>(null) }
    var showUrl by remember { mutableStateOf(false) }
    var showReset by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var urlError by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(cfg.name, fontWeight = FontWeight.Bold)
                        Text(cfg.type.title + " · " + cfg.sourceSummary, fontSize = 13.sp, color = ZenithOnSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { IconButton(onClick = { navController.popBackStack() }) { Icon(Icons.Default.ArrowBack, "Назад") } }
            )
        }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
            item { WebHeader("Общее", first = true) }
            item { SwitchRow("Каталог включён", "Выключено: каталог не загружается, не ищется и не показывается нигде" + if (!cfg.isConfigured) ". Сначала задайте источник ниже" else "", cfg.enabled) { v -> viewModel.update { it.copy(enabled = v) } } }
            item { SwitchRow("Показывать на главной", "Выключено: ряды пропадают с главной, поиск остаётся", cfg.showOnHome) { v -> viewModel.update { it.copy(showOnHome = v) } } }
            item { ValueRow("Название каталога (подпись рядов)", cfg.name) { showName = true } }
            if (cfg.type != CatalogType.FEED) item { SwitchRow("Archive.org", "Фильмы и видео из интернет-архива", cfg.showArchive) { v -> viewModel.update { it.copy(showArchive = v) } } }
            if (cfg.type == CatalogType.ZENITH) item { SwitchRow("YouTube", "Видео с YouTube через сервер", cfg.showYoutube) { v -> viewModel.update { it.copy(showYoutube = v) } } }
            if (cfg.type != CatalogType.ARCHIVE) item {
                SwitchRow(
                    if (cfg.type == CatalogType.FEED) "Тайтлы ленты" else "Прочее с сервера",
                    if (cfg.type == CatalogType.FEED) "Выключено: каталог ничего не покажет" else "Тайтлы других типов (например, при своём сервере каталога)",
                    cfg.showOther
                ) { v -> viewModel.update { it.copy(showOther = v) } }
            }

            item { WebHeader("Источник") }
            item { ValueRow("Тип каталога", cfg.type.title) { showType = true } }
            item { Text(cfg.type.hint, fontSize = 13.sp, color = ZenithOnSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp)) }
            when (cfg.type) {
                CatalogType.ZENITH -> item {
                    ValueRow(
                        "Адрес сервера каталога" + if (cfg.isDefaultUrl || cfg.url.isBlank()) "" else "\n" + shortUrl(cfg.url),
                        if (cfg.isDefaultUrl) "Стандартный" else if (cfg.url.isBlank()) "Не задан" else "Свой"
                    ) { draft = if (cfg.isDefaultUrl) "" else cfg.url; urlError = null; viewModel.clearProbe(); showUrl = true }
                }
                CatalogType.FEED -> item {
                    ValueRow(
                        "Ссылка на JSON-ленту" + if (cfg.feedUrl.isBlank()) "" else "\n" + cfg.sourceSummary,
                        if (cfg.feedUrl.isBlank()) "Не задана" else "Задана"
                    ) { draft = cfg.feedUrl; urlError = null; viewModel.clearProbe(); showUrl = true }
                }
                CatalogType.ARCHIVE -> {
                    itemsIndexed(cfg.rows) { i, r ->
                        Column {
                            Row(Modifier.fillMaxWidth().clickable { rowDialog = i }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(r.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(r.query + " · " + r.sortTitle, fontSize = 12.sp, color = ZenithOnSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { viewModel.moveRow(i, -1) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.KeyboardArrowUp, "Выше") }
                                IconButton(onClick = { viewModel.moveRow(i, 1) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.KeyboardArrowDown, "Ниже") }
                            }
                            HorizontalDivider(color = Color.White.copy(alpha = 0.07f))
                        }
                    }
                    item { ValueRow("Добавить ряд (свой запрос)", "Добавить") { rowDialog = -1 } }
                    item { ValueRow("Добавить готовые ряды", "Выбрать") { showPresets = true } }
                }
            }
            item {
                ValueRow("Проверить каталог", if (probe.running) "Проверяю…" else "Проверить") { viewModel.check() }
                if (probe.message.isNotBlank() && !showUrl) {
                    Text(
                        probe.message, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp),
                        color = when (probe.ok) { true -> Color(0xFF81C784); false -> Color(0xFFFF8A80); null -> ZenithOnSurfaceVariant }
                    )
                }
            }
            if (cfg.isMain && (cfg.type != CatalogType.ZENITH || !cfg.isDefaultUrl)) item { ValueRow("Вернуть стандартный каталог", "Вернуть") { showReset = true } }

            item { WebHeader("Вид рядов") }
            item { ValueRow("Форма карточек (Авто — как в общих настройках)", cfg.shape.title) { viewModel.update { it.copy(shape = it.shape.next()) } } }
            item { ValueRow("Сортировка в рядах", cfg.sort.title) { viewModel.update { it.copy(sort = it.sort.next()) } } }
            item { ValueRow("Карточек в ряду", if (cfg.perRow == 0) "Все" else cfg.perRow.toString()) { viewModel.update { it.copy(perRow = it.nextPerRow()) } } }
            item { SwitchRow("Не показывать досмотренное", "Скрывать из рядов и «Продолжить», когда просмотрено более 95%", cfg.hideWatched) { v -> viewModel.update { it.copy(hideWatched = v) } } }
            item { ValueRow("Место на главной", cfg.placement.title) { viewModel.update { it.copy(placement = it.placement.next()) } } }

            item { WebHeader("Фильтры") }
            item { SwitchRow("Только с постером", "Скрывать тайтлы без картинки", cfg.requirePoster) { v -> viewModel.update { it.copy(requirePoster = v) } } }
            item { ValueRow("Минимальный рейтинг (без рейтинга остаются)", if (cfg.minRating == 0) "Выкл" else "от ${cfg.minRating}") { viewModel.update { it.copy(minRating = it.nextMinRating()) } } }
            item { ValueRow("Год выпуска — от", if (cfg.yearFrom == 0) "Любой" else "с ${cfg.yearFrom}") { viewModel.update { it.copy(yearFrom = it.nextYearFrom()) } } }
            item { ValueRow("Год выпуска — до", if (cfg.yearTo == 0) "Любой" else "по ${cfg.yearTo}") { viewModel.update { it.copy(yearTo = it.nextYearTo()) } } }

            item { WebHeader("Поиск") }
            item { SwitchRow("В поиске приложения", null, cfg.inSearch) { v -> viewModel.update { it.copy(inSearch = v) } } }
            item { SwitchRow("В системном поиске", "Поиск Android TV / системные подсказки", cfg.inSystemSearch) { v -> viewModel.update { it.copy(inSystemSearch = v) } } }

            if (cfg.type != CatalogType.FEED) {
                item { WebHeader("Воспроизведение") }
                item { SwitchRow("Запасной сервер archive.org", "Если основной узел не отвечает, пробовать второй сервер того же файла", cfg.mirrorFallback) { v -> viewModel.update { it.copy(mirrorFallback = v) } } }
            }

            item { WebHeader("Жанры на главной") }
            item {
                Text(
                    "Выключенный жанр не показывается рядом. Порядок меняется стрелками. Новые жанры появляются по мере загрузки каталога.",
                    fontSize = 13.sp, color = ZenithOnSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp)
                )
            }
            val genres = cfg.orderedGenres()
            if (genres.isEmpty()) item { Text("Список появится после первой загрузки каталога.", fontSize = 14.sp, color = ZenithOnSurfaceVariant) }
            items(genres, key = { "g_$it" }) { g ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(g, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton(onClick = { viewModel.moveGenre(g, -1) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.KeyboardArrowUp, "Выше") }
                    IconButton(onClick = { viewModel.moveGenre(g, 1) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.KeyboardArrowDown, "Ниже") }
                    Switch(checked = g !in cfg.hiddenGenres, onCheckedChange = { viewModel.toggleGenre(g) })
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.07f))
            }

            item { WebHeader("Скрытые тайтлы (${cfg.hiddenTitles.size})") }
            item {
                Text("Скрыть тайтл можно на его странице — кнопка «Скрыть из веб-архива».", fontSize = 13.sp, color = ZenithOnSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp))
                if (cfg.hiddenTitles.isNotEmpty()) TextButton(onClick = { viewModel.restoreAllTitles() }) { Text("Вернуть все") }
            }
            items(cfg.hiddenTitles.entries.toList(), key = { "t_" + it.key }) { t ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t.value.ifBlank { t.key }, fontSize = 15.sp, color = ZenithOnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = { viewModel.restoreTitle(t.key) }) { Text("Вернуть") }
                }
            }

            item { WebHeader("Служебное") }
            if (cfg.isMain) item { ValueRow("Очистить кэш веб-архива", "Очистить") { viewModel.clearCache() } }
            if (!cfg.isMain) item { ValueRow("Удалить каталог", "Удалить") { showDelete = true } }
            item { androidx.compose.foundation.layout.Spacer(Modifier.padding(bottom = 24.dp)) }
        }
    }

    if (showType) CatalogTypeDialog("Тип каталога", cfg.type, onPick = { viewModel.setType(it); showType = false }, onDismiss = { showType = false })
    if (showName) CatalogNameDialog(cfg.name, onSave = { viewModel.rename(it); showName = false }, onDismiss = { showName = false })
    if (showDelete) CatalogDeleteDialog(cfg.name, onConfirm = { showDelete = false; viewModel.deleteCatalog() }, onDismiss = { showDelete = false })
    if (showPresets) ArchivePresetsDialog(cfg.rows.map { it.title }.toSet(), onAdd = { viewModel.addPresets(it); showPresets = false }, onDismiss = { showPresets = false })
    rowDialog?.let { idx ->
        ArchiveRowDialog(
            initial = cfg.rows.getOrNull(idx),
            onSave = { row -> if (idx < 0) viewModel.addRow(row) else viewModel.replaceRow(idx, row); rowDialog = null },
            onDelete = if (idx >= 0) ({ viewModel.removeRow(idx); rowDialog = null }) else null,
            onDismiss = { rowDialog = null }
        )
    }
    if (showUrl) WebCatalogUrlDialog(
        type = cfg.type,
        draft = draft, onDraft = { draft = it; urlError = null }, probe = probe, error = urlError,
        onCheck = { viewModel.check(draft) },
        onSave = {
            val err = viewModel.applyAddress(draft)
            if (err == null) showUrl = false else urlError = err
        },
        onFromPhone = null,
        onDismiss = { showUrl = false }
    )
    if (showReset) WebCatalogResetDialog(onConfirm = { viewModel.resetCatalog(); showReset = false }, onDismiss = { showReset = false })
}

@Composable
private fun WebHeader(title: String, first: Boolean = false) {
    Text(
        title.uppercase(), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF6F7C94), letterSpacing = 1.2.sp,
        modifier = Modifier.padding(top = if (first) 4.dp else 20.dp, bottom = 2.dp)
    )
}
