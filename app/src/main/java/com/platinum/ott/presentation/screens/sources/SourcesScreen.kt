package com.platinum.ott.presentation.screens.sources

import com.platinum.ott.presentation.components.focusRingColor

import com.platinum.ott.ui.theme.ZenithOnSurface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import com.platinum.ott.presentation.screens.channels.TvActionCell
import com.platinum.ott.presentation.screens.channels.TvModal
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.ui.theme.*

/**
 * Заменяет прежний SetupScreen.kt (одноразовая настройка одного источника)
 * — теперь список уже подключённых плейлистов/панелей с добавлением через
 * URL/локальный файл/QR (следующая подзадача — сам диалог добавления,
 * onAddSourceClick пока просто прокидывается наружу в NavHost).
 *
 * Кнопки-обходы (Избранное/История/Настройки), которые раньше были в углу
 * SetupScreen.kt как наследие версии без нормальной навигации — здесь их
 * нет вообще, вместо них обычная кнопка "Назад" (см. CacheManagementScreen.kt
 * — тот же паттерн для экранов второго уровня внутри Настроек, без
 * NavSidebar, который используется только для верхнеуровневых экранов).
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun SourcesScreen(
    onBackPressed: () -> Unit,
    onAddSourceClick: () -> Unit,
    // «Настройки на главной» из меню источника (id источника).
    onOpenHomeSettings: (String) -> Unit = {},
    // «Веб-архив» (каталог с сервера Zenith) — закреплённая карточка вверху списка.
    onOpenWebCatalog: () -> Unit = {},
    // Дополнительные каталоги: Archive.org напрямую, JSON-лента, другие серверы.
    onOpenWebCatalogs: () -> Unit = {},
    // Вкладки раздела «Каналы» (план 07): если заданы — рисуются в шапке рядом с заголовком.
    headerExtra: (@Composable () -> Unit)? = null,
    // Заголовок, когда вкладок нет (экран «Источники каталога» из Настроек).
    title: String = "Источники",
    filter: SourceFilter = SourceFilter.ALL,
    viewModel: SourcesViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val refreshingIds by viewModel.refreshingIds.collectAsStateWithLifecycle()
    val openStatus by viewModel.openStatus.collectAsStateWithLifecycle()
    val openBusy by viewModel.openBusy.collectAsStateWithLifecycle()
    var renameTarget by remember { mutableStateOf<SourceUiItem?>(null) }
    var deleteTarget by remember { mutableStateOf<SourceUiItem?>(null) }
    val context = LocalContext.current
    // НОВОЕ (подключение reimportFile() к UI): один лаунчер на весь экран —
    // держим id источника, для которого открыли выбор файла, тот же приём,
    // что и filePicker в AddSourceScreen.kt.
    var reimportTargetId by remember { mutableStateOf<String?>(null) }
    val reimportFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val sourceId = reimportTargetId
        reimportTargetId = null
        if (uri == null || sourceId == null) return@rememberLauncherForActivityResult
        runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() }
            .getOrNull()
            ?.let { content -> viewModel.reimportFile(sourceId, content) }
    }

    // ФИКС (аудит): SourcesViewModel грузит список один раз в init{} —
    // при возврате с AddSourceScreen (отдельный ViewModel) новый источник
    // не появлялся, пока не выйти с экрана целиком и не зайти заново.
    // Тот же приём, что уже есть в SettingsScreen.kt для аналогичного случая.
    LaunchedEffect(filter) { viewModel.setFilter(filter); viewModel.load() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(start = ZenithDimens.tvOverscanPadding, top = ZenithDimens.paddingXXL, end = ZenithDimens.tvOverscanPadding, bottom = ZenithDimens.paddingXXL)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (headerExtra != null) {
                headerExtra()
                Spacer(Modifier.weight(1f))
            } else {
                Text(title, style = MaterialTheme.typography.displaySmall, color = ZenithOnSurface, modifier = Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(ZenithDimens.paddingXL))

        val sources = (uiState as? SourcesUiState.Success)?.sources.orEmpty()

        // Веб-архив — каталог, а не плейлист каналов: на вкладке «Каналы» его карточки нет.
        val showWeb = filter != SourceFilter.CHANNELS
        if (sources.isEmpty() && !showWeb && filter == SourceFilter.CATALOG) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text("Пока нет ни одного источника", color = ZenithOnSurface.copy(alpha = 0.6f))
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS)
            ) {
                if (showWeb) item(key = "web_catalog") { WebCatalogSourceCard(onOpenSettings = onOpenWebCatalog) }
                if (showWeb) item(key = "web_catalogs") { WebCatalogsEntryCard(onOpen = onOpenWebCatalogs) }
                if (filter != SourceFilter.CATALOG) item(key = "open_sources") {
                    OpenSourcesCard(status = openStatus, busy = openBusy, onAdd = { viewModel.addOpenRussianSources() })
                }
                if (sources.isEmpty()) item(key = "no_sources") {
                    Text("Своих источников пока нет — добавьте плейлист или Xtream.", color = ZenithOnSurface.copy(alpha = 0.6f), modifier = Modifier.padding(ZenithDimens.paddingM))
                }
                items(sources, key = { it.id }) { item ->
                    SourceCard(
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

        Spacer(Modifier.height(ZenithDimens.paddingL))
        Button(scale = ButtonDefaults.scale(focusedScale = 1f), border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, focusRingColor()))), onClick = onAddSourceClick, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("+ Добавить источник")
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

/** Карточка «Открытые русскоязычные источники»: одной кнопкой подключает iptv-org (русский язык, Россия, Казахстан). */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun OpenSourcesCard(status: String?, busy: Boolean, onAdd: () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(ZenithShapeMedium).background(ZenithSurface)) {
        Row(Modifier.padding(ZenithDimens.paddingM).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Открытые русскоязычные источники", style = MaterialTheme.typography.titleMedium, color = ZenithOnSurface)
                Text(
                    status ?: "iptv-org: русский язык (все страны), Россия, Казахстан • каналы из них не скрываются автоскрытием",
                    style = MaterialTheme.typography.bodySmall, color = ZenithOnSurface.copy(alpha = 0.5f)
                )
            }
            Button(scale = ButtonDefaults.scale(focusedScale = 1f), border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(3.dp, focusRingColor()))), onClick = onAdd, enabled = !busy) {
                Text(if (busy) "Загрузка…" else "Подключить")
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SourceCard(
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
    // Раньше вся карточка была одним Surface(onClick = {}) — то есть САМА
    // строка была фокусируемой (реальный tv-material3 Surface с onClick),
    // но её onClick ничего не делает (пустая лямбда). С пульта фокус
    // останавливался на этой внешней рамке — пульт физически не мог
    // "провалиться" внутрь на реальные интерактивные элементы (Switch,
    // кнопка обновления, кнопка "⋮"), потому что Surface с собственным
    // onClick перехватывает нажатие OK/Center на себе, а не пропускает
    // его дальше на дочерний фокусируемый элемент. Отсюда ровно репорт
    // "источники — не управляется пультом, не обновить источник, ничего":
    // ViewModel.refresh()/setEnabled() и т.д. всегда были рабочими (см.
    // SourcesViewModel.kt), просто их некому было вызвать с пульта.
    // Заменено на декоративный Box (не Surface, без onClick, не
    // фокусируется само по себе) — теперь Switch/IconButton внутри
    // получают фокус напрямую, каждый по отдельности, обычной
    // фокус-навигацией Compose (тот же вывод, что и в остальном аудите
    // пульта в этой сессии — см. PlayerScreen.kt/QrScanScreen.kt/
    // PlaybackMenuOverlay.kt).
    // Строка, в которой сейчас фокус (на тумблере, «Обновить» или «⋮»), подсвечивается целиком светлой рамкой и фоном —
    // сразу видно, КАКОЙ источник выбран; а сам элемент внутри строки — ярче (см. TvIconButton и FocusSwitch).
    var rowFocused by remember(item.id) { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { rowFocused = it.hasFocus }
            .clip(ZenithShapeMedium)
            .background(if (rowFocused) ZenithOnSurface.copy(alpha = 0.14f) else ZenithSurface)
            .border(if (rowFocused) 2.dp else 0.dp, if (rowFocused) focusRingColor() else Color.Transparent, ZenithShapeMedium)
    ) {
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
                    Text(item.label, style = MaterialTheme.typography.titleMedium, color = ZenithOnSurface)
                    Spacer(Modifier.width(ZenithDimens.paddingS))
                    Text(
                        if (item.type == "m3u") "M3U" else "Xtream",
                        style = MaterialTheme.typography.labelSmall,
                        color = ZenithOnSurface.copy(alpha = 0.5f)
                    )
                }
                Text(
                    "${sourceCountsText(item)} • ${formatLastRefreshed(item.lastRefreshedAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = ZenithOnSurface.copy(alpha = 0.5f)
                )
                if (item.lastRefreshStatus != null && item.lastRefreshStatus != "ok") {
                    Text("⚠ ${item.lastRefreshStatus}", style = MaterialTheme.typography.bodySmall, color = ZenithError)
                }
            }

            com.platinum.ott.presentation.components.FocusSwitch(checked = item.enabled, onCheckedChange = onToggleEnabled)
            Spacer(Modifier.width(ZenithDimens.paddingS))

            if (isRefreshing) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            } else {
                TvIconButton(onClick = onRefresh, contentDescription = "Обновить", icon = Icons.Default.Refresh)
            }

            // НОВОЕ — подключение repository.reimportFile() к UI: обычная
            // "Обновить" для файлового источника перечитывает тот же старый
            // снапшот на диске (см. комментарий у SourceUiItem.isFileSource),
            // единственный способ подтянуть изменения — выбрать файл заново.
            if (item.isFileSource) {
                Spacer(Modifier.width(ZenithDimens.paddingS))
                TvIconButton(onClick = onReimportFile, contentDescription = "Переимпортировать файл", icon = Icons.Default.UploadFile)
            }

            TvIconButton(onClick = { showMenu = true }, contentDescription = "Действия", icon = Icons.Default.MoreVert)
        }
    }

    if (showMenu) {
        SourceActionsDialog(
            item = item,
            onDismiss = { showMenu = false },
            onHomeSettings = onHomeSettings,
            onRename = onRename,
            onMoveUp = onMoveUp,
            onMoveDown = onMoveDown,
            onDelete = onDelete
        )
    }
}

/**
 * Действия над источником — крупное окно вместо маленького выпадающего меню: у выпадающего тёмный текст на синем фоне
 * читался плохо и фокус на пунктах был еле виден. Здесь тот же вид, что у «Меню каналов»: широкие кнопки с иконкой,
 * яркая рамка на выбранной.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SourceActionsDialog(
    item: SourceUiItem,
    onDismiss: () -> Unit,
    onHomeSettings: () -> Unit,
    onRename: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit
) {
    // Фокус при открытии — на первом доступном пункте (недоступные, например «вверх» у первого источника, пропускаются).
    val hasHome = item.contentCount > 0
    TvModal(title = item.label, subtitle = "Действия с источником", onDismiss = onDismiss, minCell = 400.dp, maxWidth = 480.dp, maxHeight = 520.dp) { first ->
        if (hasHome) item {
            TvActionCell("Настройки на главной", onClick = { onDismiss(); onHomeSettings() }, modifier = Modifier.focusRequester(first), icon = Icons.Default.Home,
                hint = "Какие группы показывать на главном экране")
        }
        item {
            TvActionCell("Изменить название", onClick = { onDismiss(); onRename() },
                modifier = if (hasHome) Modifier else Modifier.focusRequester(first), icon = Icons.Default.Edit)
        }
        item {
            TvActionCell("Приоритет вверх", onClick = { onDismiss(); onMoveUp() }, icon = Icons.Default.KeyboardArrowUp,
                hint = if (item.isFirst) "Уже первый" else "Каналы этого источника будут выбираться раньше", enabled = !item.isFirst)
        }
        item {
            TvActionCell("Приоритет вниз", onClick = { onDismiss(); onMoveDown() }, icon = Icons.Default.KeyboardArrowDown,
                hint = if (item.isLast) "Уже последний" else "Каналы этого источника будут выбираться позже", enabled = !item.isLast)
        }
        item {
            TvActionCell("Удалить", onClick = { onDismiss(); onDelete() }, icon = Icons.Default.Delete, danger = true,
                hint = "Потребуется подтверждение")
        }
    }
}

/** «N каналов • M в каталоге» — показываются только ненулевые части. */
internal fun sourceCountsText(item: SourceUiItem): String {
    val parts = ArrayList<String>()
    if (item.channelCount > 0) parts.add("${item.channelCount} каналов")
    if (item.contentCount > 0 || item.channelCount == 0) parts.add("${item.contentCount} в каталоге")
    return parts.joinToString(" • ")
}

private fun statusColor(enabled: Boolean, lastRefreshStatus: String?): Color = when {
    !enabled -> ZenithOnSurface.copy(alpha = 0.3f)
    lastRefreshStatus == null -> ZenithWarning
    lastRefreshStatus == "ok" -> ZenithSuccess
    else -> ZenithError
}

/**
 * Раньше "Обновить"/"⋮" были обычным androidx.compose.material3.IconButton —
 * реальный репорт с TV: даже после того, как их стало можно достать
 * фокусом (см. комментарий у SourceCard выше), САМ факт фокуса на кнопке
 * не был виден на экране — у обычного IconButton indication по умолчанию
 * это едва заметная рябь (ripple), рассчитанная на прикосновение пальцем
 * с телефона в упор, а не на то, чтобы быть видной с дивана на TV. Тот же
 * репорт отмечает, что это старая проблема и в других местах приложения,
 * где подсветка формально есть, но слишком блёклая, чтобы её заметить —
 * здесь чиним конкретно эти две кнопки явным фоном при фокусе, вместо
 * системного ripple.
 */
@Composable
private fun TvIconButton(onClick: () -> Unit, contentDescription: String, icon: ImageVector) {
    var isFocused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .size(44.dp)
            .scale(if (isFocused) 1.12f else 1f)
            .clip(CircleShape)
            // В фокусе — сплошной светлый круг с тёмным значком: так кнопку видно с дивана на любом фоне.
            .background(if (isFocused) Color.White else Color.Transparent)
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription, tint = if (isFocused) Color(0xFF0B1B3A) else ZenithOnSurface)
    }
}

/**
 * Закреплённая карточка «Веб-архив»: каталог с сервера Zenith (Archive.org, YouTube). Переключатель включает/выключает
 * его целиком; шестерёнка открывает настройки (адрес сервера, ряды, фильтры, скрытые тайтлы).
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun WebCatalogSourceCard(onOpenSettings: () -> Unit, viewModel: WebCatalogSettingsViewModel = hiltViewModel()) {
    val cfg by viewModel.config.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxWidth().clip(ZenithShapeMedium).background(ZenithSurface)) {
        Row(Modifier.padding(ZenithDimens.paddingM).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(statusColor(cfg.enabled, "ok"), CircleShape))
            Spacer(Modifier.width(ZenithDimens.paddingM))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(cfg.name, style = MaterialTheme.typography.titleMedium, color = ZenithOnSurface)
                    Spacer(Modifier.width(ZenithDimens.paddingS))
                    Text("КАТАЛОГ", style = MaterialTheme.typography.labelSmall, color = ZenithOnSurface.copy(alpha = 0.5f))
                }
                Text(
                    when {
                        !cfg.enabled -> "Выключен — не загружается и не ищется"
                        cfg.type == com.platinum.ott.data.repository.CatalogType.ZENITH && cfg.isDefaultUrl -> "Сервер Zenith • Archive.org, YouTube"
                        else -> cfg.type.title + " • " + cfg.sourceSummary
                    },
                    style = MaterialTheme.typography.bodySmall, color = ZenithOnSurface.copy(alpha = 0.5f)
                )
            }
            com.platinum.ott.presentation.components.FocusSwitch(checked = cfg.enabled, onCheckedChange = { v -> viewModel.update { it.copy(enabled = v) } })
            Spacer(Modifier.width(ZenithDimens.paddingS))
            TvIconButton(onClick = onOpenSettings, contentDescription = "Настройки веб-архива", icon = Icons.Default.Settings)
        }
    }
}

/** Закреплённая карточка «Дополнительные каталоги»: сколько подключено и включено; открывает список. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun WebCatalogsEntryCard(onOpen: () -> Unit, viewModel: WebCatalogsViewModel = hiltViewModel()) {
    val extras by viewModel.extras.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxWidth().clip(ZenithShapeMedium).background(ZenithSurface)) {
        Row(Modifier.padding(ZenithDimens.paddingM).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Дополнительные каталоги", style = MaterialTheme.typography.titleMedium, color = ZenithOnSurface)
                Text(
                    if (extras.isEmpty()) "Не добавлены • Archive.org напрямую, JSON-лента, свой сервер"
                    else "Подключено: ${extras.size} • включено: ${extras.count { it.enabled }}",
                    style = MaterialTheme.typography.bodySmall, color = ZenithOnSurface.copy(alpha = 0.5f)
                )
            }
            TvIconButton(onClick = onOpen, contentDescription = "Дополнительные каталоги", icon = Icons.Default.Settings)
        }
    }
}
