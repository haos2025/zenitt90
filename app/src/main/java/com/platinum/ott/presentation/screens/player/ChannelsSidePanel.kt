package com.platinum.ott.presentation.screens.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.platinum.ott.core.InterfacePreferences
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.presentation.screens.channels.ChannelsBrowseScreen
import com.platinum.ott.presentation.screens.channels.LocalPanelSurfaceAlpha
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithShapeLarge
import com.platinum.ott.ui.theme.ZenithSurface

/** Ширина панели «Каналы» (≈ 44 % логического экрана ТВ 960 dp; решение: 420 dp). */
private val PANEL_WIDTH = 420.dp

/**
 * Боковая панель «Каналы» поверх видео (замена прежнего центрального окна ChannelsModal).
 *
 * ПРАВИЛО: возможности списка каналов в оверлее плеера и в окне «Каналы» ВСЕГДА одинаковы. Поэтому здесь нет
 * своей копии списка — панель встраивает тот же [ChannelsBrowseScreen] в режиме panelMode (узкая компоновка).
 * Отличается только раскладка, прозрачность подложки и то, где лежат управляющие кнопки:
 *  — верхней строки нет; прозрачность и сторона (слева/справа) — «Настройки → Воспроизведение»;
 *  — «Избранное» — чип в строке категорий;
 *  — «Править каналы» — долгое OK на канале (окно действий канала).
 *
 * Сторона и прозрачность читаются при открытии панели (меняются только в настройках, не во время просмотра).
 * Выбор канала → [onPick] с id канала; «Назад» обрабатывает PlayerScreen (закрывает панель).
 */
@Composable
fun ChannelsSidePanel(
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
    startCategory: String? = null,
    startSearch: Boolean = false,
    onOpenEpg: () -> Unit = {}
) {
    val context = LocalContext.current
    val prefs = remember { InterfacePreferences(context.applicationContext) }
    val left = remember { prefs.channelsPanelLeft }
    val alpha = remember { prefs.channelsPanelAlpha }
    val leftAction = remember { prefs.channelsPanelLeftAction }
    val rightAction = remember { prefs.channelsPanelRightAction }
    // «Править каналы» внутри панели — своё состояние (в окне «Каналы» оно живёт в хабе).
    var editMode by remember { mutableStateOf(false) }

    Box(modifier.fillMaxSize(), contentAlignment = if (left) Alignment.CenterStart else Alignment.CenterEnd) {
        Box(
            Modifier
                .padding(ZenithDimens.paddingM)
                .width(PANEL_WIDTH)
                .fillMaxHeight()
                .clip(ZenithShapeLarge)
                .background(ZenithSurface.copy(alpha = alpha))
                .border(1.dp, ZenithOnSurface.copy(alpha = 0.08f), ZenithShapeLarge)
        ) {
            // Окна редактора канала/категории, переименования и т.п. открываются поверх панели — берут ту же
            // прозрачность, что и сам список (одна настройка).
            CompositionLocalProvider(LocalPanelSurfaceAlpha provides alpha) {
                ChannelsBrowseScreen(
                    onBackPressed = {},
                    onPlayChannel = onPick,
                    editMode = editMode,
                    onEditModeChange = { editMode = it },
                    onAddSourceClick = {},
                    onOpenSources = {},
                    panelMode = true,
                    startCategory = startCategory,
                    startSearch = startSearch,
                    leftAction = leftAction,
                    rightAction = rightAction,
                    onOpenEpg = onOpenEpg
                )
            }
        }
    }
}
