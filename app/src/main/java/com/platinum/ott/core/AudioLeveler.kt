package com.platinum.ott.core

import android.content.Context
import android.media.audiofx.DynamicsProcessing
import android.os.Build

/**
 * Выравнивание громкости разных каналов (Настройки → Воспроизведение). Тихие места подтягиваются, громкие
 * прижимаются, поэтому переключение между каналами не бьёт по ушам и не требует крутить громкость.
 * Режим по умолчанию — «Выкл»: звук остаётся таким же, как раньше. Если устройство не поддерживает эффект
 * (нужен Android 9+) или он не создался, звук просто идёт без обработки.
 */
class AudioLeveler {
    private var dp: DynamicsProcessing? = null
    private var sessionId: Int = 0
    private var appliedMode: Int = -1

    fun apply(audioSessionId: Int, mode: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        if (audioSessionId == 0 || audioSessionId == -1) return
        if (audioSessionId == sessionId && mode == appliedMode && dp != null) return
        release()
        sessionId = audioSessionId
        appliedMode = mode
        if (mode <= 0) return
        try {
            // Мягкое: умеренное сжатие и +5 дБ тихим местам; Сильное: сильнее сжатие и +9 дБ.
            val ratio = if (mode == 1) 2.5f else 4f
            val threshold = if (mode == 1) -28f else -35f
            val postGain = if (mode == 1) 5f else 9f
            val channels = 2
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION, channels,
                false, 0, true, 1, false, 0, true
            ).build()
            val effect = DynamicsProcessing(0, audioSessionId, config)
            val band = DynamicsProcessing.MbcBand(true, 20_000f, 10f, 250f, ratio, threshold, 10f, -90f, 1f, 0f, postGain)
            effect.setMbcBandAllChannelsTo(0, band)
            // Ограничитель: после подъёма тихого звук не должен «зашкаливать».
            effect.setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -2f, 0f))
            effect.enabled = true
            dp = effect
        } catch (e: Throwable) {
            AppLog.w("Звук", "Выравнивание громкости недоступно на этом устройстве: ${e.javaClass.simpleName}")
            dp = null
        }
    }

    fun release() {
        try { dp?.release() } catch (_: Throwable) { }
        dp = null
        appliedMode = -1
    }

    companion object {
        private const val PREFS = "zenith_audio"
        private const val KEY_MODE = "level_mode"
        val modeTitles = listOf("Выкл", "Мягкое", "Сильное")
        fun mode(context: Context): Int =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_MODE, 0).coerceIn(0, 2)
        fun setMode(context: Context, mode: Int) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_MODE, mode.coerceIn(0, 2)).apply()
        }
    }
}
