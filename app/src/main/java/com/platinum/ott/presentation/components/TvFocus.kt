package com.platinum.ott.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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

// Фокус как в «Источниках»: выделяется только сам элемент. Кнопка — сплошная белая заливка с тёмным
// текстом, тумблер (FocusSwitch) и флажок — белая рамка вокруг них. Строки и карточки не обводятся.
// На телефоне (без пульта) элемент в фокусе не бывает, и вид не меняется.

private val FocusedContent = Color(0xFF0B1B3A)

/** Белая рамка для флажков (fill = true) и полей ввода. */
fun Modifier.tvFocus(shape: Shape = RoundedCornerShape(50), fill: Boolean = false): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    this
        .onFocusChanged { focused = it.hasFocus }
        .then(
            if (focused) Modifier
                .background(if (fill) Color.White.copy(alpha = 0.22f) else Color.Transparent, shape)
                .border(3.dp, focusRingColor(), shape)
            else Modifier
        )
}

@Composable
fun TvButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Button(
        onClick = onClick, modifier = modifier, enabled = enabled, interactionSource = source,
        colors = if (focused) ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = FocusedContent)
        else ButtonDefaults.buttonColors(),
        content = content
    )
}

@Composable
fun TvTextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    TextButton(
        onClick = onClick, modifier = modifier, enabled = enabled, interactionSource = source,
        colors = if (focused) ButtonDefaults.textButtonColors(containerColor = Color.White, contentColor = FocusedContent)
        else ButtonDefaults.textButtonColors(),
        content = content
    )
}

@Composable
fun TvOutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    OutlinedButton(
        onClick = onClick, modifier = modifier, enabled = enabled, interactionSource = source,
        colors = if (focused) ButtonDefaults.outlinedButtonColors(containerColor = Color.White, contentColor = FocusedContent)
        else ButtonDefaults.outlinedButtonColors(),
        content = content
    )
}
