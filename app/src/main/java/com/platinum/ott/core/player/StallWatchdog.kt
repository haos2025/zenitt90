package com.platinum.ott.core.player

import android.os.SystemClock
import androidx.media3.common.Player
import com.platinum.ott.core.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Сторожевой таймер «картинка встала»: плеер считает, что всё хорошо (играет или подгружает), а позиция не движется.
 * Ошибки при этом нет, поэтому обычное восстановление не включается и экран стоит, пока пользователь не переключит канал.
 *
 * Срабатывает, когда позиция не менялась дольше порога:
 *  — состояние «играет»: порог [thresholdMs] (по умолчанию 15 с);
 *  — состояние «подгрузка»: вдвое дольше (обычные подгрузки бывают длинными), а до первого кадра — втрое.
 * Пауза пользователя, перемотка и состояние без «играть» таймер не заводят. Только наблюдает и вызывает [onStall];
 * что делать (перезапуск, другой источник, качество ниже) решает плеер. Все вызовы — на главном потоке.
 */
class StallWatchdog(
    private val player: Player,
    private val scope: CoroutineScope,
    private val thresholdProvider: () -> Long,
    private val onStall: (frozenMs: Long, buffering: Boolean) -> Unit,
) {
    private var job: Job? = null
    private var lastPos = -1L
    private var lastMoveAt = 0L
    private var playedOnce = false

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) playedOnce = true }
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            // Перемотка и переход к другому месту — это движение, не зависание.
            touch()
        }
    }

    init { player.addListener(listener) }

    /** Новый поток (или перезапуск): отсчёт с нуля. */
    fun reset() {
        playedOnce = false
        touch()
    }

    fun start() {
        if (job?.isActive == true) return
        touch()
        job = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                check()
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private fun touch() {
        lastPos = player.currentPosition
        lastMoveAt = SystemClock.elapsedRealtime()
    }

    private fun check() {
        val threshold = thresholdProvider()
        if (threshold <= 0L) { touch(); return }
        val state = player.playbackState
        val active = player.playWhenReady && (state == Player.STATE_READY || state == Player.STATE_BUFFERING)
        if (!active) { touch(); return }
        val pos = player.currentPosition
        val now = SystemClock.elapsedRealtime()
        if (pos != lastPos) { lastPos = pos; lastMoveAt = now; return }
        val buffering = state == Player.STATE_BUFFERING
        val limit = if (!buffering) threshold else if (playedOnce) threshold * 2 else threshold * 3
        val frozen = now - lastMoveAt
        if (frozen >= limit) {
            AppLog.w("Плеер", "Зависание: позиция не двигается ${frozen / 1000} с (${if (buffering) "подгрузка" else "играет"}), порог ${limit / 1000} с")
            touch() // следующий отсчёт — с нуля, чтобы не сработать повторно сразу
            onStall(frozen, buffering)
        }
    }

    private companion object { const val TICK_MS = 1_000L }
}
