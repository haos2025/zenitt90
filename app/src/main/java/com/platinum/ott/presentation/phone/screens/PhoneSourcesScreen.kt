package com.platinum.ott.presentation.phone.screens

import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.presentation.screens.sources.*
import com.platinum.ott.ui.theme.*

/**
 * Телефон-версия SourcesScreen.kt (TV) — тот же SourcesViewModel/диалоги,
 * отличается только вёрсткой (Card вместо TV Surface-строк, TopAppBar со
 * стрелкой назад вместо кнопки "Назад" в заголовке — тот же паттерн, что и
 * в PhoneCacheManagementScreen.kt).
 *
 * План 07, этап 5: список вынесен в [PhoneSourcesList] — он используется и на вкладке
 * «Источники» раздела «Каналы» (filter = CHANNELS), и на отдельном экране «Источники каталога»
 * из Настроек (filter = CATALOG).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneSourcesScreen(
    navController: NavHostController,
    onAddSourceClick: () -> Unit,
    filter: SourceFilter = SourceFilter.ALL,
    title: String = "Источники",
    viewModel: SourcesViewModel = hiltViewModel()
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Назад")
                    }
                }
            )
        }
    ) { padding ->
        PhoneSourcesList(
            filter = filter,
            onAddSourceClick = onAddSourceClick,
            onOpenHomeSettings = { id -> navController.navigate("source_home?sourceId=$id") },
            onOpenWebCatalog = if (filter == SourceFilter.CHANNELS) null else ({ navController.navigate("web_catalog_settings") }),
            onOpenWebCatalogs = { navController.navigate("web_catalogs") },
            modifier = Modifier.padding(padding),
            viewModel = viewModel
        )
    }
}

/** Список источников с кнопкой «Добавить источник» в начале, переименованием/удалением/обновлением. */
@Composable
fun PhoneSourcesList(
    filter: SourceFilter,
    onAddSourceClick: () -> Unit,
    onOpenHomeSettings: (String) -> Unit = {},
    // «Веб-архив» — закреплённая карточка каталога (null — не показывать).
    onOpenWebCatalog: (() -> Unit)? = null,
    onOpenWebCatalogs: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: SourcesViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val refreshingIds by viewModel.refreshingIds.collectAsStateWithLifecycle()
    val openStatus by viewModel.openStatus.collectAsStateWithLifecycle()
    val openBusy by viewModel.openBusy.collectAsStateWithLifecycle()
    var renameTarget by remember { mutableStateOf<SourceUiItem?>(null) }
    var deleteTarget by remember { mutableStateOf<SourceUiItem?>(null) }
    val context = LocalContext.current
    var reimportTargetId by remember { mutableStateOf<String?>(null) }
    val reimportFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val sourceId = reimportTargetId
        reimportTargetId = null
        if (uri == null || sourceId == null) return@rememberLauncherForActivityResult
        runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() }
            .getOrNull()
            ?.let { content -> viewModel.reimportFile(sourceId, content) }
    }

    // ФИКС (аудит): тот же паттерн, что в TV-версии (SourcesScreen.kt).
    LaunchedEffect(filter) { viewModel.setFilter(filter); viewModel.load() }
    val sources = (uiState as? SourcesUiState.Success)?.sources.orEmpty()

    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(ZenithDimens.paddingSM),
            verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS)
        ) {
            item(key = "add") {
                Button(onClick = onAddSourceClick, modifier = Modifier.fillMaxWidth()) { Text("Добавить источник") }
            }
            if (filter != SourceFilter.CATALOG) item(key = "open_sources") {
                PhoneOpenSourcesCard(status = openStatus, busy = openBusy, onAdd = { viewModel.addOpenRussianSources() })
            }
            if (onOpenWebCatalog != null) item(key = "web_catalog") { PhoneWebCatalogCard(onOpenSettings = onOpenWebCatalog) }
            if (onOpenWebCatalog != null) item(key = "web_catalogs") { PhoneWebCatalogsEntryCard(onOpen = onOpenWebCatalogs) }
            if (sources.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "Пока нет ни одного источника",
                        modifier = Modifier.fillMaxWidth().padding(ZenithDimens.paddingL),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(sources, key = { it.id }) { item ->
                PhoneSourceCard(
                    item = item,
                    isRefreshing = item.id in refreshingIds,
                    onToggleEnabled = { viewModel.setEnabled(item.id, it) },
                    onRefresh = { viewModel.refresh(item.id) },
                    onRename = { renameTarget = item },
                    onMoveUp = { viewModel.moveUp(item.id) },
                    onMoveDown = { viewModel.moveDown(item.id) },
                    onDelete = { deleteTarget = item },
                    onHomeSettings = { onOpenHomeSettings(item.id) },
                    onReimportFile = {
                        reimportTargetId = item.id
                        reimportFilePicker.launch(arrayOf("audio/x-mpegurl", "application/x-mpegurl", "*/*"))
                    }
                )
            }
        }
    }

    renameTarget?.let { target ->
        RenameSourceDialog(
            currentLabel = target.label,
            onConfirm = { newLabel -> viewModel.rename(target.id, newLabel); renameTarget = null },
            onDismiss = { renameTarget = null }
        )
    }
    deleteTarget?.let { target ->
        DeleteSourceConfirmDialog(
            label = target.label,
            onConfirm = { viewModel.delete(target.id); deleteTarget = null },
            onDismiss = { deleteTarget = null }
        )
    }
}

@Composable
private fun PhoneSourceCard(
    item: SourceUiItem,
    isRefreshing: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onRename: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    onHomeSettings: () -> Unit,
    onReimportFile: () -> Unit
) {
    var showMenu by remember(item.id) { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(ZenithDimens.paddingM).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(10.dp)
                    .background(statusColor(item.enabled, item.lastRefreshStatus), CircleShape)
            )
            Spacer(Modifier.width(ZenithDimens.paddingM))

            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Название обрезается многоточием, а бейдж типа не сжимается: раньше при длинном названии и
                    // четырёх элементах справа (переключатель и три иконки) бейдж «M3U» превращался в столбик букв.
                    Text(
                        item.label, style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(ZenithDimens.paddingS))
                    Text(
                        if (item.type == "m3u") "M3U" else "Xtream",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, softWrap = false,
                        modifier = Modifier
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Text(
                    "${sourceCountsText(item)} • ${formatLastRefreshed(item.lastRefreshedAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (item.lastRefreshStatus != null && item.lastRefreshStatus != "ok") {
                    Text("⚠ ${item.lastRefreshStatus}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }

            Switch(checked = item.enabled, onCheckedChange = onToggleEnabled)

            if (isRefreshing) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp).padding(start = ZenithDimens.paddingS), strokeWidth = 2.dp)
            } else {
                IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, "Обновить") }
            }

            Box {
                IconButton(onClick = { showMenu = true }) { Icon(Icons.Default.MoreVert, "Действия") }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    if (item.isFileSource) {
                        DropdownMenuItem(
                            text = { Text("Переимпортировать файл") },
                            onClick = { showMenu = false; onReimportFile() },
                            leadingIcon = { Icon(Icons.Default.UploadFile, null) }
                        )
                    }
                    if (item.contentCount > 0) DropdownMenuItem(text = { Text("Настройки на главной") }, onClick = { showMenu = false; onHomeSettings() })
                    DropdownMenuItem(text = { Text("Изменить название") }, onClick = { showMenu = false; onRename() })
                    DropdownMenuItem(text = { Text("Приоритет вверх") }, onClick = { showMenu = false; onMoveUp() }, enabled = !item.isFirst)
                    DropdownMenuItem(text = { Text("Приоритет вниз") }, onClick = { showMenu = false; onMoveDown() }, enabled = !item.isLast)
                    DropdownMenuItem(text = { Text("Удалить") }, onClick = { showMenu = false; onDelete() })
                }
            }
        }
    }
}

private fun statusColor(enabled: Boolean, lastRefreshStatus: String?): Color = when {
    !enabled -> ZenithOnSurfaceVariant.copy(alpha = 0.4f)
    lastRefreshStatus == null -> ZenithWarning
    lastRefreshStatus == "ok" -> ZenithSuccess
    else -> ZenithError
}

/** Закреплённая карточка «Веб-архив»: каталог с сервера Zenith. Переключатель — включить/выключить, шестерёнка — настройки. */
@Composable
private fun PhoneWebCatalogCard(onOpenSettings: () -> Unit, viewModel: WebCatalogSettingsViewModel = hiltViewModel()) {
    val cfg by viewModel.config.collectAsStateWithLifecycle()
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(ZenithDimens.paddingM).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(statusColor(cfg.enabled, "ok"), CircleShape))
            Spacer(Modifier.width(ZenithDimens.paddingM))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        cfg.name, style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(ZenithDimens.paddingS))
                    Text(
                        "КАТАЛОГ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, softWrap = false,
                        modifier = Modifier
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Text(
                    when {
                        !cfg.enabled -> "Выключен — не загружается и не ищется"
                        cfg.type == com.platinum.ott.data.repository.CatalogType.ZENITH && cfg.isDefaultUrl -> "Сервер Zenith • Archive.org, YouTube"
                        else -> cfg.type.title + " • " + cfg.sourceSummary
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = cfg.enabled, onCheckedChange = { v -> viewModel.update { it.copy(enabled = v) } })
            IconButton(onClick = onOpenSettings) { Icon(Icons.Default.Settings, "Настройки веб-архива") }
        }
    }
}

/** Карточка «Открытые русскоязычные источники»: одной кнопкой подключает iptv-org (русский язык, Россия, Казахстан). */
@Composable
private fun PhoneOpenSourcesCard(status: String?, busy: Boolean, onAdd: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(ZenithDimens.paddingM).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS)) {
            Text("Открытые русскоязычные источники", style = MaterialTheme.typography.titleMedium)
            Text(
                status ?: "iptv-org: русский язык (все страны), Россия, Казахстан • каналы из них не скрываются автоскрытием",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = onAdd, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Загрузка…" else "Подключить") }
        }
    }
}

/** Закреплённая карточка «Дополнительные каталоги»: сколько подключено и включено; открывает список. */
@Composable
private fun PhoneWebCatalogsEntryCard(onOpen: () -> Unit, viewModel: com.platinum.ott.presentation.screens.sources.WebCatalogsViewModel = hiltViewModel()) {
    val extras by viewModel.extras.collectAsStateWithLifecycle()
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Row(Modifier.padding(ZenithDimens.paddingM).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Дополнительные каталоги", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (extras.isEmpty()) "Не добавлены • Archive.org напрямую, JSON-лента, свой сервер"
                    else "Подключено: ${extras.size} • включено: ${extras.count { it.enabled }}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onOpen) { Icon(Icons.Default.Settings, "Дополнительные каталоги") }
        }
    }
}
