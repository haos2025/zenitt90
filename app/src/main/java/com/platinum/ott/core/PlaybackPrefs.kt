package com.platinum.ott.core

import android.content.Context

/**
 * Две настройки воспроизведения, которые читаются из мест без внедрения зависимостей (плеер, проверка каналов,
 * вытаскивание звука для субтитров): режим вывода видео и общий User-Agent. Значения кэшируются в памяти.
 * Инициализируется в ZenithApplication.onCreate().
 */
object PlaybackPrefs {
    enum class UserAgentMode(val id: String, val title: String, val value: String) {
        ZENITH("zenith", "Zenith", "ZenithOTT/1.0 (Linux;Android) ExoPlayerLib/media3"),
        VLC("vlc", "Как VLC", "VLC/3.0.20 LibVLC/3.0.20"),
        BROWSER("browser", "Как браузер", "Mozilla/5.0 (Linux; Android 11; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36");
        companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } ?: ZENITH }
    }

    /** SURFACE — SurfaceView (легче для слабого железа, HDR, согласование частоты кадров); TEXTURE — прежний TextureView. */
    enum class VideoOutput(val id: String, val title: String) {
        TEXTURE("texture", "Совместимый (TextureView)"),
        SURFACE("surface", "Экономный (SurfaceView)");
        companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } ?: TEXTURE }
    }

    @Volatile private var prefs: android.content.SharedPreferences? = null
    @Volatile private var ua: UserAgentMode = UserAgentMode.ZENITH
    @Volatile private var out: VideoOutput = VideoOutput.TEXTURE

    /** Отставание от прямого эфира, секунды: 0 — выключено (плеер берёт значение из самого потока). */
    val liveDelayOptions = listOf(0, 15, 30)
    @Volatile private var delaySec: Int = 0

    /** Через сколько секунд «картинка стоит» плеер перезапускает поток сам; 0 — выключено. */
    val stallRestartOptions = listOf(0, 10, 15, 30)
    @Volatile private var stallSec: Int = 15

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences("playback_prefs", Context.MODE_PRIVATE)
        prefs = p
        ua = UserAgentMode.of(p.getString("user_agent", null))
        out = VideoOutput.of(p.getString("video_output", null))
        delaySec = p.getInt("live_delay_sec", 0).takeIf { it in liveDelayOptions } ?: 0
        stallSec = p.getInt("stall_restart_sec", 15).takeIf { it in stallRestartOptions } ?: 15
    }

    var userAgentMode: UserAgentMode
        get() = ua
        set(v) { ua = v; prefs?.edit()?.putString("user_agent", v.id)?.apply() }

    var videoOutput: VideoOutput
        get() = out
        set(v) { out = v; prefs?.edit()?.putString("video_output", v.id)?.apply() }

    var liveDelaySec: Int
        get() = delaySec
        set(v) { delaySec = v; prefs?.edit()?.putInt("live_delay_sec", v)?.apply() }

    var stallRestartSec: Int
        get() = stallSec
        set(v) { stallSec = v; prefs?.edit()?.putInt("stall_restart_sec", v)?.apply() }

    /** Общий User-Agent для запросов к потокам, если канал не задал свой. */
    val userAgent: String get() = ua.value
}
