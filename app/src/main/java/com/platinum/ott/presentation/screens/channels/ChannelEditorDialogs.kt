package com.platinum.ott.presentation.screens.channels

import com.platinum.ott.presentation.components.focusRingColor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.OpenWith
import com.platinum.ott.ui.theme.titleFor
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Source
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.core.platform.safeRequestFocus
import com.platinum.ott.core.platform.swallowOpeningKeyRelease
import com.platinum.ott.data.repository.ChannelNameMatcher
import com.platinum.ott.data.repository.ChannelUiItem
import com.platinum.ott.ui.theme.ZenithError
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant
import com.platinum.ott.ui.theme.ZenithShapeLarge
import com.platinum.ott.ui.theme.ZenithShapeMedium
import com.platinum.ott.ui.theme.ZenithSurface

/**
 * Окна ТВ-экрана «Каналы» (меню действий, редактор канала и категории, выбор категории, поиск похожего канала,
 * ввод текста). Все собраны на одной основе [TvModal]: крупный текст, толстая рамка у фокуса, ячейки лежат
 * в сетке с адаптивной шириной (GridCells.Adaptive) — на узком окне одна колонка, на широком несколько.
 */

// ---------------------------------------------------------------------------------------------
// Основа
// ---------------------------------------------------------------------------------------------

/**
 * Прозрачность фона окон-редакторов. В панели каналов поверх плеера её задаёт тот же параметр
 * «Прозрачность панели каналов», что и у самого списка; вне панели — 1 (непрозрачно, как раньше).
 */
internal val LocalPanelSurfaceAlpha = compositionLocalOf { 1f }

/**
 * Модальное окно для пульта. [content] наполняет сетку; ему передаётся [FocusRequester] «первого»
 * элемента — вешайте его на ячейку, где должен оказаться фокус при открытии.
 */
@Composable
internal fun TvModal(
    title: String,
    subtitle: String? = null,
    onDismiss: () -> Unit,
    minCell: Dp = 220.dp,
    maxWidth: Dp = 780.dp,
    maxHeight: Dp = 480.dp,
    header: (@Composable () -> Unit)? = null,
    content: LazyGridScope.(first: FocusRequester) -> Unit
) {
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .swallowOpeningKeyRelease()
                // Порядок важен: widthIn должен стоять ДО fillMaxWidth, иначе ширина всегда берётся от экрана,
                // а maxWidth не действует.
                .widthIn(max = maxWidth)
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .clip(ZenithShapeLarge)
                .background(ZenithSurface.copy(alpha = LocalPanelSurfaceAlpha.current))
                .border(1.dp, ZenithOnSurface.copy(alpha = 0.12f), ZenithShapeLarge)
                .padding(ZenithDimens.paddingL)
        ) {
            if (header != null) {
                header()
            } else {
                Text(title, style = MaterialTheme.typography.headlineSmall, color = ZenithOnSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = ZenithOnSurfaceVariant)
                }
            }
            Spacer(Modifier.height(ZenithDimens.paddingM))
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minCell),
                modifier = Modifier.weight(1f, fill = false),
                horizontalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS),
                verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS)
            ) { content(first) }
        }
    }
    LaunchedEffect(Unit) {
        // Окно создаёт содержимое не мгновенно: ждём пару кадров, потом ставим фокус.
        repeat(2) { withFrameNanos { } }
        first.safeRequestFocus()
    }
}

/** Крупная кнопка-ячейка: иконка, подпись, необязательная подсказка; [selected] — отметка «выбрано». */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun TvActionCell(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    hint: String? = null,
    selected: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
    /** Компактная ячейка для плотных окон (редактор канала): ниже, мельче шрифт, подсказка в одну строку. */
    compact: Boolean = false
) {
    val accent = if (danger) ZenithError else MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f),
        shape = ClickableSurfaceDefaults.shape(ZenithShapeMedium),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) accent.copy(alpha = 0.16f) else ZenithOnSurface.copy(alpha = 0.08f),
            contentColor = ZenithOnSurface,
            focusedContainerColor = accent.copy(alpha = 0.30f),
            focusedContentColor = ZenithOnSurface,
            pressedContainerColor = accent.copy(alpha = 0.42f),
            pressedContentColor = ZenithOnSurface
        ),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, focusRingColor()))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = if (compact) 46.dp else 56.dp).padding(horizontal = if (compact) 12.dp else 14.dp, vertical = if (compact) 6.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = if (danger) accent else ZenithOnSurface, modifier = Modifier.size(if (compact) 22.dp else 26.dp))
                Spacer(Modifier.width(if (compact) 10.dp else 12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = if (compact) 16.sp else 18.sp, color = ZenithOnSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!hint.isNullOrBlank()) {
                    Text(hint, fontSize = if (compact) 12.sp else 13.sp, color = ZenithOnSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (selected) {
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Default.Check, contentDescription = "Выбрано", tint = accent, modifier = Modifier.size(22.dp))
            }
        }
    }
}

/** Заголовок раздела внутри сетки окна — на всю ширину. */
@OptIn(ExperimentalTvMaterial3Api::class)
internal fun LazyGridScope.sectionTitle(text: String) {
    item(span = { GridItemSpan(maxLineSpan) }) {
        Text(
            text.uppercase(),
            fontSize = 12.sp,
            letterSpacing = 1.5.sp,
            fontWeight = FontWeight.Bold,
            color = ZenithOnSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Меню действий («Меню» в шапке экрана)
// ---------------------------------------------------------------------------------------------

/** Одно окно вместо россыпи кнопок в шапке: проверка, программа, правка, источники, блокировка 18+. Вид карточек — в «Настройках» и кнопкой в шапке. */
@Composable
internal fun ChannelsMenuDialog(
    editMode: Boolean,
    isChecking: Boolean,
    epgBusy: Boolean,
    onCheckAll: () -> Unit,
    onRefreshEpg: () -> Unit,
    onToggleEdit: () -> Unit,
    onOpenSources: () -> Unit,
    onDismiss: () -> Unit,
    parentalLocked: Boolean = true,
    onParental: () -> Unit = {},
    // В боковой панели плеера переход в «Источники» недоступен (он уводит с экрана воспроизведения).
    showSources: Boolean = true
) {
    TvModal(title = "Меню каналов", onDismiss = onDismiss, minCell = 320.dp, maxWidth = 440.dp, maxHeight = 520.dp) { first ->
        sectionTitle("Действия")
        item {
            TvActionCell(
                if (isChecking) "Проверка источников…" else "Проверить все источники",
                onClick = { onCheckAll(); onDismiss() },
                modifier = Modifier.focusRequester(first),
                compact = true,
                icon = Icons.Default.Refresh,
                hint = "Какие каналы сейчас отвечают",
                enabled = !isChecking
            )
        }
        item {
            TvActionCell(
                if (epgBusy) "Программа загружается…" else "Обновить программу",
                onClick = { onRefreshEpg(); onDismiss() },
                compact = true,
                icon = Icons.Default.Schedule,
                hint = "Телепрограмма для всех каналов",
                enabled = !epgBusy
            )
        }
        item {
            TvActionCell(
                if (editMode) "Закончить правку" else "Править каналы",
                onClick = { onToggleEdit(); onDismiss() },
                compact = true,
                icon = Icons.Default.Edit,
                hint = if (editMode) "Скрытые каналы снова спрячутся" else "Показать скрытые каналы и категории",
                selected = editMode
            )
        }
        if (showSources) item {
            TvActionCell(
                "Источники",
                onClick = { onOpenSources(); onDismiss() },
                compact = true,
                icon = Icons.Default.Source,
                hint = "Плейлисты и панели"
            )
        }
        item {
            TvActionCell(
                if (parentalLocked) "Блокировка 18+ и «Особых»: включена" else "Блокировка 18+ и «Особых»: выключена",
                onClick = { onParental(); onDismiss() },
                compact = true,
                icon = Icons.Default.Lock,
                hint = if (parentalLocked) "Нажмите, чтобы выключить и показать каналы" else "Нажмите, чтобы включить и спрятать каналы",
                selected = parentalLocked
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            TvActionCell("Закрыть", onClick = onDismiss, icon = Icons.Default.Close, compact = true)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Редактор канала (долгое OK на канале)
// ---------------------------------------------------------------------------------------------

private fun healthText(status: String) = when (status) {
    "alive" -> "работает"
    "dead" -> "не отвечает"
    else -> "не проверялся"
}

/**
 * Редактор канала (долгое OK на канале), макет 27.12: компактное окно по центру (470 dp) в два уровня.
 * Уровень 1 — шапка (логотип, название, номер, категория; вторым рядом источники, состояние, регион) и шесть
 * главных действий + «Ещё…». Уровень 2 «Ещё» — положение, каталог, список и внизу «Удалить канал» и «Назад».
 * «Назад» на пульте на втором уровне возвращает на первый, на первом — закрывает окно.
 * Перемещение: «Переместить стрелками» закрывает окно и включает видимый режим захвата в списке (стрелки — двигать,
 * OK — оставить, «Назад» — отмена). [position]/[total] — место канала в списке, который сейчас на экране (0 — не найден).
 */
@Composable
internal fun ChannelEditorDialog(
    channel: ChannelUiItem,
    position: Int,
    total: Int,
    isFavorite: Boolean,
    isChecking: Boolean,
    onToggleFavorite: () -> Unit,
    onToggleHidden: () -> Unit,
    onRename: () -> Unit,
    onCheck: () -> Unit,
    isSpecial: Boolean = false,
    onToggleSpecial: () -> Unit = {},
    onTop: () -> Unit,
    onBottom: () -> Unit,
    onGrab: () -> Unit,
    onToPosition: () -> Unit,
    onSetNumber: () -> Unit,
    onCategory: () -> Unit,
    onSimilar: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    /** null — пункта «Править каналы» нет (в окне «Каналы» он в меню); true/false — текущее состояние правки (панель плеера). */
    editMode: Boolean? = null,
    onToggleEditMode: () -> Unit = {}
) {
    val canUp = position > 1
    val canDown = position in 1 until total
    val two: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    var more by remember { mutableStateOf(false) }
    val level = remember { FocusRequester() }
    // Фокус на первую ячейку при открытии и при смене уровня.
    LaunchedEffect(more) {
        repeat(3) { withFrameNanos { } }
        level.safeRequestFocus()
    }
    val category = channel.category?.trim()?.ifBlank { null } ?: "Без категории"
    TvModal(
        title = channel.canonicalName,
        onDismiss = { if (more) more = false else onDismiss() },
        minCell = 200.dp,
        maxWidth = 470.dp,
        maxHeight = 540.dp,
        header = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(width = if (more) 64.dp else 84.dp, height = if (more) 40.dp else 54.dp)
                        .clip(ZenithShapeMedium).background(Color.White.copy(alpha = 0.10f)),
                    Alignment.Center
                ) {
                    if (channel.logo != null) {
                        com.platinum.ott.presentation.components.ChannelLogoImage(
                            model = channel.logo, name = channel.canonicalName, contentScale = ContentScale.Fit,
                            modifier = Modifier.size(width = if (more) 52.dp else 70.dp, height = if (more) 30.dp else 42.dp)
                        )
                    } else {
                        Text(channel.canonicalName.take(2).uppercase(), color = ZenithOnSurface.copy(alpha = 0.7f), style = MaterialTheme.typography.titleMedium)
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(channel.canonicalName, style = MaterialTheme.typography.titleLarge, color = ZenithOnSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (more) "Ещё" else "№ ${channel.channelNumber} · $category" + (if (position > 0) " · $position из $total" else ""),
                        fontSize = 13.sp, color = ZenithOnSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (!more) {
                Spacer(Modifier.height(6.dp))
                // Второй ряд шапки: источники, состояние, регион.
                val region = channel.regionHint?.takeIf { it.isNotBlank() }
                Text(
                    "Источников: ${channel.streamCount} · Состояние: ${healthText(channel.healthStatus)}" + (region?.let { " · Регион: $it" } ?: ""),
                    fontSize = 13.sp, color = ZenithOnSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
        }
    ) { _ ->
        if (!more) {
            item {
                TvActionCell(
                    if (isFavorite) "Убрать из избранного" else "В избранное",
                    onClick = onToggleFavorite, modifier = Modifier.focusRequester(level), compact = true,
                    icon = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, selected = isFavorite
                )
            }
            item {
                TvActionCell(
                    if (isSpecial) "Убрать из «Особых»" else "В «Особые»",
                    onClick = onToggleSpecial, compact = true, icon = Icons.Default.Star, selected = isSpecial
                )
            }
            item {
                TvActionCell(
                    if (channel.isHidden) "Показывать канал" else "Скрыть канал",
                    onClick = onToggleHidden, compact = true,
                    icon = if (channel.isHidden) Icons.Default.Visibility else Icons.Default.VisibilityOff
                )
            }
            item {
                TvActionCell(
                    if (isChecking) "Проверка…" else "Проверить сейчас",
                    onClick = onCheck, compact = true, icon = Icons.Default.Refresh, enabled = !isChecking
                )
            }
            item {
                TvActionCell(
                    "Переместить стрелками", onClick = onGrab, compact = true, icon = Icons.Default.OpenWith,
                    hint = "окно закроется, OK — оставить", enabled = total > 1
                )
            }
            item { TvActionCell("Название и регион", onClick = onRename, compact = true, icon = Icons.Default.Edit) }
            item(span = two) {
                TvActionCell(
                    "Ещё: позиция, категория, объединить, удалить", onClick = { more = true }, compact = true,
                    icon = Icons.Default.MoreHoriz
                )
            }
        } else {
            sectionTitle("Положение")
            item { TvActionCell("В начало списка", onClick = onTop, modifier = Modifier.focusRequester(level), compact = true, icon = Icons.Default.VerticalAlignTop, enabled = canUp) }
            item { TvActionCell("В конец списка", onClick = onBottom, compact = true, icon = Icons.Default.VerticalAlignBottom, enabled = canDown) }
            item {
                TvActionCell(
                    "На позицию…", onClick = onToPosition, compact = true, icon = Icons.Default.SwapVert, enabled = total > 1,
                    hint = if (position > 0) "сейчас $position из $total" else null
                )
            }
            item { TvActionCell("Номер канала…", onClick = onSetNumber, compact = true, icon = Icons.Default.SwapVert, hint = "сейчас ${channel.channelNumber}") }

            sectionTitle("Каталог")
            item { TvActionCell("Другая категория…", onClick = onCategory, compact = true, icon = Icons.Default.CreateNewFolder) }
            item {
                TvActionCell(
                    "Объединить с похожим…", onClick = onSimilar, compact = true, icon = Icons.Default.MergeType,
                    hint = "то же, другое написание"
                )
            }

            if (editMode != null) {
                sectionTitle("Список")
                item(span = two) {
                    TvActionCell(
                        if (editMode) "Закончить правку" else "Править каналы",
                        onClick = onToggleEditMode, compact = true, icon = Icons.Default.Edit, selected = editMode,
                        hint = if (editMode) "Скрытые каналы снова спрячутся" else "Показать скрытые; OK на канале открывает это окно"
                    )
                }
            }

            item(span = two) { Spacer(Modifier.height(2.dp)) }
            item { TvActionCell("Удалить канал", onClick = onDelete, compact = true, icon = Icons.Default.Delete, danger = true) }
            item { TvActionCell("Назад", onClick = { more = false }, compact = true, icon = Icons.Default.ArrowBack) }
        }
    }
}

/** Строка «подпись — значение» в карточке канала. */
@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
        Text(label, fontSize = 13.sp, color = ZenithOnSurfaceVariant, modifier = Modifier.width(100.dp))
        Text(value, fontSize = 14.sp, color = ZenithOnSurface, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

/**
 * Окно из двух частей: слева [info] (без фокуса), справа сетка кнопок в две колонки. Фокус при открытии — на
 * ячейке с `focusRequester(first)`. Высота ограничена под экран ТВ (540 dp), длинное содержимое прокручивается.
 */
@Composable
internal fun TvSplitModal(
    onDismiss: () -> Unit,
    info: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
    content: LazyGridScope.(first: FocusRequester) -> Unit
) {
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Row(
            Modifier
                .swallowOpeningKeyRelease()
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .heightIn(max = 500.dp)
                .clip(ZenithShapeLarge)
                .background(ZenithSurface.copy(alpha = LocalPanelSurfaceAlpha.current))
                .border(1.dp, ZenithOnSurface.copy(alpha = 0.12f), ZenithShapeLarge)
        ) {
            Column(
                Modifier
                    .width(230.dp)
                    .fillMaxHeight()
                    .background(ZenithOnSurface.copy(alpha = 0.05f))
                    .padding(ZenithDimens.paddingM)
            ) { info() }
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(ZenithDimens.paddingM),
                horizontalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS),
                verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS)
            ) { content(first) }
        }
    }
    LaunchedEffect(Unit) {
        repeat(2) { withFrameNanos { } }
        first.safeRequestFocus()
    }
}

// ---------------------------------------------------------------------------------------------
// Редактор категории (долгое OK на категории)
// ---------------------------------------------------------------------------------------------

@Composable
internal fun CategoryEditorDialog(
    name: String,
    channelCount: Int,
    isHidden: Boolean,
    position: Int,
    total: Int,
    onToggleHidden: () -> Unit,
    onRename: () -> Unit,
    onGrab: () -> Unit,
    onTop: () -> Unit,
    onBottom: () -> Unit,
    onDismiss: () -> Unit
) {
    val canUp = position > 1
    val canDown = position in 1 until total
    val accent = MaterialTheme.colorScheme.primary
    TvModal(
        title = name,
        onDismiss = onDismiss,
        minCell = 200.dp,
        maxWidth = 480.dp,
        header = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(56.dp).clip(ZenithShapeMedium).background(accent.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        name.trim().take(1).uppercase().ifEmpty { "?" },
                        style = MaterialTheme.typography.headlineSmall,
                        color = accent
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.headlineSmall, color = ZenithOnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Каналов: $channelCount" + (if (position > 0) " · место $position из $total" else "") + (if (isHidden) " · скрыта" else ""),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ZenithOnSurfaceVariant
                    )
                }
            }
        }
    ) { first ->
        sectionTitle("Категория")
        item {
            TvActionCell(
                if (isHidden) "Показать категорию" else "Скрыть категорию",
                onClick = onToggleHidden,
                modifier = Modifier.focusRequester(first),
                icon = if (isHidden) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                hint = if (isHidden) "Каналы в ней снова видны" else "Скрыты и все будущие каналы в ней"
            )
        }
        item { TvActionCell("Переименовать…", onClick = onRename, icon = Icons.Default.Edit, hint = "Если имя уже есть — категории сольются") }
        sectionTitle("Порядок категорий")
        item(span = { GridItemSpan(maxLineSpan) }) {
            TvActionCell(
                "Переместить стрелками",
                onClick = onGrab,
                icon = Icons.Default.SwapVert,
                hint = "Окно закроется: ↑↓ — двигать, OK — оставить, «Назад» — отмена",
                enabled = total > 1
            )
        }
        item { TvActionCell("В начало", onClick = onTop, icon = Icons.Default.VerticalAlignTop, enabled = canUp) }
        item { TvActionCell("В конец", onClick = onBottom, icon = Icons.Default.VerticalAlignBottom, enabled = canDown) }
        item(span = { GridItemSpan(maxLineSpan) }) { TvActionCell("Готово", onClick = onDismiss, icon = Icons.Default.Check) }
    }
}

// ---------------------------------------------------------------------------------------------
// Выбор категории
// ---------------------------------------------------------------------------------------------

/** [categories] — существующие имена; [current] — категория канала сейчас; null в [onPick] — «Без категории». */
@Composable
internal fun CategoryPickerDialog(
    channelName: String,
    categories: List<String>,
    current: String,
    noCategoryName: String,
    onPick: (String?) -> Unit,
    onNew: () -> Unit,
    onDismiss: () -> Unit
) {
    TvModal(title = "Категория канала", subtitle = "«$channelName» — выберите, куда перенести", onDismiss = onDismiss, minCell = 220.dp, maxWidth = 520.dp) { first ->
        item(span = { GridItemSpan(maxLineSpan) }) {
            TvActionCell("Новая категория…", onClick = onNew, modifier = Modifier.focusRequester(first), icon = Icons.Default.CreateNewFolder)
        }
        categories.forEach { cat ->
            item {
                TvActionCell(
                    cat,
                    onClick = { onPick(if (cat == noCategoryName) null else cat) },
                    selected = cat == current
                )
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { TvActionCell("Отмена", onClick = onDismiss, icon = Icons.Default.Close) }
    }
}

// ---------------------------------------------------------------------------------------------
// Ввод текста / числа
// ---------------------------------------------------------------------------------------------

/**
 * Ввод строки или числа. Поле — то же, что поиск на экране «Каналы»: клавиатура открывается по OK,
 * а не сама. При [numeric] остаются только цифры.
 */
@Composable
internal fun TvTextInputDialog(
    title: String,
    subtitle: String?,
    hint: String,
    initial: String,
    numeric: Boolean,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember { mutableStateOf(initial) }
    TvModal(title = title, subtitle = subtitle, onDismiss = onDismiss, minCell = 190.dp, maxWidth = 480.dp) { first ->
        item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().focusRequester(first).focusGroup()) {
                ChannelSearchField(
                    query = text,
                    onChange = { text = if (numeric) it.filter { c -> c.isDigit() } else it },
                    modifier = Modifier.fillMaxWidth(),
                    hint = hint
                )
            }
        }
        item { TvActionCell(confirmLabel, onClick = { onConfirm(text) }, icon = Icons.Default.Check, enabled = text.isNotBlank()) }
        item { TvActionCell("Отмена", onClick = onDismiss, icon = Icons.Default.Close) }
    }
}

// ---------------------------------------------------------------------------------------------
// Поиск похожего канала для объединения
// ---------------------------------------------------------------------------------------------

/**
 * Похожие по названию каналы: «СТС» находит «STS», «Первый канал» — «Pervyj Kanal», «Матч ТВ» — «Match TV».
 * Пока строка поиска пуста — каналы, похожие на выбранный, по убыванию похожести; с текстом — подходящие под него
 * (латиницей или кириллицей, всё равно). Выбор строки сразу объединяет: ссылки выбранного канала переходят
 * к тому, что выбрали, а сам он исчезает из списка.
 */
@Composable
internal fun SimilarChannelsDialog(
    source: ChannelUiItem,
    candidates: List<ChannelUiItem>,
    onSelect: (ChannelUiItem) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val ranked = remember(query, candidates, source.id) {
        val strict = ChannelNameMatcher.rank(source.canonicalName, candidates, { it.canonicalName }, query)
        // Ничего достаточно похожего — показываем хотя бы самые близкие, чтобы список не был пустым.
        if (strict.isEmpty() && query.isBlank()) {
            ChannelNameMatcher.rank(source.canonicalName, candidates, { it.canonicalName }, query, minScore = 0.3, limit = 15)
        } else strict
    }
    TvModal(
        title = "Объединить «${source.canonicalName}»",
        subtitle = "Выберите канал, к которому перейдут его ссылки. Выбранный здесь останется, «${source.canonicalName}» исчезнет.",
        onDismiss = onDismiss,
        minCell = 600.dp,
        maxWidth = 560.dp
    ) { first ->
        item(span = { GridItemSpan(maxLineSpan) }) {
            ChannelSearchField(
                query = query,
                onChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                hint = "Название — можно латиницей или кириллицей"
            )
        }
        if (ranked.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    if (query.isBlank()) "Похожих названий нет — введите часть названия выше" else "Ничего не найдено",
                    color = ZenithOnSurfaceVariant, modifier = Modifier.padding(vertical = ZenithDimens.paddingS)
                )
            }
        }
        ranked.forEachIndexed { index, scored ->
            item(key = scored.item.id) {
                val ch = scored.item
                val label = when {
                    query.isNotBlank() -> null
                    scored.score >= 0.9 -> "очень похож"
                    scored.score >= 0.6 -> "похож"
                    else -> "возможно"
                }
                TvActionCell(
                    ch.canonicalName,
                    onClick = { onSelect(ch) },
                    modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                    icon = Icons.Default.MergeType,
                    hint = listOfNotNull(
                        ch.category?.trim()?.ifBlank { null },
                        label,
                        "№${ch.channelNumber}"
                    ).joinToString(" · ")
                )
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            TvActionCell(
                "Отмена", onClick = onDismiss, icon = Icons.Default.Close,
                modifier = if (ranked.isEmpty()) Modifier.focusRequester(first) else Modifier
            )
        }
    }
}
