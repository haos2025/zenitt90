package com.platinum.ott.presentation.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import com.platinum.ott.ui.theme.FocusStyle
import com.platinum.ott.ui.theme.LocalAppearance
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
    focusedBorder = Border(BorderStroke(width, focusRingColor()), shape = shape)
)

/**
 * Цвет рамки фокуса по настройке «Рамка фокуса» (Внешний вид): белая — для варианта А, акцентный цвет — для Б и В.
 * Единая точка для всех экранов ТВ: стиль меняется в одном месте.
 */
@Composable
fun focusRingColor(): Color =
    if (LocalAppearance.current.focusStyle == FocusStyle.WHITE) Color.White
    else androidx.compose.material3.MaterialTheme.colorScheme.primary

/**
 * Мягкий внешний обод вокруг карточки в фокусе — только для варианта В. Рисуется за элементом, наружу от его границы;
 * ставить в цепочку модификаторов ДО clip/background, иначе обод обрежется. В остальных вариантах ничего не делает.
 */
fun Modifier.focusHalo(focused: Boolean, shape: Shape): Modifier = composed {
    if (!focused || LocalAppearance.current.focusStyle != FocusStyle.GLOW) this
    else {
        val color = androidx.compose.material3.MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
        this.drawBehind {
            val w = 2.5.dp.toPx()
            translate(-w, -w) {
                drawOutline(
                    shape.createOutline(Size(size.width + 2 * w, size.height + 2 * w), layoutDirection, this),
                    color = color, style = Stroke(width = 2 * w)
                )
            }
        }
    }
}

/**
 * Лёгкое увеличение при фокусе для отдельно стоящих кнопок (с отступами вокруг). Для строк впритык к краю
 * скруглённой карточки масштаб не используем (подсветка вылезала бы за рамку) — там достаточно рамки.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
fun zenithFocusScale(focusedScale: Float = 1.04f) = ClickableSurfaceDefaults.scale(focusedScale = focusedScale)
