package com.platinum.ott.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.platinum.ott.ui.theme.ZenithOnSurface

/**
 * Левое поле ТВ-главной. Боковая панель (88 dp) уже стоит в зоне безопасных полей экрана, поэтому слева от неё
 * хватает 24 dp, а не 56 (иначе поле выходило двойным); справа остаются 56 dp. Телефонные отступы не меняются.
 */
fun tvStartPad(pad: Dp): Dp = if (pad == 56.dp) 24.dp else pad

/**
 * Единый заголовок ряда главной: название и (если у ряда есть полная страница) пилюля «Ещё ›» рядом с ним.
 * [large] — размеры для ТВ; без него — компактные, для телефона.
 * Пилюля стоит над рядом и берёт фокус пультом (стрелка вверх от карточки), поэтому «Ещё» больше не лежит
 * последней карточкой в конце ряда.
 */
@Composable
fun RowHeader(
    title: String,
    startPad: Dp,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    icon: ImageVector? = null,
    tint: Color = ZenithOnSurface,
    onMore: (() -> Unit)? = null
) {
    Row(
        modifier.fillMaxWidth().padding(start = tvStartPad(startPad), end = startPad, bottom = if (large) 6.dp else 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.padding(end = 8.dp).size(if (large) 28.dp else 20.dp))
        }
        Text(
            title,
            fontSize = if (large) 26.sp else 18.sp,
            fontWeight = FontWeight.Bold,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (onMore != null) {
            Spacer(Modifier.width(if (large) 16.dp else 10.dp))
            MorePill(onMore, large)
        }
    }
}

@Composable
private fun MorePill(onClick: () -> Unit, large: Boolean) {
    var focused by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(50)
    Row(
        Modifier
            .height(if (large) 36.dp else 30.dp)
            .clip(shape)
            .background(if (focused) accent.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.08f))
            .border(if (focused) 2.dp else 0.dp, focusRingColor(), shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(start = if (large) 16.dp else 12.dp, end = if (large) 8.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Ещё", fontSize = if (large) 16.sp else 13.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface)
        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = ZenithOnSurface, modifier = Modifier.size(if (large) 22.dp else 18.dp))
    }
}
