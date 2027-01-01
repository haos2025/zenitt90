package com.platinum.ott.presentation.screens.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.BorderStyle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Opacity
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import com.platinum.ott.core.InterfacePreferences
import com.platinum.ott.core.SUBTITLE_SETTINGS
import com.platinum.ott.core.SubtitleStyle
import com.platinum.ott.core.SubtitleStyleStore
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.core.platform.safeRequestFocus
import com.platinum.ott.core.subtitles.AiSource
import com.platinum.ott.core.subtitles.AutoSubtitleState
import com.platinum.ott.domain.model.StreamVariant
import com.platinum.ott.presentation.components.zenithFocusBorder
import com.platinum.ott.ui.theme.*

// Редизайн (было: QualityMenuOverlay.kt → PlaybackMenuOverlay — плоская
// боковая панель без скруглений/рамки, вкладки — просто текст с заливкой,
// строки — сплошные плашки на всю ширину). Теперь: та же четырёхвкладочная
// структура (Качество/Аудио/Субтитры/Скорость — на пульте без второй
// Menu-кнопки удобнее одна панель с разделами, чем разные горячие
// клавиши), но с закруглённой карточкой, отступом от края экрана (не
// впритык) и строками с чек-иконкой вместо текстового "✓".
//
// Аудит пульта (по запросу после правок в PlayerScreen.kt): панель
// открывается поверх уже отрисованного PlayerController — тот никуда не
// девается из композиции (он просто визуально перекрыт), поэтому без
// явного запроса фокуса Compose продолжал бы считать "в фокусе" ту
// иконку капсулы, с которой панель открыли. panelFocus/listFocus ниже
// переносят фокус внутрь панели сразу при появлении, независимо от того,
// что было в фокусе до открытия. Тот же приём в QrScanScreen.kt.
//
// Второй раунд (PROMPT_PLAYER_OVERLAY_REDESIGN.md): «Свой файл по ссылке» —
// равноправная строка списка субтитров; печатать URL пультом неудобно, поэтому
// клик вызывает QR-поток (onRequestExternalSubtitleFromPhone).
//
// Шаг 1 редизайна (решения 26.12, реестр «Zenith OTT: новое меню плеера»):
//  • панель постоянного размера — ширина 320 dp, высота 82% экрана; длинный список
//    прокручивается внутри, у нижнего края затухание;
//  • вкладки полным текстом: выбранная раскрывается названием, остальные — значки;
//    форма вкладок и чипов — прямоугольник со скруглением 12 dp (ZenithShapeMedium);
//  • две раскладки (выбор в «Настройки → Плеер»): «Два плавающих блока» (по умолчанию:
//    вкладки отдельной карточкой, содержимое отдельной) и «Пилюля раскрывается»
//    (одна карточка, выбранная вкладка — пилюля со словом);
//  • «Качество»: у строк «лесенка сигнал» (SignalBars), источник — подписью;
//  • «Скорость»: шкала ступенями-рисками над строками выбора;
//  • «Субтитры»: строка «Создать субтитры» (только у фильмов/сериалов без готовых дорожек),
//    оформление — стеклянная лента из восьми иконок с одной строкой управления под ней;
//    пока лента в фокусе, затемнение экрана убирается — кадр открыт.
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PlaybackMenuOverlay(
    requestedTab: PlaybackMenuTab,
    // Эфир/архив: вкладка «Субтитры» нужна, только если у канала/передачи есть дорожки (как на телефоне).
    isLiveLike: Boolean = false,
    /** Скорость воспроизведения: у прямого эфира её нет (у фильмов и архива — есть). */
    speedAvailable: Boolean = true,
    onTabChange: (PlaybackMenuTab) -> Unit,
    variants: List<StreamVariant>,
    currentVariant: StreamVariant,
    // Реальное разрешение играющего видео (из плеера); null, пока размер неизвестен.
    currentResolution: String? = null,
    onSelectVariant: (StreamVariant) -> Unit,
    audioTracks: List<TrackOption>,
    onSelectAudio: (TrackOption) -> Unit,
    subtitleTracks: List<TrackOption>,
    subtitlesEnabled: Boolean,
    onSelectSubtitle: (TrackOption) -> Unit,
    onDisableSubtitles: () -> Unit,
    onRequestExternalSubtitleFromPhone: () -> Unit,
    playbackSpeed: Float,
    onSelectSpeed: (Float) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    autoSubtitleState: AutoSubtitleState = AutoSubtitleState.Off,
    onCreateSubtitles: () -> Unit = {}
) {
    val speedOptions = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
    val context = LocalContext.current
    val subtitleStyle by rememberSubtitleStyle()
    // Раскладка окна — настройка приложения (читаем один раз при открытии панели).
    val pill = remember { InterfacePreferences(context.applicationContext).playerMenuPill }
    // Вариант 2 (решение владельца): фокус сразу на списке (на выбранной
    // строке), вкладки НЕ фокусируются — Влево/Вправо переключают вкладки,
    // Вверх/Вниз ходят по строкам, OK выбирает и закрывает меню.
    // Одна аудиодорожка — выбирать не из чего: вкладка «Аудио» скрыта.
    // Каналы/архив: вкладка «Субтитры» скрыта, если дорожек нет и субтитры выключены;
    // фильмы и сериалы: вкладка есть всегда (в ней можно создать субтитры).
    val showSubtitlesTab = !isLiveLike || subtitleTracks.isNotEmpty() || subtitlesEnabled
    val tabs = PlaybackMenuTab.values().toList().filter {
        (it != PlaybackMenuTab.AUDIO || audioTracks.isNotEmpty()) && (it != PlaybackMenuTab.SUBTITLES || showSubtitlesTab) &&
            (it != PlaybackMenuTab.SPEED || speedAvailable)
    }
    // Если запомненная вкладка исчезла (сменили канал на тот, где нет субтитров/аудио) — открываем «Качество».
    val tab = if (requestedTab in tabs) requestedTab else PlaybackMenuTab.QUALITY
    // Что выбрано сейчас на открытой вкладке (одна строка над списком).
    val summary = when (tab) {
        PlaybackMenuTab.QUALITY -> currentResolution ?: currentVariant.quality
        PlaybackMenuTab.AUDIO -> audioTracks.firstOrNull { it.isSelected }?.label.orEmpty()
        PlaybackMenuTab.SUBTITLES ->
            if (subtitlesEnabled) (subtitleTracks.firstOrNull { it.isSelected }?.label ?: "включены") else "выключены"
        PlaybackMenuTab.SPEED -> speedText(playbackSpeed)
    }
    val listFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    // Индекс строки, на которую ставим фокус при открытии вкладки.
    val focusIdx = when (tab) {
        PlaybackMenuTab.QUALITY -> variants.indexOfFirst { it.url == currentVariant.url }
        PlaybackMenuTab.AUDIO -> audioTracks.indexOfFirst { it.isSelected }
        PlaybackMenuTab.SPEED -> speedOptions.indexOf(playbackSpeed)
        PlaybackMenuTab.SUBTITLES -> 0
    }.coerceAtLeast(0)
    // На «Скорости» первой в списке идёт шкала-риски, строки сдвинуты на один пункт.
    val rowsOffset = if (tab == PlaybackMenuTab.SPEED) 1 else 0
    // Собственный фокус панели: если в списке нет ни одной строки с listFocus (одна аудиодорожка,
    // субтитры ещё не скомпонованы), фокус всё равно остаётся ВНУТРИ панели — иначе Влево/Вправо
    // уходят в плеер и вкладки не переключаются.
    val panelFocus = remember { FocusRequester() }
    var panelHasFocus by remember { mutableStateOf(false) }
    // Лента оформления субтитров: ribbonFocused — фокус на самой ленте (Влево/Вправо ходят по значкам,
    // а не переключают вкладки); editing — фокус где-то в блоке оформления (затемнение экрана убираем).
    var ribbonFocused by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val scrimAlpha by animateFloatAsState(if (editing) 0f else 0.45f, tween(150), label = "menuScrim")
    // Отпускание OK, начавшееся ДО открытия панели (нажатие, которое открыло меню), не должно
    // «нажимать» строку: tv-Surface кликает по KeyUp. Съедаем KeyUp, пока в панели не было KeyDown.
    val okDownInPanel = remember { booleanArrayOf(false) }
    LaunchedEffect(tab) {
        try { listState.scrollToItem(focusIdx + rowsOffset) } catch (_: Exception) {}
        // Несколько кадров: LazyColumn создаёт строки не мгновенно после смены вкладки.
        repeat(3) { androidx.compose.runtime.withFrameNanos { } }
        listFocus.safeRequestFocus()
        androidx.compose.runtime.withFrameNanos { }
        if (!panelHasFocus) panelFocus.safeRequestFocus()
    }
    val cardColor = ZenithSurface.copy(alpha = 0.96f)
    val primary = MaterialTheme.colorScheme.primary

    // Строка со вкладками и кнопкой закрытия.
    val tabsRow: @Composable () -> Unit = {
        MenuTabs(
            tabs = tabs, selected = tab,
            selectedShape = if (pill) ZenithShapePill else ZenithShapeMedium,
            onTabChange = onTabChange, onDismiss = onDismiss
        )
    }
    // Содержимое открытой вкладки: «Сейчас: …» + прокручиваемый список с затуханием снизу.
    val content: @Composable ColumnScope.() -> Unit = {
        if (summary.isNotBlank()) Text(
            "Сейчас: $summary", color = ZenithOnSurface.copy(0.5f), style = MaterialTheme.typography.bodySmall,
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = ZenithDimens.paddingM, vertical = 6.dp)
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState, modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(start = ZenithDimens.paddingSM, end = ZenithDimens.paddingSM, bottom = 24.dp)
            ) {
                when (tab) {
                    PlaybackMenuTab.QUALITY -> itemsIndexed(variants, key = { i, v -> "$i|${v.url}" }) { i, v ->
                        val selected = v.url == currentVariant.url
                        MenuRow(
                            v.quality, v.source, selected, focus = if (i == focusIdx) listFocus else null,
                            leading = {
                                val level = qualityLevel(v.quality)
                                if (level > 0) SignalBars(level, if (selected) primary else ZenithOnSurface.copy(alpha = 0.6f))
                            }
                        ) { onSelectVariant(v) }
                    }
                    PlaybackMenuTab.AUDIO -> {
                        if (audioTracks.isEmpty()) item { EmptyHint("Только одна дорожка") }
                        itemsIndexed(audioTracks) { i, t -> MenuRow(t.label, null, t.isSelected, focus = if (i == focusIdx) listFocus else null) { onSelectAudio(t) } }
                    }
                    PlaybackMenuTab.SUBTITLES -> {
                        item { MenuRow("Выключены", null, !subtitlesEnabled && autoSubtitleState == AutoSubtitleState.Off, focus = listFocus) { onDisableSubtitles() } }
                        // Фильмы и сериалы без готовых дорожек: найти готовые или распознать речь (раньше этой строки на ТВ не было).
                        if (!isLiveLike && subtitleTracks.isEmpty()) item {
                            MenuRow(
                                label = "Создать субтитры",
                                subLabel = autoSubtitleStatusLabel(autoSubtitleState) ?: "готовые или распознавание речи",
                                isSelected = autoSubtitleState != AutoSubtitleState.Off
                            ) { onCreateSubtitles() }
                        }
                        // Равноправный пункт списка, не поле ввода снизу. trailingIcon вместо
                        // чек-иконки: это действие (открыть QR), а не выбор текущего состояния.
                        item {
                            MenuRow(
                                label = "Свой файл по ссылке",
                                subLabel = "ссылкой с телефона",
                                isSelected = false,
                                trailingIcon = Icons.Default.PhoneAndroid
                            ) { onRequestExternalSubtitleFromPhone() }
                        }
                        items(subtitleTracks) { t -> MenuRow(t.label, null, subtitlesEnabled && t.isSelected) { onSelectSubtitle(t) } }
                        item { EmptyHint("Оформление субтитров") }
                        item {
                            Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                                StyledSubtitleText("Так будут выглядеть субтитры", subtitleStyle, 14f)
                            }
                        }
                        item {
                            SubtitleFineTune(
                                style = subtitleStyle,
                                onRibbonFocus = { ribbonFocused = it },
                                onEditing = { editing = it }
                            )
                        }
                        item { MenuRow("Сбросить оформление", null, false) { SubtitleStyleStore.reset(context) } }
                    }
                    PlaybackMenuTab.SPEED -> {
                        item { SpeedTicks(speedOptions, playbackSpeed, Modifier.padding(horizontal = ZenithDimens.paddingM, vertical = 6.dp)) }
                        itemsIndexed(speedOptions) { i, s ->
                            MenuRow(if (s == 1f) "Обычная" else "${s}x", null, s == playbackSpeed, focus = if (i == focusIdx) listFocus else null) { onSelectSpeed(s) }
                        }
                    }
                }
            }
            BottomFade(cardColor, modifier = Modifier.align(Alignment.BottomCenter))
        }
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = scrimAlpha)))

        Column(
            modifier = Modifier
                .padding(ZenithDimens.paddingL)
                .width(MenuPanelWidth)
                .fillMaxHeight(0.82f)
                .onPreviewKeyEvent { e ->
                    val isOk = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                    if (isOk) {
                        if (e.type == KeyEventType.KeyDown) { okDownInPanel[0] = true; return@onPreviewKeyEvent false }
                        if (e.type == KeyEventType.KeyUp) {
                            if (!okDownInPanel[0]) return@onPreviewKeyEvent true // «хвост» нажатия, открывшего меню
                            okDownInPanel[0] = false
                            return@onPreviewKeyEvent false
                        }
                    }
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val i = tabs.indexOf(tab)
                    when (e.key) {
                        // На ленте оформления Влево/Вправо ходят по значкам, вкладки не переключаем.
                        Key.DirectionLeft -> if (ribbonFocused) false else { onTabChange(tabs[(i - 1 + tabs.size) % tabs.size]); true }
                        Key.DirectionRight -> if (ribbonFocused) false else { onTabChange(tabs[(i + 1) % tabs.size]); true }
                        else -> false
                    }
                }
                .onFocusChanged { panelHasFocus = it.hasFocus }
                .focusRequester(panelFocus)
                .focusable(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (pill) {
                // «Пилюля раскрывается»: одна карточка — вкладки сверху, содержимое ниже.
                Column(Modifier.fillMaxSize().menuCard(cardColor, ZenithShapeLarge)) {
                    Box(Modifier.padding(horizontal = ZenithDimens.paddingSM, vertical = ZenithDimens.paddingSM)) { tabsRow() }
                    content()
                }
            } else {
                // «Два плавающих блока»: капсула вкладок отдельно, карточка содержимого отдельно.
                Box(Modifier.fillMaxWidth().menuCard(cardColor, ZenithShapeLarge).padding(ZenithDimens.paddingSM)) { tabsRow() }
                Column(Modifier.weight(1f).fillMaxWidth().menuCard(cardColor, ZenithShapeLarge).padding(top = ZenithDimens.paddingSM)) {
                    content()
                }
            }
        }
    }
}

/** Карточка панели: скругление, фон, тонкая рамка. */
private fun Modifier.menuCard(color: Color, shape: androidx.compose.ui.graphics.Shape): Modifier =
    this.clip(shape).background(color).border(1.dp, ZenithOnSurface.copy(alpha = 0.08f), shape)

private fun tabIcon(tab: PlaybackMenuTab): ImageVector = when (tab) {
    PlaybackMenuTab.QUALITY -> Icons.Default.HighQuality
    PlaybackMenuTab.AUDIO -> Icons.Default.Audiotrack
    PlaybackMenuTab.SUBTITLES -> Icons.Default.ClosedCaption
    PlaybackMenuTab.SPEED -> Icons.Default.Speed
}

private fun tabTitle(tab: PlaybackMenuTab): String = when (tab) {
    PlaybackMenuTab.QUALITY -> "Качество"
    PlaybackMenuTab.AUDIO -> "Аудио"
    PlaybackMenuTab.SUBTITLES -> "Субтитры"
    PlaybackMenuTab.SPEED -> "Скорость"
}

/** Ряд вкладок: выбранная раскрыта названием, остальные — значки; справа кнопка закрытия. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MenuTabs(
    tabs: List<PlaybackMenuTab>,
    selected: PlaybackMenuTab,
    selectedShape: androidx.compose.ui.graphics.Shape,
    onTabChange: (PlaybackMenuTab) -> Unit,
    onDismiss: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        // Вкладки не берут фокус: переключаются Влево/Вправо с любой строки списка.
        Row(Modifier.focusProperties { canFocus = false }, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            tabs.forEach { t -> MenuTabChip(tabIcon(t), tabTitle(t), t == selected, selectedShape) { onTabChange(t) } }
        }
        Surface(
            onClick = onDismiss,
            shape = ClickableSurfaceDefaults.shape(ZenithShapePill),
            colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = ZenithFocusContainerActive),
            border = zenithFocusBorder(ZenithShapePill),
            // Без увеличения при фокусе: узкая панель, подсветка не должна вылезать за скруглённый край.
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
        ) { Icon(Icons.Default.Close, "Закрыть", tint = ZenithOnSurface.copy(alpha = 0.7f), modifier = Modifier.padding(8.dp).size(18.dp)) }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MenuTabChip(
    icon: ImageVector, label: String, selected: Boolean,
    selectedShape: androidx.compose.ui.graphics.Shape, onClick: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val shape = if (selected) selectedShape else ZenithShapeMedium
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) primary.copy(alpha = 0.16f) else Color.Transparent,
            focusedContainerColor = if (selected) primary.copy(alpha = 0.16f) else ZenithFocusContainerActive
        ),
        border = zenithFocusBorder(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, label, tint = if (selected) primary else ZenithOnSurface.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
            if (selected) Text(label, style = MaterialTheme.typography.labelMedium, color = primary, maxLines = 1)
        }
    }
}

private val RIBBON_ICONS: List<ImageVector> = listOf(
    Icons.Default.FormatSize,           // Размер текста
    Icons.Default.Palette,              // Цвет текста
    Icons.Default.Opacity,              // Прозрачность текста
    Icons.Default.FormatColorFill,      // Цвет фона
    Icons.Default.Layers,               // Прозрачность фона
    Icons.Default.BorderStyle,          // Края текста
    Icons.Default.VerticalAlignBottom,  // Положение
    Icons.Default.Schedule              // Сдвиг по времени
)

/**
 * «Стеклянная лента»: восемь круглых значков (по одному на параметр оформления), выбранный голубой,
 * под лентой одна строка управления выбранным параметром — OK листает значение по кругу.
 * Фокус на значке выбирает параметр; OK на значке тоже листает значение.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SubtitleFineTune(
    style: SubtitleStyle,
    onRibbonFocus: (Boolean) -> Unit,
    onEditing: (Boolean) -> Unit
) {
    val context = LocalContext.current
    var sel by remember { mutableStateOf(0) }
    val index = sel.coerceIn(0, SUBTITLE_SETTINGS.lastIndex)
    // Блок уходит из композиции (прокрутили список) — не оставляем «фокус на ленте» навсегда.
    DisposableEffect(Unit) { onDispose { onRibbonFocus(false); onEditing(false) } }
    Column(Modifier.fillMaxWidth().onFocusChanged { onEditing(it.hasFocus) }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth()
                .clip(ZenithShapeLarge)
                .background(ZenithOnSurface.copy(alpha = 0.06f))
                .padding(horizontal = 6.dp, vertical = 6.dp)
                .onFocusChanged { onRibbonFocus(it.hasFocus) },
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
        ) {
            SUBTITLE_SETTINGS.forEachIndexed { i, setting ->
                RibbonIcon(RIBBON_ICONS.getOrElse(i) { Icons.Default.Tune }, setting.title, i == index, { sel = i }) {
                    SubtitleStyleStore.update(context, setting.next)
                }
            }
        }
        val current = SUBTITLE_SETTINGS[index]
        MenuRow(current.title, null, false, value = current.valueLabel(style)) {
            SubtitleStyleStore.update(context, current.next)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RibbonIcon(icon: ImageVector, description: String, selected: Boolean, onFocus: () -> Unit, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        modifier = Modifier.size(32.dp).onFocusChanged { if (it.hasFocus) onFocus() },
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) primary else Color.Transparent,
            focusedContainerColor = if (selected) primary else ZenithFocusContainerActive
        ),
        border = zenithFocusBorder(CircleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                icon, description, modifier = Modifier.size(16.dp),
                tint = if (selected) MaterialTheme.colorScheme.onPrimary else ZenithOnSurface.copy(alpha = 0.75f)
            )
        }
    }
}

// Та же логика, что и в PhonePlayerController.kt::autoSubtitleStatusLabel (общий файл не заводим —
// единственное пересечение двух раздельных UI-иерархий).
private fun autoSubtitleStatusLabel(state: AutoSubtitleState): String? = when (state) {
    AutoSubtitleState.Off -> null
    AutoSubtitleState.SearchingOpenSubtitles -> "Ищем готовые субтитры…"
    is AutoSubtitleState.UsingOpenSubtitles -> "OpenSubtitles (${state.language})"
    is AutoSubtitleState.GeneratingAi -> when (state.source) {
        AiSource.CLOUD -> "Распознаём (облако)…" + (state.detail?.let { " · $it" } ?: "")
    }
    is AutoSubtitleState.Error -> "Ошибка: ${state.message}"
}

@OptIn(ExperimentalTvMaterial3Api::class) @Composable
private fun EmptyHint(text: String) {
    Text(text, color = ZenithOnSurface.copy(0.4f), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(ZenithDimens.paddingM))
}

@OptIn(ExperimentalTvMaterial3Api::class) @Composable
private fun MenuRow(
    label: String,
    subLabel: String?,
    isSelected: Boolean,
    trailingIcon: ImageVector? = null,
    focus: FocusRequester? = null,
    leading: (@Composable () -> Unit)? = null,
    value: String? = null,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().let { if (focus != null) it.focusRequester(focus) else it },
        shape = ClickableSurfaceDefaults.shape(ZenithShapeMedium),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent,
            focusedContainerColor = ZenithFocusContainerActive
        ),
        border = zenithFocusBorder(ZenithShapeMedium),
        // Строка на всю ширину узкой (320dp) панели почти впритык к её скруглённой рамке — стандартный
        // «pop» tv-material3 Surface при фокусе вылезал бы за эту рамку (тот же фикс, что в SettingsScreen.kt).
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = ZenithDimens.paddingM, vertical = ZenithDimens.paddingSM),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            leading?.invoke()
            Column(Modifier.weight(1f)) {
                Text(label, color = if (isSelected) MaterialTheme.colorScheme.primary else ZenithOnSurface)
                subLabel?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = ZenithOnSurface.copy(alpha = 0.45f)) }
            }
            value?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium, maxLines = 1) }
            when {
                // Действие (например «Свой файл по ссылке» → QR), а не текущий выбор.
                trailingIcon != null -> Icon(trailingIcon, null, tint = ZenithOnSurface.copy(alpha = 0.5f), modifier = Modifier.size(18.dp))
                isSelected -> Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** Подпись реального разрешения играющего видео, например «1080p · 1920×1080»; null, если размер ещё неизвестен. */
fun resolutionLabel(size: androidx.media3.common.VideoSize): String? =
    if (size.width > 0 && size.height > 0) "${size.height}p · ${size.width}×${size.height}" else null
