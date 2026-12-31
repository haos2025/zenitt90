package com.platinum.ott.presentation.screens.settings

import com.platinum.ott.presentation.components.focusRingColor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.launch
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.tv.material3.*
import com.platinum.ott.core.CONTROLS_HIDE_DELAY_OPTIONS_MS
import com.platinum.ott.core.LiveArrowMode
import com.platinum.ott.core.PROGRESS_STRIP_DP_OPTIONS
import com.platinum.ott.core.formatControlsHideDelay
import com.platinum.ott.core.nextAfter
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.core.platform.safeRequestFocus
import com.platinum.ott.presentation.components.NavSidebar
import com.platinum.ott.presentation.settings.SettingsCategory
import com.platinum.ott.ui.theme.*

// ТВ: настройки по категориям (план 09). Слева — колонка категорий, справа — строки выбранной.
// Категория выбирается фокусом; Вправо/OK — в правую панель; Влево/Назад — обратно на выбранную категорию.
// Ключи SharedPreferences и логика не менялись — только расположение строк.
// Связь строк страницы с экраном: какая строка-переход была нажата (чтобы вернуть на неё фокус
// после возврата с «Источники»/«Синхронизация»/«Кэш» и т.п.).
private class RowFocusHost(val restoreKey: String?, val onClicked: (String) -> Unit, val onRestored: () -> Unit)
private val LocalRowFocus = compositionLocalOf { RowFocusHost(null, {}, {}) }

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun SettingsScreen(navController: NavHostController, onCacheManagementClick: () -> Unit, onForceOtaUpdateClick: () -> Unit, onPluginsClick: () -> Unit = {}, onSyncClick: () -> Unit = {}, onSourcesClick: () -> Unit = {}, onEpgClick: () -> Unit = {}, onErrorLogClick: () -> Unit = {}, onRemoteKeysClick: () -> Unit = {}, viewModel: SettingsViewModel = hiltViewModel()) {
    // Последняя открытая категория помним и между заходами на экран (rememberSaveable не переживает уход через боковую панель).
    var selectedId by rememberSaveable { mutableStateOf(SettingsMemory.lastCategoryId ?: SettingsCategory.PLAYBACK.id) }
    LaunchedEffect(selectedId) { SettingsMemory.lastCategoryId = selectedId }
    var lastRowKey by rememberSaveable { mutableStateOf<String?>(null) }
    val category = SettingsCategory.fromId(selectedId)
    val categoryRequesters = remember { SettingsCategory.entries.associateWith { FocusRequester() } }
    val panelRequester = remember { FocusRequester() }
    var panelHasFocus by remember { mutableStateOf(false) }
    val panelFocusNow = rememberUpdatedState(panelHasFocus)
    val rowHost = remember(lastRowKey) { RowFocusHost(lastRowKey, { lastRowKey = it }, { lastRowKey = null }) }

    // Экран пересоздаётся при возврате с «Источники»/«Синхронизация» — статусы обновляем заново.
    LaunchedEffect(Unit) {
        viewModel.refreshStatusRows()
        withFrameNanos { }
        if (lastRowKey == null) {
            categoryRequesters[SettingsCategory.fromId(selectedId)]?.safeRequestFocus()
        } else {
            // Вернулись с вложенного экрана: строка сама заберёт фокус; если её нет — страхуемся категорией.
            repeat(4) { withFrameNanos { } }
            if (!panelFocusNow.value) {
                lastRowKey = null
                categoryRequesters[SettingsCategory.fromId(selectedId)]?.safeRequestFocus()
            }
        }
    }
    // Назад из правой панели — на выбранную категорию; со списка категорий — обычный выход.
    BackHandler(enabled = panelHasFocus) { categoryRequesters[category]?.safeRequestFocus() }

    CompositionLocalProvider(LocalRowFocus provides rowHost) {
    Row(Modifier.fillMaxSize()) {
        NavSidebar(navController)
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(start = ZenithDimens.paddingL, top = ZenithDimens.paddingXXL, end = ZenithDimens.tvOverscanPadding, bottom = ZenithDimens.paddingXL)
        ) {
            Column(
                Modifier
                    .width(260.dp)
                    .fillMaxHeight()
                    // Вход в список разделов (из боковой панели или стрелкой «Влево» из страницы) — всегда на
                    // текущий раздел, а не на ближайший по высоте: иначе раздел менялся сам собой.
                    .focusProperties { enter = { categoryRequesters.getValue(category) } }
                    .focusGroup()
                    .verticalScroll(rememberScrollState())
            ) {
                Text("Настройки", style = MaterialTheme.typography.displaySmall, color = ZenithOnSurface)
                Spacer(Modifier.height(ZenithDimens.paddingL))
                SettingsCategory.entries.forEach { cat ->
                    CategoryItem(
                        category = cat,
                        selected = cat == category,
                        requester = categoryRequesters.getValue(cat),
                        panelRequester = panelRequester,
                        onFocused = { if (selectedId != cat.id) selectedId = cat.id }
                    )
                }
                Spacer(Modifier.height(ZenithDimens.paddingL))
            }
            Spacer(Modifier.width(ZenithDimens.paddingL))
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .focusRequester(panelRequester)
                    // Влево из любой строки панели — на выбранную категорию, а не на ближайшую по геометрии.
                    .focusProperties { left = categoryRequesters.getValue(category) }
                    .onFocusChanged { panelHasFocus = it.hasFocus }
                    // Вход в панель (Вправо/OK с категории) — на последнюю строку, где был фокус; иначе на первую.
                    .focusRestorer()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(category.title, style = MaterialTheme.typography.headlineMedium, color = ZenithOnSurface)
                Text(category.subtitle, style = MaterialTheme.typography.bodyMedium, color = ZenithOnSurfaceVariant)
                Spacer(Modifier.height(ZenithDimens.paddingM))
                CategoryPage(
                    category = category,
                    viewModel = viewModel,
                    onCacheManagementClick = onCacheManagementClick,
                    onForceOtaUpdateClick = onForceOtaUpdateClick,
                    onPluginsClick = onPluginsClick,
                    onSyncClick = onSyncClick,
                    onSourcesClick = onSourcesClick,
                    onEpgClick = onEpgClick,
                    onErrorLogClick = onErrorLogClick,
                    onRemoteKeysClick = onRemoteKeysClick
                )
                Spacer(Modifier.height(ZenithDimens.paddingXL))
            }
        }
    }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun CategoryItem(category: SettingsCategory, selected: Boolean, requester: FocusRequester, panelRequester: FocusRequester, onFocused: () -> Unit) {
    Surface(
        onClick = { panelRequester.safeRequestFocus() },
        shape = ClickableSurfaceDefaults.shape(ZenithShapeSmall),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent,
            contentColor = ZenithOnSurface,
            focusedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
            focusedContentColor = ZenithOnSurface,
            pressedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
            pressedContentColor = ZenithOnSurface
        ),
        border = focusRing(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .focusRequester(requester)
            // Вправо с категории — всегда в первую строку панели, а не в ближайшую по высоте.
            .focusProperties { right = panelRequester }
            .onFocusChanged { if (it.isFocused) onFocused() }
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = ZenithDimens.paddingSM, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(category.icon, contentDescription = null, tint = if (selected) MaterialTheme.colorScheme.primary else ZenithOnSurfaceVariant, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(ZenithDimens.paddingSM))
            Text(category.title, color = ZenithOnSurface, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun CategoryPage(
    category: SettingsCategory,
    viewModel: SettingsViewModel,
    onCacheManagementClick: () -> Unit,
    onForceOtaUpdateClick: () -> Unit,
    onPluginsClick: () -> Unit,
    onSyncClick: () -> Unit,
    onSourcesClick: () -> Unit,
    onEpgClick: () -> Unit,
    onErrorLogClick: () -> Unit,
    onRemoteKeysClick: () -> Unit = {}
) {
    when (category) {
        SettingsCategory.PLAYBACK -> {
            val quality by viewModel.quality.collectAsStateWithLifecycle()
            val subsByDefault by viewModel.subsByDefault.collectAsStateWithLifecycle()
            val subsAuto by viewModel.subsAutoGenerate.collectAsStateWithLifecycle()
            SettingsCard {
                CycleSetting("Качество по умолчанию", quality) { viewModel.cycleQuality() }
                SettingsDivider()
                // Готовые — вшитые в файл и внешние; «+ авто» — если их нет, субтитры создаются сами.
                CycleSetting("Субтитры по умолчанию", if (!subsByDefault) "Выкл" else if (!subsAuto) "Готовые" else "Готовые + авто") { viewModel.cycleSubsMode() }
                SettingsDivider()
                // Тихие места подтягиваются, громкие прижимаются — каналы звучат примерно одинаково.
                val volumeLevel by viewModel.volumeLevel.collectAsStateWithLifecycle()
                CycleSetting("Выравнивание громкости каналов", com.platinum.ott.core.AudioLeveler.modeTitles[volumeLevel]) { viewModel.cycleVolumeLevel() }
            }
            Spacer(Modifier.height(ZenithDimens.paddingM))
            val videoOutput by viewModel.videoOutput.collectAsStateWithLifecycle()
            val userAgentMode by viewModel.userAgentMode.collectAsStateWithLifecycle()
            SettingsCard {
                CycleSetting("Вывод видео (со следующего запуска плеера)", videoOutput.title) { viewModel.cycleVideoOutput() }
                SettingsDivider()
                // Часть IPTV-панелей отсекает незнакомого клиента: если каналы не открываются, попробуйте «Как VLC».
                CycleSetting("User-Agent для потоков", userAgentMode.title) { viewModel.cycleUserAgent() }
                SettingsDivider()
                // Запас на просадки сети: эфир идёт с задержкой, зато реже останавливается.
                val liveDelay by viewModel.liveDelay.collectAsStateWithLifecycle()
                CycleSetting("Отставание от прямого эфира", if (liveDelay == 0) "Выкл" else "$liveDelay с") { viewModel.cycleLiveDelay() }
                SettingsDivider()
                // Картинка встала без ошибки — плеер сам перезапускает поток (затем другой источник, затем качество ниже).
                val stallRestart by viewModel.stallRestart.collectAsStateWithLifecycle()
                CycleSetting("Перезапуск, если картинка встала", if (stallRestart == 0) "Выкл" else "через $stallRestart с") { viewModel.cycleStallRestart() }
            }
            Spacer(Modifier.height(ZenithDimens.paddingM))
            // Каналы, закрытые по гео: сначала напрямую, при отказе (403/451/таймаут) — через российский публичный прокси.
            val proxy by viewModel.proxyState.collectAsStateWithLifecycle()
            val proxyHttp by viewModel.proxyAllowHttp.collectAsStateWithLifecycle()
            var showProxyRisk by remember { mutableStateOf(false) }
            var showOwnProxy by remember { mutableStateOf(false) }
            SettingsCard {
                CycleSetting("Прокси для закрытых каналов", if (proxy.enabled) "Вкл" else "Выкл") {
                    if (proxy.enabled) viewModel.setProxyEnabled(false)
                    else if (!viewModel.setProxyEnabled(true)) showProxyRisk = true
                }
                SettingsDivider()
                NavRow("Свой прокси", if (proxy.hasOwn) proxy.ownLabel else "Не задан. Лучше публичных: ваш сервер", arrow = false, leaves = false) {
                    showOwnProxy = true
                }
                if (proxy.enabled && !proxy.hasOwn) {
                    SettingsDivider()
                    CycleSetting("Через прокси обычные http-потоки", if (proxyHttp) "Да" else "Нет") {
                        viewModel.setProxyAllowHttp(!proxyHttp)
                    }
                }
                if (proxy.enabled) {
                    SettingsDivider()
                    NavRow(if (proxy.hasOwn) "Проверить свой прокси" else "Обновить список прокси", proxy.summary, arrow = false, leaves = false) { viewModel.refreshProxies() }
                }
                SettingsDivider()
                // Пояснение: что видит прокси (то же, что в предупреждении перед первым включением).
                Text(PROXY_RISK_TEXT, color = ZenithOnSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            if (showProxyRisk) {
                ProxyRiskDialog(
                    onAccept = { viewModel.acceptProxyRisk(); viewModel.setProxyEnabled(true); showProxyRisk = false },
                    onDismiss = { showProxyRisk = false },
                )
            }
            if (showOwnProxy) {
                OwnProxyDialog(
                    initial = "",
                    hasOwn = proxy.hasOwn,
                    onSave = { viewModel.setOwnProxy(it) },
                    onClear = { viewModel.clearOwnProxy() },
                    onDismiss = { showOwnProxy = false },
                )
            }
        }
        SettingsCategory.PLAYER -> {
            val overlay by viewModel.playerOverlay.collectAsState()
            val hideDelay = overlay.hideDelayMs ?: 0
            SettingsCard {
                CycleSetting("Автоскрытие управления", formatControlsHideDelay(hideDelay)) {
                    viewModel.setControlsHideDelayMs(CONTROLS_HIDE_DELAY_OPTIONS_MS.nextAfter(hideDelay))
                }
                SettingsDivider()
                CycleSetting("Не скрывать на паузе", if (overlay.keepControlsWhenPaused) "Да" else "Нет") {
                    viewModel.setKeepControlsWhenPaused(!overlay.keepControlsWhenPaused)
                }
                SettingsDivider()
                CycleSetting("Следующая серия сама", if (overlay.autoPlayNext) "Вкл" else "Выкл") {
                    viewModel.setAutoPlayNext(!overlay.autoPlayNext)
                }
                SettingsDivider()
                CycleSetting("Полоска прогресса", if (overlay.showProgressStrip) "Вкл" else "Выкл") {
                    viewModel.setShowProgressStrip(!overlay.showProgressStrip)
                }
                if (overlay.showProgressStrip) {
                    SettingsDivider()
                    CycleSetting("Толщина полоски", "${overlay.progressStripDp} dp") {
                        viewModel.setProgressStripDp(PROGRESS_STRIP_DP_OPTIONS.nextAfter(overlay.progressStripDp))
                    }
                }
                SettingsDivider()
                CycleSetting("Показывать прогрузку", if (overlay.showBuffered) "Да" else "Нет") {
                    viewModel.setShowBuffered(!overlay.showBuffered)
                }
            }
            Spacer(Modifier.height(ZenithDimens.paddingM))
            // Боковая панель «Каналы» поверх видео (открывается из плеера).
            val panelLeft by viewModel.channelsPanelLeft.collectAsStateWithLifecycle()
            val panelAlpha by viewModel.channelsPanelAlpha.collectAsStateWithLifecycle()
            val menuPill by viewModel.playerMenuPill.collectAsStateWithLifecycle()
            SettingsCard {
                CycleSetting("Окно настроек плеера", if (menuPill) "Пилюля раскрывается" else "Два плавающих блока") {
                    viewModel.togglePlayerMenuPill()
                }
                SettingsDivider()
                val progressStyle by viewModel.progressStyle.collectAsStateWithLifecycle()
                CycleSetting("Вид полосы прогресса", viewModel.progressStyleTitles[progressStyle]) {
                    viewModel.cycleProgressStyle()
                }
                SettingsDivider()
                val animationMode by viewModel.animationMode.collectAsStateWithLifecycle()
                CycleSetting("Анимации", viewModel.animationModeTitles[animationMode]) {
                    viewModel.cycleAnimationMode()
                }
                SettingsDivider()
                // Окно «Каналы» на ТВ: как сворачивается список категорий. «Авто» следит за подвисаниями приставки.
                val catsCollapseMode by viewModel.catsCollapseMode.collectAsStateWithLifecycle()
                CycleSetting("Сворачивание категорий каналов", viewModel.catsCollapseTitles[catsCollapseMode]) {
                    viewModel.cycleCatsCollapseMode()
                }
                SettingsDivider()
                CycleSetting("Панель каналов в плеере", if (panelLeft) "Слева" else "Справа") {
                    viewModel.setChannelsPanelLeft(!panelLeft)
                }
                SettingsDivider()
                CycleSetting("Прозрачность панели каналов", "${(panelAlpha * 100).toInt()}%") {
                    viewModel.cycleChannelsPanelAlpha()
                }
                SettingsDivider()
                // «Влево» и «Вправо» на канале в панели — по выбору из одного списка действий.
                val panelLeftAction by viewModel.channelsPanelLeftAction.collectAsStateWithLifecycle()
                CycleSetting("«Влево» на канале", panelLeftAction.title) {
                    viewModel.cycleChannelsPanelLeft()
                }
                SettingsDivider()
                val panelRight by viewModel.channelsPanelRight.collectAsStateWithLifecycle()
                CycleSetting("«Вправо» на канале", panelRight.title) {
                    viewModel.cycleChannelsPanelRight()
                }
            }
            Spacer(Modifier.height(ZenithDimens.paddingM))
            // Бывшая группа «Управление пультом».
            val modes = LiveArrowMode.values().toList()
            SettingsCard {
                CycleSetting("Стрелки в эфире", overlay.liveArrowMode.title) {
                    viewModel.setLiveArrowMode(modes.nextAfter(overlay.liveArrowMode))
                }
                SettingsDivider()
                NavRow("Назначение кнопок", "Каждая кнопка пульта: короткое и долгое нажатие", onClick = onRemoteKeysClick)
                SettingsDivider()
                CycleSetting("«Назад» в окнах плеера", if (overlay.backClosesAll) "Закрывает всё сразу" else "По шагам") {
                    viewModel.setBackClosesAll(!overlay.backClosesAll)
                }
            }
        }
        SettingsCategory.APPEARANCE -> {
            val appearance by viewModel.appearance.collectAsStateWithLifecycle()
            var confirmReset by remember { mutableStateOf(false) }
            // Пример карточки с текущими размером/акцентом — не фокусируется, чтобы не мешать D-pad.
            Box(Modifier.focusProperties { canFocus = false }.padding(bottom = ZenithDimens.paddingM)) {
                com.platinum.ott.presentation.components.MovieCard(title = "Пример карточки", poster = "", year = 2024, onClick = {}, rating = 7.8, progress = 0.4f)
            }
            SettingsCard {
                // Как на смартфоне: все варианты на виду, выбор — OK на нужном (а не перебор по кругу).
                OptionRow("Размер элементов", com.platinum.ott.ui.theme.SIZE_STEP_TITLES, appearance.sizeStep) { viewModel.setSizeStep(it) }
                SettingsDivider()
                OptionRow(
                    "Акцентный цвет",
                    com.platinum.ott.ui.theme.AccentColor.entries.map { it.title },
                    com.platinum.ott.ui.theme.AccentColor.entries.indexOf(appearance.accent),
                    dots = com.platinum.ott.ui.theme.AccentColor.entries.map { it.color }
                ) { viewModel.setAccent(com.platinum.ott.ui.theme.AccentColor.entries[it]) }
                SettingsDivider()
                OptionRow(
                    "Рамка фокуса",
                    com.platinum.ott.ui.theme.FocusStyle.entries.map { it.title },
                    com.platinum.ott.ui.theme.FocusStyle.entries.indexOf(appearance.focusStyle)
                ) { viewModel.setFocusStyle(com.platinum.ott.ui.theme.FocusStyle.entries[it]) }
                SettingsDivider()
                OptionRow(
                    "Картинки в карточках",
                    com.platinum.ott.ui.theme.ImageScaleMode.entries.map { it.title },
                    com.platinum.ott.ui.theme.ImageScaleMode.entries.indexOf(appearance.imageScale)
                ) { viewModel.setImageScale(com.platinum.ott.ui.theme.ImageScaleMode.entries[it]) }
                SettingsDivider()
                // Форма карточек каналов на ТВ настраивается в «Меню» экрана «Каналы».
                com.platinum.ott.ui.theme.CardSection.entries.filter { it != com.platinum.ott.ui.theme.CardSection.CHANNELS }.forEach { sec ->
                    OptionRow(
                        "Карточки: ${sec.title}",
                        com.platinum.ott.ui.theme.CardStyle.entries.map { it.titleFor(sec) },
                        com.platinum.ott.ui.theme.CardStyle.entries.indexOf(appearance.styleOf(sec))
                    ) { viewModel.setCardStyle(sec, com.platinum.ott.ui.theme.CardStyle.entries[it]) }
                    SettingsDivider()
                }
                OptionRow(
                    "Раскладка (избранное, история, сериалы)",
                    com.platinum.ott.ui.theme.TvLayout.entries.map { it.title },
                    com.platinum.ott.ui.theme.TvLayout.entries.indexOf(appearance.tvLayout)
                ) { viewModel.setTvLayout(com.platinum.ott.ui.theme.TvLayout.entries[it]) }
                SettingsDivider()
                // Листание категорий стрелками и смена поиска всегда показывают список с начала; настройка — для входа по OK/«Вправо».
                val categoryEntry by viewModel.categoryEntry.collectAsStateWithLifecycle()
                OptionRow(
                    "Каналы: позиция списка при входе в категорию",
                    com.platinum.ott.core.CategoryEntry.modeTitles,
                    categoryEntry
                ) { viewModel.setCategoryEntry(it) }
                SettingsDivider()
                NavRow(
                    if (confirmReset) "Нажмите ещё раз — сбросить" else "Сбросить внешний вид",
                    "Размер, акцент и картинки вернутся к исходным",
                    arrow = false,
                    leaves = false,
                    onFocusLost = { confirmReset = false }
                ) {
                    if (confirmReset) { viewModel.resetAppearance(); confirmReset = false } else confirmReset = true
                }
            }
            Spacer(Modifier.height(ZenithDimens.paddingM))
            // «Язык» оставлен заглушкой: реальный переключатель требует вынести весь текст в string-ресурсы.
            SettingsCard { SettingsItem("Язык", "Скоро") }
        }
        SettingsCategory.NETWORK -> {
            val timeout by viewModel.timeoutSeconds.collectAsStateWithLifecycle()
            val maxMobile by viewModel.maxMobileQuality.collectAsStateWithLifecycle()
            SettingsCard {
                CycleSetting("Таймаут запроса", "$timeout сек") { viewModel.cycleTimeout() }
                SettingsDivider()
                CycleSetting("Макс. качество на моб. данных", maxMobile) { viewModel.cycleMaxMobileQuality() }
                SettingsDivider()
                NavRow("Управление кэшем", "Размер по категориям и очистка", onClick = onCacheManagementClick)
                SettingsDivider()
                val lastSyncedAtMs by viewModel.lastSyncedAtMs.collectAsStateWithLifecycle()
                NavRow("Мои устройства", "Последняя синхронизация: ${formatLastSynced(lastSyncedAtMs)}", onClick = onSyncClick)
            }
        }
        SettingsCategory.NOTIFICATIONS -> {
            val newEpisodes by viewModel.newEpisodes.collectAsStateWithLifecycle()
            SettingsCard {
                // Сериал должен быть в Избранном, чтобы отслеживаться.
                CycleSetting("Новые серии (избранные сериалы)", if (newEpisodes) "Вкл" else "Выкл") { viewModel.setNewEpisodes(!newEpisodes) }
                SettingsDivider()
                SettingsItem("Новый контент", "Скоро")
            }
        }
        SettingsCategory.SOURCES -> {
            val sourcesCount by viewModel.sourcesCount.collectAsStateWithLifecycle()
            val ctx = LocalContext.current
            remember { com.platinum.ott.core.CatalogModeStore.ensureLoaded(ctx); true }
            val vodOn by com.platinum.ott.core.CatalogModeStore.vodEnabled.collectAsStateWithLifecycle()
            SettingsCard {
                // На ТВ по умолчанию выключен: из панели уходят «Главная», «Поиск», «Сериалы», «Избранное».
                CycleSetting("Каталог фильмов и сериалов", if (vodOn) "Вкл" else "Выкл") {
                    com.platinum.ott.core.CatalogModeStore.setVodEnabled(ctx, !vodOn)
                }
                SettingsDivider()
                NavRow(
                    "Все источники (каналы, фильмы, сериалы)",
                    if (sourcesCount == 0) "Не настроено" else "$sourcesCount подключено",
                    onClick = onSourcesClick
                )
                SettingsDivider()
                NavRow("Телепрограмма (EPG)", "Статус и обновление", onClick = onEpgClick)
                SettingsDivider()
                NavRow("Плагины", "Каталог и управление плагинами", onClick = onPluginsClick)
            }
        }
        SettingsCategory.MAINTENANCE -> {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val context = LocalContext.current
            val versionName = remember {
                try { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "—" } catch (_: Exception) { "—" }
            }
            val otaStatus = when (val state = uiState) {
                is SettingsUiState.Loading -> "Обновление…"
                is SettingsUiState.Success -> "Готово: обновлено ${state.result.updated}, пропущено ${state.result.skipped}, ошибок ${state.result.failed}"
                is SettingsUiState.Error -> "Ошибка: ${state.message}"
                else -> "Скачать свежие версии парсеров"
            }
            SettingsCard {
                NavRow("Обновить парсеры", otaStatus, arrow = false, leaves = false) {
                    if (uiState !is SettingsUiState.Loading) { viewModel.runOtaUpdate(); onForceOtaUpdateClick() }
                }
                SettingsDivider()
                NavRow("Журнал ошибок", "Сбои плеера, сети и аварии — читать прямо на экране", onClick = onErrorLogClick)
                SettingsDivider()
                SettingsItem("Версия приложения", versionName)
            }
        }
    }
}

// "N мин/ч/дн назад" — та же приблизительная точность, что и остальные
// текстовые значения на этом экране ("15 сек", "720p"), не претендует на
// грамматически верное согласование числительных для всех N.
private fun formatLastSynced(ms: Long): String {
    if (ms <= 0L) return "никогда"
    val diffMin = (System.currentTimeMillis() - ms) / 60000
    return when {
        diffMin < 1 -> "только что"
        diffMin < 60 -> "$diffMin мин назад"
        diffMin < 60 * 24 -> "${diffMin / 60} ч назад"
        else -> "${diffMin / (60 * 24)} дн назад"
    }
}

// Карточка группы строк внутри страницы категории: скругление, лёгкий фон и обводка,
// ряды внутри разделены SettingsDivider().
@Composable private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ZenithShapeMedium)
            .background(ZenithSurfaceVariant.copy(alpha = 0.5f))
            .border(1.dp, ZenithOnSurface.copy(alpha = 0.08f), ZenithShapeMedium)
            .padding(vertical = ZenithDimens.paddingXS, horizontal = ZenithDimens.paddingS),
        content = content
    )
}
@OptIn(ExperimentalTvMaterial3Api::class) @Composable private fun SettingsDivider() {
    HorizontalDivider(color = ZenithOnSurface.copy(alpha = 0.08f))
}
@OptIn(ExperimentalTvMaterial3Api::class) @Composable private fun SettingsItem(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = ZenithDimens.paddingSM, vertical = 14.dp)) { Text(label, color = ZenithOnSurface, modifier = Modifier.weight(1f)); Text(value, color = ZenithOnSurfaceVariant) }
}
// Единая обводка фокуса для строк настроек: на светлых/тёмных темах и любом акценте видно, где фокус.
/** Память экрана настроек на время работы приложения. */
private object SettingsMemory { @Volatile var lastCategoryId: String? = null }

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun focusRing() = ClickableSurfaceDefaults.border(
    focusedBorder = Border(BorderStroke(2.dp, focusRingColor()), shape = ZenithShapeSmall)
)

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun rowColors() = ClickableSurfaceDefaults.colors(
    containerColor = Color.Transparent,
    contentColor = ZenithOnSurface,
    focusedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
    focusedContentColor = ZenithOnSurface,
    pressedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
    pressedContentColor = ZenithOnSurface
)

// Строка при фокусе подтягивается в видимую область С ЗАПАСОМ сверху/снизу — видно соседние строки,
// а не только саму строку впритык к краю экрана. Если строка помечена для возврата (после вложенного экрана),
// она сама забирает фокус.
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.settingsRowFocus(key: String, requester: FocusRequester): Modifier {
    val host = LocalRowFocus.current
    val bring = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    var size by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(host.restoreKey) {
        if (host.restoreKey == key) {
            withFrameNanos { }
            requester.safeRequestFocus()
            host.onRestored()
        }
    }
    return this
        .onSizeChanged { size = it }
        .bringIntoViewRequester(bring)
        .focusRequester(requester)
        .onFocusChanged {
            if (it.isFocused) scope.launch {
                val m = 72f
                bring.bringIntoView(Rect(0f, -m, size.width.toFloat(), size.height + m))
            }
        }
}

// Строка-переход на вложенный экран: целиком фокусируемая, со статусом и стрелкой.
// scale = 1f — иначе подсветка при фокусе выпирает за скруглённую рамку карточки (реальный скриншот с TV).
@OptIn(ExperimentalTvMaterial3Api::class) @Composable private fun NavRow(label: String, status: String, arrow: Boolean = true, onFocusLost: () -> Unit = {}, leaves: Boolean = true, onClick: () -> Unit) {
    val host = LocalRowFocus.current
    val requester = remember { FocusRequester() }
    var wasFocused by remember { mutableStateOf(false) }
    Surface(
        onClick = { if (leaves) host.onClicked(label); onClick() },
        shape = ClickableSurfaceDefaults.shape(ZenithShapeSmall),
        colors = rowColors(),
        border = focusRing(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .settingsRowFocus(label, requester)
            .onFocusChanged { if (wasFocused && !it.isFocused) onFocusLost(); wasFocused = it.isFocused }
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = ZenithDimens.paddingSM, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, color = ZenithOnSurface, maxLines = 2)
                Text(status, color = ZenithOnSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            }
            if (arrow) Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = ZenithOnSurfaceVariant)
        }
    }
}

// Строка-переключатель. OK или Вправо — следующее значение; Влево/Назад — к списку категорий.
// Фокусируемая область — вся строка, высота достаточна для уверенного D-pad.
/**
 * Параметр со всеми вариантами в ряд (как чипы на смартфоне): стрелками выбираешь вариант, OK — применить.
 * [dots] — цветные точки перед названиями (для акцентного цвета).
 */
@OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun OptionRow(label: String, options: List<String>, selected: Int, dots: List<Color>? = null, onSelect: (Int) -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Column(Modifier.fillMaxWidth().padding(horizontal = ZenithDimens.paddingSM, vertical = 10.dp)) {
        Text(label, color = ZenithOnSurface, modifier = Modifier.padding(bottom = 8.dp))
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            options.forEachIndexed { i, title ->
                val requester = remember { FocusRequester() }
                val isSel = i == selected
                Surface(
                    onClick = { onSelect(i) },
                    shape = ClickableSurfaceDefaults.shape(androidx.compose.foundation.shape.RoundedCornerShape(50)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (isSel) accent.copy(alpha = 0.28f) else ZenithOnSurface.copy(alpha = 0.08f),
                        contentColor = ZenithOnSurface,
                        focusedContainerColor = accent.copy(alpha = if (isSel) 0.45f else 0.25f),
                        focusedContentColor = ZenithOnSurface,
                        pressedContainerColor = accent.copy(alpha = 0.5f),
                        pressedContentColor = ZenithOnSurface
                    ),
                    border = ClickableSurfaceDefaults.border(
                        border = if (isSel) Border(BorderStroke(1.5.dp, accent)) else Border.None,
                        focusedBorder = Border(BorderStroke(2.dp, focusRingColor()))
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                    modifier = Modifier.settingsRowFocus("$label#$i", requester)
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        dots?.getOrNull(i)?.let {
                            Box(Modifier.size(14.dp).clip(androidx.compose.foundation.shape.CircleShape).background(it))
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(title, maxLines = 1, color = ZenithOnSurface)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class) @Composable private fun CycleSetting(label: String, value: String, onClick: () -> Unit) {
    val requester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(ZenithShapeSmall),
        colors = rowColors(),
        border = focusRing(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .settingsRowFocus(label, requester)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight) { onClick(); true } else false
            }
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = ZenithDimens.paddingSM, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = ZenithOnSurface, modifier = Modifier.weight(1f), maxLines = 2)
            Spacer(Modifier.width(ZenithDimens.paddingSM))
            Text(value, color = MaterialTheme.colorScheme.primary, maxLines = 1)
            if (focused) Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        }
    }
}
