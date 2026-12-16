package com.platinum.ott.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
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

/**
 * Хорошо заметный фокус для обычных (material3) кнопок, тумблеров, полей и флажков на телевизоре: яркая белая
 * рамка 3 dp вокруг элемента, который сейчас в фокусе, и лёгкая подсветка фона у прозрачных кнопок.
 * Штатный фокус material3 — едва заметная рябь, рассчитанная на палец; с дивана на фоне синей темы его не видно.
 * На телефоне (без пульта) элемент в фокусе не бывает, и модификатор ничего не меняет.
 */
fun Modifier.tvFocus(shape: Shape = RoundedCornerShape(12.dp)): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    this
        .onFocusChanged { focused = it.hasFocus }
        .then(
            if (focused) Modifier
                .background(Color.White.copy(alpha = 0.16f), shape)
                .border(3.dp, Color.White, shape)
            else Modifier
        )
}
