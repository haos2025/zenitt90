package com.platinum.ott.core

import android.content.Context

/**
 * Куда ставить список каналов, когда пользователь входит в категорию (OK или «Вправо» на категории).
 * 0 — «Всегда с начала» (как было раньше), 1 — «Последний просмотренный»: список встаёт на канал, который вы
 * смотрели в этой категории последним (если такого нет — на первый). Листание категорий стрелками «Вверх/Вниз»
 * и смена поискового запроса всегда показывают список с начала.
 */
object CategoryEntry {
    private const val PREFS = "zenith_channels_ui"
    private const val KEY_MODE = "category_entry_mode"
    const val MODE_START = 0
    const val MODE_LAST = 1
    val modeTitles = listOf("Всегда с начала", "Последний просмотренный")

    fun mode(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_MODE, MODE_START).coerceIn(0, modeTitles.lastIndex)

    fun setMode(context: Context, mode: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_MODE, mode.coerceIn(0, modeTitles.lastIndex)).apply()
    }
}
