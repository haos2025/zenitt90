package com.platinum.ott.ui.theme

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearOutSlowInEasing

// Подзадача 2 PROMPT_DESIGN_SYSTEM.md. До этого файла в presentation/
// анимации встречались всего в 4 местах, и только в плеере:
//   - PlayerController.kt:302-304 (TV) и
//     PhonePlayerController.kt:421-423 (телефон) — рост прогресс-бара
//     4dp→10dp при перемотке, оба места буквально дублируют
//     tween(durationMillis = 150, easing = LinearOutSlowInEasing)
//   - 5× AnimatedVisibility(enter = fadeIn(), exit = fadeOut()) без явного
//     animationSpec (капсула плеера/тосты сика/буфер зага на TV и
//     телефоне) — то есть неявно используют дефолт Compose (300ms,
//     FastOutSlowInEasing) россыпью, а не общий токен
// Ниже — то же самое, но именованными константами, чтобы дальнейшие
// новые переходы ссылались на них, а не заводили свои магические числа.
//
// SkeletonLoader.kt (шиммер, tween(1100, LinearEasing) в бесконечном
// повторе) сюда сознательно НЕ включён — как и предупреждал сам промт,
// это не типовой переход, а самостоятельный эффект с другим смыслом
// (бесконечный луп, не короткий/средний переход по состоянию), сведение
// его к этим токенам ничего не даёт и не было сделано.

/**
 * Режим анимаций (настройка «Анимации»): 0 — выключены, 1 — лёгкие (по умолчанию), 2 — обычные.
 * Меняет длительности всех переходов, которые берут ZenithDuration* (рост полосы, появление капсулы, фокус карточек).
 * Читается при каждом создании анимации, так что смена режима действует сразу.
 */
object MotionSettings {
    const val OFF = 0
    const val LIGHT = 1
    const val NORMAL = 2
    @Volatile var mode: Int = LIGHT
}

/** Короткие точечные переходы (рост полосы прогресса, фокус карточек): обычные 150 мс, лёгкие 100 мс, выкл — мгновенно. */
val ZenithDurationShort: Int
    get() = when (MotionSettings.mode) { MotionSettings.OFF -> 0; MotionSettings.NORMAL -> 150; else -> 100 }

/** Переходы уровня экрана/оверлея (появление капсулы плеера, тостов): обычные 300 мс, лёгкие 180 мс, выкл — мгновенно. */
val ZenithDurationMedium: Int
    get() = when (MotionSettings.mode) { MotionSettings.OFF -> 0; MotionSettings.NORMAL -> 300; else -> 180 }

/** Единая easing-кривая для переходов выше. LinearOutSlowInEasing — одна кривая на всю систему анимаций проекта. */
val ZenithEasingStandard: Easing = LinearOutSlowInEasing
