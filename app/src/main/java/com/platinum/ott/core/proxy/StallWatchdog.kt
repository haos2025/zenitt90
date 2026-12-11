package com.platinum.ott.core.proxy

import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Следит за тем, как долго плеер буферизуется. Картинка стоит дольше [thresholdMs], а видео идёт через прокси —
 * пул получает сигнал [ProxyPool.reportStall] и меняет прокси.
 *
 * Плеер сообщает о буферизации через [onBuffering] (true — вошёл в буферизацию, false — вышел). Здесь нет зависимости
 * от Media3, чтобы класс не тянул за собой плеер.
 */
class StallWatchdog(
    private val pool: ProxyPool,
    private val thresholdMs: Long = DEFAULT_THRESHOLD_MS,
) {
    private var pending: ScheduledFuture<*>? = null

    @Synchronized
    fun onBuffering(buffering: Boolean) {
        pending?.cancel(false)
        pending = null
        if (!buffering || !pool.enabled) return
        pending = EXECUTOR.schedule({ pool.reportStall() }, thresholdMs, TimeUnit.MILLISECONDS)
    }

    /** Плеер закрыт: отложенную проверку отменить. */
    @Synchronized
    fun release() {
        pending?.cancel(false)
        pending = null
    }

    private companion object {
        const val DEFAULT_THRESHOLD_MS = 12_000L

        val EXECUTOR: ScheduledThreadPoolExecutor = ScheduledThreadPoolExecutor(1) { r ->
            Thread(r, "proxy-stall-watchdog").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
    }
}
