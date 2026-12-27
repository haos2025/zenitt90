package com.platinum.ott.presentation.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.platinum.ott.core.KeyAction
import com.platinum.ott.core.KeyContext
import com.platinum.ott.core.KeyPress
import com.platinum.ott.core.LiveArrowMode
import com.platinum.ott.core.RemoteKey
import com.platinum.ott.core.RemoteKeyBindings
import com.platinum.ott.core.keyActionChoices
import com.platinum.ott.core.nextAfter
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.core.platform.safeRequestFocus
import com.platinum.ott.presentation.components.zenithFocusBorder
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant
import com.platinum.ott.ui.theme.ZenithShapeMedium
import com.platinum.ott.ui.theme.ZenithShapeSmall
import com.platinum.ott.ui.theme.ZenithSurfaceVariant

/**
 * ТВ: «Настройки → Воспроизведение → Назначение кнопок».
 * Для каждой кнопки пульта (Вверх/Вниз/Влево/Вправо/OK) — действие на короткое и долгое нажатие, отдельно для
 * прямого эфира и для фильмов/сериалов/архива. Вверх/Вниз — выбор строки, OK или Вправо — следующий вариант,
 * Влево — предыдущий. «По режиму» = прежнее поведение (режим «Стрелки в эфире» / перемотка в фильмах).
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RemoteKeysScreen(viewModel: SettingsViewModel = hiltViewModel()) {
    val ctxForLock = androidx.compose.ui.platform.LocalContext.current
    val specialHidden = remember { com.platinum.ott.data.repository.ParentalControl(ctxForLock).locked }
    val overlay by viewModel.playerOverlay.collectAsStateWithLifecycle()
    var ctx by remember { mutableStateOf(KeyContext.LIVE) }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { repeat(2) { androidx.compose.runtime.withFrameNanos { } }; firstFocus.safeRequestFocus() }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .width(760.dp)
                .verticalScroll(rememberScrollState())
                .padding(vertical = ZenithDimens.paddingXL)
        ) {
            Text("Назначение кнопок", style = MaterialTheme.typography.displaySmall, color = ZenithOnSurface)
            Text(
                "Вверх/Вниз — выбор строки · OK или Вправо — следующий вариант · Влево — предыдущий · Назад — выход. " +
                    "Если у кнопки есть долгое действие, короткое срабатывает при отпускании.",
                style = MaterialTheme.typography.bodyMedium, color = ZenithOnSurfaceVariant
            )
            Spacer(Modifier.height(ZenithDimens.paddingS))

            // Где настраиваем: эфир или фильмы/сериалы/архив.
            Row(horizontalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS)) {
                KeyContext.values().forEachIndexed { i, c ->
                    ContextChip(c.title, selected = ctx == c, modifier = if (i == 0) Modifier.focusRequester(firstFocus) else Modifier) { ctx = c }
                }
            }
            Spacer(Modifier.height(ZenithDimens.paddingXS))

            if (ctx == KeyContext.LIVE) {
                val modes = LiveArrowMode.values().toList()
                Card {
                    BindingRow("Набор стрелок в эфире (для «По режиму»)", overlay.liveArrowMode.title,
                        onNext = { viewModel.setLiveArrowMode(modes.nextAfter(overlay.liveArrowMode)) },
                        onPrev = { viewModel.setLiveArrowMode(modes[(modes.indexOf(overlay.liveArrowMode) - 1 + modes.size) % modes.size]) })
                }
            }

            RemoteKey.values().forEach { key ->
                Card {
                    Text(key.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = ZenithDimens.paddingSM, vertical = 6.dp))
                    KeyPress.values().forEach { press ->
                        val current = overlay.keyBindings.get(key, ctx, press)
                        // «В «Особые»» не предлагаем, пока категория скрыта (блокировка включена); уже назначенное не теряем.
                        val choices = keyActionChoices(ctx, press).filter { it != KeyAction.SPECIAL || !specialHidden || it == current }
                        val value = if (current == KeyAction.DEFAULT)
                            "По режиму: " + RemoteKeyBindings.legacyAction(key, ctx, overlay.liveArrowMode).title
                        else current.title
                        BindingRow(
                            label = press.title,
                            value = value,
                            onNext = { viewModel.setRemoteKeyBinding(key, ctx, press, choices.nextAfter(current)) },
                            onPrev = {
                                val i = choices.indexOf(current)
                                viewModel.setRemoteKeyBinding(key, ctx, press, choices[(i - 1 + choices.size) % choices.size])
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(ZenithDimens.paddingS))
            ContextChip("Сбросить все назначения", selected = false, modifier = Modifier) { viewModel.resetRemoteKeyBindings() }
            Spacer(Modifier.height(ZenithDimens.paddingXL))
        }
    }
}

@Composable
private fun Card(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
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

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ContextChip(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(ZenithShapeSmall),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) accent.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.08f),
            contentColor = ZenithOnSurface,
            focusedContainerColor = accent.copy(alpha = 0.40f),
            focusedContentColor = ZenithOnSurface,
            pressedContainerColor = accent.copy(alpha = 0.50f),
            pressedContentColor = ZenithOnSurface
        ),
        border = zenithFocusBorder(ZenithShapeSmall),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        modifier = modifier
    ) {
        Text(label, color = ZenithOnSurface, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp), maxLines = 1)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun BindingRow(label: String, value: String, onNext: () -> Unit, onPrev: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onNext,
        shape = ClickableSurfaceDefaults.shape(ZenithShapeSmall),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = ZenithOnSurface,
            focusedContainerColor = accent.copy(alpha = 0.22f),
            focusedContentColor = ZenithOnSurface,
            pressedContainerColor = accent.copy(alpha = 0.35f),
            pressedContentColor = ZenithOnSurface
        ),
        border = zenithFocusBorder(ZenithShapeSmall),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) false
                else when (e.key) {
                    Key.DirectionRight -> { onNext(); true }
                    Key.DirectionLeft -> { onPrev(); true }
                    else -> false
                }
            }
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = ZenithDimens.paddingSM, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = ZenithOnSurface, modifier = Modifier.weight(0.45f), maxLines = 2)
            Text(value, color = accent, modifier = Modifier.weight(0.55f), maxLines = 2)
        }
    }
}
