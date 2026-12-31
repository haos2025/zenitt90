package com.platinum.ott.core

import android.app.Activity
import android.os.Process
import android.os.SystemClock
import androidx.metrics.performance.JankStats
import java.util.concurrent.Executors

/**
 * Измерения скорости для журнала приложения (Настройки → журнал): время холодного старта до первой ленты
 * и сводка «рваных» кадров за сеанс. Ничего не меняет в поведении — только пишет строки «Скорость».
 */
object PerfMonitor {
    private val bg = Executors.newSingleThreadExecutor { r -> Thread(r, "PerfMonitor").apply { isDaemon = true } }

    @Volatile private var homeLogged = false
    @Volatile private var onFullyDrawn: (() -> Unit)? = null
    private var jankStats: JankStats? = null

    // Счётчики пишутся только из потока bg (executor JankStats), читаются оттуда же в [flush].
    private var frames = 0
    private var janky = 0
    private var worstMs = 0L
    private var lastFlushFrames = 0

    /** Вызывается из onCreate активности: следим за кадрами окна и запоминаем, как сообщить системе «экран готов». */
    fun attach(activity: Activity) {
        onFullyDrawn = { activity.reportFullyDrawn() }
        try {
            jankStats = JankStats.createAndTrack(activity.window, bg, object : JankStats.OnFrameListener {
                override fun onFrame(volatileFrameData: androidx.metrics.performance.FrameData) {
                    frames++
                    if (volatileFrameData.isJank) {
                        janky++
                        val ms = volatileFrameData.frameDurationUiNanos / 1_000_000L
                        if (ms > worstMs) worstMs = ms
                    }
                }
            })
        } catch (_: Throwable) { jankStats = null } // телеметрия не должна ронять запуск
    }

    /** Первая лента показана: пишем время от старта процесса и сообщаем системе (reportFullyDrawn). */
    fun homeReady() {
        if (homeLogged) return
        homeLogged = true
        val ms = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
        AppLog.i("Скорость", "Старт: лента показана через $ms мс после запуска процесса")
        try { onFullyDrawn?.invoke() } catch (_: Throwable) { }
    }

    /** Сводка по кадрам — при уходе в фон. Строка пишется, только если набралось не меньше 300 новых кадров. */
    fun flush() {
        bg.execute {
            val newFrames = frames - lastFlushFrames
            if (newFrames < 300) return@execute
            val pct = janky * 100 / frames.coerceAtLeast(1)
            val line = "Кадры: $frames, рваных $janky ($pct%), самый долгий ${worstMs} мс"
            if (pct >= 10) AppLog.w("Скорость", line) else AppLog.i("Скорость", line)
            lastFlushFrames = frames
        }
    }
}
