package com.platinum.ott.data.repository

import java.util.concurrent.TimeUnit

/**
 * Окно хранения EPG. Будущее — 48 часов. Прошлое раньше было фиксированным «−2 часа», из-за чего список передач
 * для архива («смотреть с начала») покрывал около двух часов даже при заявленном архиве 3–7 суток.
 * Теперь прошлое равно глубине архива самого «глубокого» потока, но не больше [MAX_PAST_DAYS] суток
 * (база растёт примерно пропорционально, на слабой приставке неограниченный рост ни к чему); нет архива — прежние 2 часа.
 */
object EpgWindow {
    const val MAX_PAST_DAYS = 3
    val FUTURE_MS: Long = TimeUnit.HOURS.toMillis(48)
    private val DEFAULT_PAST_MS: Long = TimeUnit.HOURS.toMillis(2)

    fun pastMillis(maxCatchupDays: Int): Long =
        if (maxCatchupDays <= 0) DEFAULT_PAST_MS else TimeUnit.DAYS.toMillis(maxCatchupDays.coerceAtMost(MAX_PAST_DAYS).toLong())
}
