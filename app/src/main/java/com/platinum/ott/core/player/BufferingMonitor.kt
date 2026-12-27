package com.platinum.ott.core.player

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import com.platinum.ott.core.AppLog
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Пишет в журнал остановки на подгрузку (метка «Буфер»): сколько длилась, какой был запас перед ней, как качались
 * куски видео. Только наблюдает и на воспроизведение не влияет. Все вызовы — на главном потоке.
 *
 * Как читать: «кусок 6.0 с качался 9.1 с» — источник или сеть не успевают; куски качаются быстро, а остановка есть —
 * дело в самом потоке (сервер не выдаёт новые куски) или в устройстве.
 */
class BufferingMonitor(private val player: ExoPlayer, private val scope: CoroutineScope) {

    private var title = ""
    private var source = ""
    private var active = false
    private var played = false
    private var seekAt = 0L
    private var stallAt = 0L
    private var stallBefore = ""
    private var longStallReported = false
    private var watchedMs = 0L
    private var stalls = 0
    private var stalledMs = 0L
    private var chunks = 0
    private var slowChunks = 0
    private var loadErrors = 0
    private var lastChunk = ""
    private val reserve = ArrayDeque<Long>()
    private var sampler: Job? = null

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> beginStall()
                Player.STATE_READY -> endStall("")
                Player.STATE_IDLE -> endStall(" (закончилась ошибкой или остановкой)")
                Player.STATE_ENDED -> endStall("")
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) played = true
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            // Подгрузка после перемотки — не сбой.
            if (reason == Player.DISCONTINUITY_REASON_SEEK) seekAt = SystemClock.elapsedRealtime()
        }
    }

    private val loadListener = object : AnalyticsListener {
        override fun onLoadCompleted(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData) {
            if (mediaLoadData.dataType != C.DATA_TYPE_MEDIA) return
            val start = mediaLoadData.mediaStartTimeMs
            val end = mediaLoadData.mediaEndTimeMs
            if (start == C.TIME_UNSET || end == C.TIME_UNSET || end <= start) return
            val duration = end - start
            val load = loadEventInfo.loadDurationMs.coerceAtLeast(1L)
            chunks++
            if (load > duration) slowChunks++
            // байты × 8 / миллисекунды = кбит/с
            val mbit = loadEventInfo.bytesLoaded * 8.0 / load / 1000.0
            lastChunk = "кусок ${sec(duration)} качался ${sec(load)}, ${String.format(Locale.US, "%.1f", mbit)} Мбит/с"
        }

        override fun onLoadError(
            eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData,
            error: IOException, wasCanceled: Boolean,
        ) {
            if (!wasCanceled) loadErrors++
        }
    }

    init {
        player.addListener(playerListener)
        player.addAnalyticsListener(loadListener)
    }

    /** Начало просмотра нового потока: прошлый получает итоговую строку. */
    fun start(title: String, source: String) {
        finish()
        this.title = title
        this.source = source
        active = true
        sampler = scope.launch {
            while (isActive) {
                delay(SAMPLE_MS)
                sample()
            }
        }
    }

    /** Конец просмотра потока (смена канала, выход, уход в фон). */
    fun finish() {
        if (!active) return
        endStall(" (прервана переключением или выходом)")
        sampler?.cancel()
        if (watchedMs >= MIN_SUMMARY_MS || stalls > 0) {
            AppLog.i(
                "Буфер",
                "Итог: $title | $source | смотрели ${watchedMs / 1000} с | остановок $stalls, всего ${sec(stalledMs)}" +
                    " | медленных кусков $slowChunks из $chunks | ошибок загрузки $loadErrors"
            )
        }
        active = false
        played = false
        seekAt = 0L
        watchedMs = 0L
        stalls = 0
        stalledMs = 0L
        chunks = 0
        slowChunks = 0
        loadErrors = 0
        lastChunk = ""
        reserve.clear()
    }

    private fun sample() {
        if (player.isPlaying) {
            watchedMs += SAMPLE_MS
            reserve.addLast(player.totalBufferedDuration)
            while (reserve.size > RESERVE_SAMPLES) reserve.removeFirst()
        }
        if (stallAt > 0 && !longStallReported && SystemClock.elapsedRealtime() - stallAt >= LONG_STALL_MS) {
            longStallReported = true
            AppLog.w("Буфер", "Остановка идёт уже ${sec(LONG_STALL_MS)} | $title | $source | ${details()}")
        }
    }

    private fun beginStall() {
        val now = SystemClock.elapsedRealtime()
        // Первое подключение, пауза и перемотка остановкой не считаются.
        if (!active || !played || stallAt > 0 || !player.playWhenReady || now - seekAt < SEEK_GRACE_MS) return
        stallAt = now
        longStallReported = false
        stallBefore = if (reserve.isEmpty()) "нет замеров" else reserve.joinToString(" → ") { "${it / 1000}" } + " с"
    }

    private fun endStall(note: String) {
        if (stallAt == 0L) return
        val length = SystemClock.elapsedRealtime() - stallAt
        stallAt = 0L
        stalls++
        stalledMs += length
        AppLog.w("Буфер", "Остановка ${sec(length)}$note | $title | $source | ${details()}")
    }

    private fun details(): String {
        val size = player.videoSize
        val offset = player.currentLiveOffset
        return "${size.width}×${size.height} | запас до остановки: $stallBefore" +
            " | ${lastChunk.ifEmpty { "данных о кусках нет" }} | ошибок загрузки $loadErrors" +
            (if (offset != C.TIME_UNSET) " | отставание от эфира ${offset / 1000} с" else "")
    }

    private fun sec(ms: Long): String = String.format(Locale.US, "%.1f с", ms / 1000.0)

    private companion object {
        const val SAMPLE_MS = 2_000L
        const val RESERVE_SAMPLES = 5
        const val LONG_STALL_MS = 10_000L
        const val SEEK_GRACE_MS = 1_500L
        const val MIN_SUMMARY_MS = 30_000L
    }
}
