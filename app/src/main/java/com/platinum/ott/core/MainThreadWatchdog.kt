package com.platinum.ott.core

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Сторож главного потока. Раз в секунду просит главный поток отметиться; если он молчит дольше 3 секунд (до того,
 * как система покажет «приложение не отвечает»), пишет в журнал (тег «Тормоз») стек главного потока: видно, какой
 * именно код его держит. Повторяет запись, если зависание затянулось (каждые 8 секунд). На работу приложения не
 * влияет: отдельный потоковый демон с низким приоритетом, главный поток получает одну пустую задачу в секунду.
 */
object MainThreadWatchdog {
    private const val CHECK_MS = 1_000L
    private const val WARN_AFTER_MS = 3_000L
    private const val REPEAT_MS = 8_000L
    private const val MAX_FRAMES = 40
    private const val MS_IN_SECOND = 1_000L

    @Volatile private var started = false
    @Volatile private var lastTick = 0L
    @Volatile private var pending = false

    fun start() {
        if (started) return
        started = true
        val looper = Looper.getMainLooper()
        val main = Handler(looper)
        val mainThread = looper.thread
        val ticker = Runnable { lastTick = SystemClock.uptimeMillis(); pending = false }
        lastTick = SystemClock.uptimeMillis()
        Thread({
            var lastReportedStall = 0L
            while (true) {
                try {
                    if (!pending) { pending = true; main.post(ticker) }
                    Thread.sleep(CHECK_MS)
                    val stalled = SystemClock.uptimeMillis() - lastTick
                    if (stalled >= WARN_AFTER_MS) {
                        if (lastReportedStall == 0L || stalled - lastReportedStall >= REPEAT_MS) {
                            lastReportedStall = stalled
                            val frames = mainThread.stackTrace.take(MAX_FRAMES).joinToString("\n") { "    at $it" }
                            AppLog.w("Тормоз", "Главный поток не отвечает уже ${stalled / MS_IN_SECOND} с. Он сейчас выполняет:\n$frames")
                        }
                    } else {
                        lastReportedStall = 0L
                    }
                } catch (_: InterruptedException) {
                    return@Thread
                } catch (_: Throwable) {
                }
            }
        }, "MainWatchdog").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }
}
