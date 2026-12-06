package com.platinum.ott.presentation.screens.sources

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.data.repository.CatalogType
import com.platinum.ott.presentation.screens.nearby.PhoneInputOverlay
import com.platinum.ott.sync.local.LocalProto
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant

// ---------------------------------------------------------------------------------------------
// «Источники → Веб-архив» (ТВ). Телефонная версия — PhoneWebCatalogSettingsScreen.
// ---------------------------------------------------------------------------------------------

@Composable
fun WebCatalogSettingsScreen(onBack: () -> Unit, viewModel: WebCatalogSettingsViewModel = hiltViewModel()) {
    val cfg by viewModel.config.collectAsStateWithLifecycle()
    val probe by viewModel.probe.collectAsStateWithLifecycle()
    val toast by viewModel.toast.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(toast) { toast?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show(); viewModel.toastShown() } }

    val exists by viewModel.exists.collectAsStateWithLifecycle()
    LaunchedEffect(exists) { if (!exists) onBack() }

    var showType by remember { mutableStateOf(false) }
    var showName by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showPresets by remember { mutableStateOf(false) }
    // Диалог ряда Archive.org: null — закрыт, -1 — новый ряд, иначе номер ряда.
    var rowDialog by remember { mutableStateOf<Int?>(null) }
    var showUrl by remember { mutableStateOf(false) }
    var showReset by remember { mutableStateOf(false) }
    var showPhone by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var urlError by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                .padding(start = ZenithDimens.tvOverscanPadding, end = ZenithDimens.tvOverscanPadding, top = 36.dp, bottom = 24.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvRoundButton(Icons.Default.ArrowBack, "Назад", onBack)
                Spacer(Modifier.width(20.dp))
                Text(cfg.name, fontSize = 38.sp, fontWeight = FontWeight.Bold, color = ZenithOnSurface)
                Spacer(Modifier.width(16.dp))
                Text(
                    cfg.type.title + " · " + cfg.sourceSummary,
                    fontSize = 20.sp, color = ZenithOnSurfaceVariant, modifier = Modifier.padding(top = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(18.dp))

            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    WebSection("ОБЩЕЕ", first = true)
                    TvSettingRow("Каталог включён", "Выключено: каталог не загружается, не ищется и не показывается нигде" + if (!cfg.isConfigured) ". Сначала задайте источник ниже" else "",
                        checked = cfg.enabled, onClick = { viewModel.update { it.copy(enabled = !it.enabled) } }, modifier = Modifier.focusRequester(first))
                    TvSettingRow("Показывать на главной", "Выключено: ряды каталога пропадают с главной, поиск остаётся",
                        checked = cfg.showOnHome, onClick = { viewModel.update { it.copy(showOnHome = !it.showOnHome) } })
                    TvSettingRow("Название каталога", "Так подписаны ряды на главной", value = cfg.name, onClick = { showName = true })
                    // Какие типы тайтлов показывать — зависит от того, что отдаёт источник.
                    if (cfg.type != CatalogType.FEED) TvSettingRow("Archive.org", "Фильмы и видео из интернет-архива", checked = cfg.showArchive,
                        onClick = { viewModel.update { it.copy(showArchive = !it.showArchive) } })
                    if (cfg.type == CatalogType.ZENITH) TvSettingRow("YouTube", "Видео с YouTube через сервер", checked = cfg.showYoutube,
                        onClick = { viewModel.update { it.copy(showYoutube = !it.showYoutube) } })
                    if (cfg.type != CatalogType.ARCHIVE) TvSettingRow(if (cfg.type == CatalogType.FEED) "Тайтлы ленты" else "Прочее с сервера",
                        if (cfg.type == CatalogType.FEED) "Выключено: каталог ничего не покажет" else "Тайтлы других типов (например, при своём сервере каталога)", checked = cfg.showOther,
                        onClick = { viewModel.update { it.copy(showOther = !it.showOther) } })

                    WebSection("ИСТОЧНИК")
                    TvSettingRow("Тип каталога", cfg.type.hint, value = cfg.type.title, onClick = { showType = true })
                    when (cfg.type) {
                        CatalogType.ZENITH -> TvSettingRow("Адрес сервера каталога", if (cfg.isDefaultUrl) "Стандартный сервер Zenith" else cfg.sourceSummary,
                            value = if (cfg.isDefaultUrl) "Стандартный" else if (cfg.url.isBlank()) "Не задан" else "Свой",
                            onClick = { draft = if (cfg.isDefaultUrl) "" else cfg.url; urlError = null; viewModel.clearProbe(); showUrl = true })
                        CatalogType.FEED -> TvSettingRow("Ссылка на JSON-ленту", if (cfg.feedUrl.isBlank()) "Укажите ссылку на JSON со списком фильмов" else cfg.sourceSummary,
                            value = if (cfg.feedUrl.isBlank()) "Не задана" else "Задана",
                            onClick = { draft = cfg.feedUrl; urlError = null; viewModel.clearProbe(); showUrl = true })
                        CatalogType.ARCHIVE -> {
                            cfg.rows.forEachIndexed { i, r ->
                                TvSettingRow(r.title, r.query, value = r.sortTitle, onClick = { rowDialog = i })
                            }
                            TvSettingRow("Добавить ряд", "Свой запрос к archive.org", onClick = { rowDialog = -1 })
                            TvSettingRow("Добавить готовые ряды", "Фильмы, классическое ТВ, мультфильмы, немое кино, нуар, фантастика", onClick = { showPresets = true })
                        }
                    }
                    TvSettingRow("Проверить каталог",
                        probe.message.takeIf { it.isNotBlank() && !showUrl } ?: "Загрузит данные и покажет, работает ли каталог",
                        value = if (probe.running) "Проверяю…" else if (probe.ok == true) "Работает" else if (probe.ok == false) "Ошибка" else null,
                        onClick = { viewModel.check() })
                    if (cfg.isMain && (cfg.type != CatalogType.ZENITH || !cfg.isDefaultUrl)) TvSettingRow("Вернуть стандартный каталог", "Сервер Zenith по умолчанию, название — «Веб-архив»", onClick = { showReset = true })

                    WebSection("ВИД РЯДОВ")
                    TvSettingRow("Форма карточек", "Авто — как в общих настройках вида", value = cfg.shape.title,
                        onClick = { viewModel.update { it.copy(shape = it.shape.next()) } })
                    TvSettingRow("Сортировка в рядах", null, value = cfg.sort.title, onClick = { viewModel.update { it.copy(sort = it.sort.next()) } })
                    TvSettingRow("Карточек в ряду", null, value = if (cfg.perRow == 0) "Все" else cfg.perRow.toString(),
                        onClick = { viewModel.update { it.copy(perRow = it.nextPerRow()) } })
                    TvSettingRow("Не показывать досмотренное", "Скрывать из рядов и из «Продолжить», когда просмотрено более 95%",
                        checked = cfg.hideWatched, onClick = { viewModel.update { it.copy(hideWatched = !it.hideWatched) } })
                    TvSettingRow("Место на главной", null, value = cfg.placement.title, onClick = { viewModel.update { it.copy(placement = it.placement.next()) } })

                    WebSection("ФИЛЬТРЫ")
                    TvSettingRow("Только с постером", "Скрывать тайтлы без картинки", checked = cfg.requirePoster,
                        onClick = { viewModel.update { it.copy(requirePoster = !it.requirePoster) } })
                    TvSettingRow("Минимальный рейтинг", "Тайтлы без рейтинга остаются", value = if (cfg.minRating == 0) "Выкл" else "от ${cfg.minRating}",
                        onClick = { viewModel.update { it.copy(minRating = it.nextMinRating()) } })
                    TvSettingRow("Год выпуска — от", null, value = if (cfg.yearFrom == 0) "Любой" else "с ${cfg.yearFrom}",
                        onClick = { viewModel.update { it.copy(yearFrom = it.nextYearFrom()) } })
                    TvSettingRow("Год выпуска — до", null, value = if (cfg.yearTo == 0) "Любой" else "по ${cfg.yearTo}",
                        onClick = { viewModel.update { it.copy(yearTo = it.nextYearTo()) } })

                    WebSection("ПОИСК")
                    TvSettingRow("В поиске приложения", null, checked = cfg.inSearch, onClick = { viewModel.update { it.copy(inSearch = !it.inSearch) } })
                    TvSettingRow("В системном поиске ТВ", null, checked = cfg.inSystemSearch, onClick = { viewModel.update { it.copy(inSystemSearch = !it.inSystemSearch) } })

                    if (cfg.type != CatalogType.FEED) {
                        WebSection("ВОСПРОИЗВЕДЕНИЕ")
                        TvSettingRow("Запасной сервер archive.org", "Если основной узел не отвечает, пробовать второй сервер того же файла",
                            checked = cfg.mirrorFallback, onClick = { viewModel.update { it.copy(mirrorFallback = !it.mirrorFallback) } })
                    }

                    WebSection("СЛУЖЕБНОЕ")
                    if (cfg.isMain) TvSettingRow("Очистить кэш веб-архива", "Загруженные страницы каталога будут получены заново", onClick = { viewModel.clearCache() })
                    if (!cfg.isMain) TvSettingRow("Удалить каталог", "Исчезнет с главной и из поиска", onClick = { showDelete = true })
                    Spacer(Modifier.height(24.dp))
                }

                Column(Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(24.dp)).background(Color.White.copy(alpha = 0.04f)).padding(start = 22.dp, end = 22.dp, top = 22.dp)) {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxSize()) {
                        item(key = "gh") {
                            Column {
                                Text("Жанры на главной", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = ZenithOnSurface)
                                Text(
                                    "Выключенный жанр не показывается рядом. Порядок меняется стрелками. Новые жанры появляются по мере загрузки каталога.",
                                    fontSize = 16.sp, color = ZenithOnSurfaceVariant, lineHeight = 22.sp, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp)
                                )
                            }
                        }
                        val genres = cfg.orderedGenres()
                        if (genres.isEmpty()) item(key = "g_empty") {
                            Text("Список появится после первой загрузки каталога.", fontSize = 17.sp, color = ZenithOnSurfaceVariant)
                        }
                        items(genres, key = { "g_$it" }) { g ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(g, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                TvRoundButton(Icons.Default.KeyboardArrowUp, "Выше", { viewModel.moveGenre(g, -1) }, size = 44.dp)
                                Spacer(Modifier.width(6.dp))
                                TvRoundButton(Icons.Default.KeyboardArrowDown, "Ниже", { viewModel.moveGenre(g, 1) }, size = 44.dp)
                                Spacer(Modifier.width(10.dp))
                                TvToggle(g !in cfg.hiddenGenres, { viewModel.toggleGenre(g) })
                            }
                        }
                        item(key = "th") {
                            Column(Modifier.padding(top = 22.dp)) {
                                Text("Скрытые тайтлы (${cfg.hiddenTitles.size})", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = ZenithOnSurface)
                                Text(
                                    "Скрыть тайтл можно на его странице — кнопка «Скрыть из веб-архива».",
                                    fontSize = 16.sp, color = ZenithOnSurfaceVariant, lineHeight = 22.sp, modifier = Modifier.padding(top = 6.dp, bottom = 8.dp)
                                )
                                if (cfg.hiddenTitles.isNotEmpty()) TvChip("Вернуть все", false) { viewModel.restoreAllTitles() }
                            }
                        }
                        items(cfg.hiddenTitles.entries.toList(), key = { "t_" + it.key }) { t ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(t.value.ifBlank { t.key }, fontSize = 19.sp, color = ZenithOnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                TvChip("Вернуть", false) { viewModel.restoreTitle(t.key) }
                            }
                        }
                    }
                }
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
            onFromPhone = { showUrl = false; showPhone = true },
            onDismiss = { showUrl = false }
        )
        if (showReset) WebCatalogResetDialog(onConfirm = { viewModel.resetCatalog(); showReset = false }, onDismiss = { showReset = false })
        if (showPhone) PhoneInputOverlay(
            mode = LocalProto.INPUT_M3U,
            prompt = if (cfg.type == CatalogType.FEED) "Введите на телефоне ссылку на JSON-ленту" else "Введите на телефоне адрес сервера каталога",
            onText = { text -> draft = text.trim(); urlError = null; showPhone = false; showUrl = true },
            onDismiss = { showPhone = false; showUrl = true },
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun WebSection(title: String, first: Boolean = false) {
    Text(
        title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFF6F7C94), letterSpacing = 1.4.sp,
        modifier = Modifier.padding(start = 22.dp, top = if (first) 0.dp else 18.dp, bottom = 4.dp)
    )
}
