package com.platinum.ott.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithShapeMedium
import com.platinum.ott.ui.theme.ZenithSurface

/**
 * Фокус как в «Источниках»: у кнопок, полей и флажков — белая рамка 3 dp без заливки,
 * у тумблеров — та же рамка с лёгкой подсветкой (fill = true), как у FocusSwitch.
 * На телефоне (без пульта) элемент в фокусе не бывает, и модификатор ничего не меняет.
 */
fun Modifier.tvFocus(shape: Shape = RoundedCornerShape(50), fill: Boolean = false): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    this
        .onFocusChanged { focused = it.hasFocus }
        .then(
            if (focused) Modifier
                .background(if (fill) Color.White.copy(alpha = 0.22f) else Color.Transparent, shape)
                .border(3.dp, Color.White, shape)
            else Modifier
        )
}

/** Мягкая светлая подсветка всей строки, пока фокус на чём-то внутри неё (как строка источника). */
fun Modifier.tvFocusRow(shape: Shape = ZenithShapeMedium): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    this
        .onFocusChanged { focused = it.hasFocus }
        .clip(shape)
        .background(if (focused) ZenithOnSurface.copy(alpha = 0.14f) else Color.Transparent)
        .border(if (focused) 2.dp else 0.dp, if (focused) ZenithOnSurface.copy(alpha = 0.7f) else Color.Transparent, shape)
}

/** Карточка с той же подсветкой строки. Без фокуса выглядит как обычная Card. */
@Composable
fun TvRowCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Card(
        modifier = modifier.onFocusChanged { focused = it.hasFocus },
        colors = if (focused) CardDefaults.cardColors(
            containerColor = ZenithOnSurface.copy(alpha = 0.14f).compositeOver(ZenithSurface),
            contentColor = ZenithOnSurface
        ) else CardDefaults.cardColors(),
        border = if (focused) BorderStroke(2.dp, ZenithOnSurface.copy(alpha = 0.7f)) else null,
        content = content
    )
}
