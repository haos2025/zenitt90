package com.platinum.ott.presentation.screens.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.platinum.ott.ui.theme.ZenithOnSurface

/*
 * Общие элементы меню настроек плеера (шаг 1 редизайна, решения 26.12).
 * Здесь только «кирпичики» без логики плеера — их же возьмут быстрое меню,
 * программа передач и остальные окна на следующих шагах.
 */

/** Размер панели настроек: постоянный (решение: 320 dp). */
val MenuPanelWidth = 320.dp

/** Уровень «лесенки сигнал» (0…4) по подписи качества: «4K»/«2160p» → 4, 1080 → 3, 720 → 2, ниже → 1, не распознано → 0. */
fun qualityLevel(label: String): Int {
    val s = label.lowercase()
    if (s.contains("4k") || s.contains("uhd")) return 4
    val h = Regex("(\\d{3,4})\\s*p").find(s)?.groupValues?.get(1)?.toIntOrNull()
        ?: Regex("\\d{3,4}\\s*[x×]\\s*(\\d{3,4})").find(s)?.groupValues?.get(1)?.toIntOrNull()
        ?: return 0
    return when {
        h >= 2160 -> 4
        h >= 1080 -> 3
        h >= 720 -> 2
        else -> 1
    }
}

/** Четыре столбика-«ступеньки», как индикатор сигнала; заполнено [level] из четырёх. */
@Composable
fun SignalBars(level: Int, active: Color, modifier: Modifier = Modifier) {
    val idle = ZenithOnSurface.copy(alpha = 0.18f)
    Canvas(modifier.size(width = 18.dp, height = 14.dp)) {
        val barW = size.width / 7f          // 4 столбика + 3 зазора по ширине столбика
        val radius = CornerRadius(barW / 2f, barW / 2f)
        for (i in 0 until 4) {
            val h = size.height * (i + 1) / 4f
            drawRoundRect(
                color = if (i < level) active else idle,
                topLeft = Offset(i * barW * 2f, size.height - h),
                size = Size(barW, h),
                cornerRadius = radius
            )
        }
    }
}

/**
 * Шкала скорости ступенями-рисками (вместо плавной полосы): текущая ступень — выше и цветная.
 * Только показывает выбор; сам выбор — строками списка под шкалой.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun SpeedTicks(options: List<Float>, current: Float, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().height(26.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            options.forEach { s ->
                val on = s == current
                Box(
                    Modifier.width(if (on) 4.dp else 3.dp).height(if (on) 26.dp else 12.dp)
                        .background(if (on) accent else ZenithOnSurface.copy(alpha = 0.3f), RoundedCornerShape(2.dp))
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(speedText(options.first()), color = ZenithOnSurface.copy(alpha = 0.45f), style = MaterialTheme.typography.labelSmall)
            Text(speedText(options.last()), color = ZenithOnSurface.copy(alpha = 0.45f), style = MaterialTheme.typography.labelSmall)
        }
    }
}

fun speedText(s: Float): String = if (s == 1f) "1x" else "${s}x"

/** Затухание у нижнего края прокручиваемого списка внутри карточки; не перехватывает нажатия. */
@Composable
fun BottomFade(color: Color, height: Dp = 28.dp, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().height(height)
            .background(Brush.verticalGradient(listOf(Color.Transparent, color)))
    )
}
