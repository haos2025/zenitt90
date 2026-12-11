package com.platinum.ott.presentation.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme

/**
 * Единая заметная рамка фокуса для ТВ: акцентная обводка поверх любой заливки.
 * Применяется к фокусируемым строкам/кнопкам плеера и списков каналов, чтобы с дивана сразу было видно, где фокус
 * (раньше в части мест фокус показывался только едва заметной светлой заливкой).
 *
 * Только добавляет обводку: цвета заливки и размеры элементов не меняются.
 * Использование: Surface(..., border = zenithFocusBorder(shape)).
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun zenithFocusBorder(shape: Shape, width: Dp = 2.dp) = ClickableSurfaceDefaults.border(
    focusedBorder = Border(BorderStroke(width, MaterialTheme.colorScheme.primary), shape = shape)
)

/**
 * Лёгкое увеличение при фокусе для отдельно стоящих кнопок (с отступами вокруг). Для строк впритык к краю
 * скруглённой карточки масштаб не используем (подсветка вылезала бы за рамку) — там достаточно рамки.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
fun zenithFocusScale(focusedScale: Float = 1.04f) = ClickableSurfaceDefaults.scale(focusedScale = focusedScale)
