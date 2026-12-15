package com.platinum.ott.core

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/**
 * Программное выравнивание громкости в аудиоконвейере плеера (16-битный PCM, любое число каналов).
 * Тихие места подтягиваются, громкие прижимаются, поэтому переключение каналов не бьёт по ушам.
 *
 * Схема: уровень сигнала считается по пику блока ~5 мс с медленным спадом (0,4 с); выше порога идёт сжатие
 * с заданным отношением, ко всему добавляется усиление; тишина (ниже −65 дБ) не усиливается, чтобы не шипела.
 * Громкость падает мгновенно (ограничитель, чтобы не было перегруза), а растёт плавно (~0,15 с).
 *
 * Режим «Выкл» и любой формат кроме 16-битного PCM — процессор неактивен и звук идёт мимо него без изменений.
 * Режим читается в момент настройки конвейера (начало потока), поэтому смена в настройках вступает в силу
 * при следующем переключении канала.
 */
@UnstableApi
class LoudnessLevelerProcessor : BaseAudioProcessor() {
    private var thresholdDb = -28f
    private var ratio = 2.5f
    private var postGainDb = 5f
    private var sampleRate = 48_000
    private var channels = 2
    private var gain = 1f
    private var level = 0f

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val mode = AudioLeveler.activeMode
        if (mode <= 0 || inputAudioFormat.encoding != C.ENCODING_PCM_16BIT ||
            inputAudioFormat.channelCount !in 1..8 || inputAudioFormat.sampleRate <= 0
        ) return AudioFormat.NOT_SET
        // Мягкое: умеренное сжатие и +5 дБ; Сильное: сильнее сжатие и +9 дБ.
        thresholdDb = if (mode == 1) -28f else -35f
        ratio = if (mode == 1) 2.5f else 4f
        postGainDb = if (mode == 1) 5f else 9f
        sampleRate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount
        return inputAudioFormat
    }

    override fun onFlush() { gain = 1f; level = 0f }
    override fun onReset() { gain = 1f; level = 0f }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val frameBytes = 2 * channels
        val total = inputBuffer.remaining()
        if (total == 0) return
        val out = replaceOutputBuffer(total)
        var pos = inputBuffer.position()
        val end = pos + (total / frameBytes) * frameBytes
        while (pos < end) {
            val frames = minOf(BLOCK_FRAMES, (end - pos) / frameBytes)
            val samples = frames * channels
            // 1) пик блока
            var peakInt = 0
            var p = pos
            for (i in 0 until samples) {
                val v = inputBuffer.getShort(p).toInt()
                val a = if (v < 0) -v else v
                if (a > peakInt) peakInt = a
                p += 2
            }
            val peak = peakInt / 32768f
            val blockSec = frames.toFloat() / sampleRate
            // 2) уровень с медленным спадом и нужное усиление
            level = max(peak, level * exp(-blockSec / LEVEL_DECAY_SEC))
            val levelDb = 20f * log10(max(level, 1e-5f))
            var gDb = postGainDb
            if (levelDb > thresholdDb) gDb += (thresholdDb + (levelDb - thresholdDb) / ratio) - levelDb
            if (gDb > 0f) gDb *= ((levelDb + SILENCE_DB) / 10f).coerceIn(0f, 1f)
            var target = 10f.pow(gDb / 20f)
            if (peak > 0f && peak * target > LIMIT) target = LIMIT / peak
            val prev = gain
            val next = if (target < prev) target else prev + (target - prev) * (1f - exp(-blockSec / RELEASE_SEC))
            gain = next
            // 3) применение: короткий плавный переход с прежнего усиления на новое, чтобы не было щелчков
            val ramp = minOf(RAMP_FRAMES, frames)
            p = pos
            for (f in 0 until frames) {
                val g = if (f < ramp) prev + (next - prev) * (f + 1) / ramp else next
                for (c in 0 until channels) {
                    val v = (inputBuffer.getShort(p) * g).toInt()
                    out.putShort((if (v > 32767) 32767 else if (v < -32768) -32768 else v).toShort())
                    p += 2
                }
            }
            pos = p
        }
        // Хвост, не кратный кадру (в норме его нет), — как есть.
        while (pos < inputBuffer.position() + total) { out.put(inputBuffer.get(pos)); pos++ }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    private companion object {
        const val BLOCK_FRAMES = 256
        const val RAMP_FRAMES = 32
        const val LEVEL_DECAY_SEC = 0.4f
        const val RELEASE_SEC = 0.15f
        const val LIMIT = 0.89f
        const val SILENCE_DB = 65f
    }
}
