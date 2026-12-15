package com.platinum.ott.core

import android.content.Context

/**
 * Выравнивание громкости разных каналов (Настройки → Воспроизведение): режим «Выкл / Мягкое / Сильное».
 * Сама обработка звука — [LoudnessLevelerProcessor], встроенный в аудиоконвейер плеера: он работает на любом
 * устройстве. Раньше использовался системный эффект DynamicsProcessing, но на части приставок (Xiaomi TV Stick и
 * подобные) в прошивке нет такого эффекта и он не создавался совсем.
 * Режим по умолчанию — «Выкл»: звук остаётся таким же, как раньше. Смена режима вступает в силу при следующем
 * переключении канала/запуске потока.
 */
object AudioLeveler {
    private const val PREFS = "zenith_audio"
    private const val KEY_MODE = "level_mode"
    val modeTitles = listOf("Выкл", "Мягкое", "Сильное")

    /** Режим, который видит обработчик звука (читается из потока воспроизведения). */
    @Volatile var activeMode: Int = 0
        private set

    fun mode(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_MODE, 0).coerceIn(0, 2)
            .also { activeMode = it }

    fun setMode(context: Context, mode: Int) {
        val m = mode.coerceIn(0, 2)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_MODE, m).apply()
        activeMode = m
    }
}
