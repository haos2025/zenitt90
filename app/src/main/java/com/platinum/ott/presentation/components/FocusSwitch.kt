package com.platinum.ott.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Switch

/** Тумблер для ТВ с хорошо видимым фокусом: «таблетка» с яркой белой рамкой вокруг переключателя (синяя рамка терялась на синей теме). */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun FocusSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .onFocusChanged { focused = it.hasFocus }
            .clip(shape)
            .background(if (focused) Color.White.copy(alpha = 0.22f) else Color.Transparent)
            .border(if (focused) 3.dp else 0.dp, if (focused) focusRingColor() else Color.Transparent, shape)
            .padding(6.dp)
    ) {
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
