package com.platinum.ott.presentation.screens.player

import androidx.media3.common.C
import androidx.media3.common.Format
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Человекочитаемые подписи к тому, что реально играет: язык и параметры аудиодорожки, значки в шапке плеера.
 *
 * Всё берётся из формата дорожки, который сообщает сам плеер (а не из названия канала или потока), поэтому
 * значок «1080p» и «5.1» означает то, что пришло в эфир. Если плеер чего-то не знает — этого значка просто нет.
 */
object MediaInfo {

    /** «ru» / «rus» → «Русский»; неизвестный или пустой код → null. */
    fun languageName(code: String?): String? {
        val c = code?.trim().orEmpty()
        if (c.isEmpty() || c.equals("und", true) || c.equals("zxx", true) || c.equals("mul", true)) return null
        val name = runCatching { Locale.forLanguageTag(c).getDisplayLanguage(Locale("ru")) }.getOrNull().orEmpty()
        if (name.isBlank() || name.equals(c, ignoreCase = true)) return c.uppercase(Locale.ROOT)
        return name.replaceFirstChar { it.titlecase(Locale("ru")) }
    }

    fun channelsName(count: Int): String? = when {
        count <= 0 || count == Format.NO_VALUE -> null
        count == 1 -> "моно"
        count == 2 -> "стерео"
        count == 3 -> "2.1"
        count == 6 -> "5.1"
        count == 8 -> "7.1"
        else -> "$count кан."
    }

    fun audioCodecName(mime: String?, codecs: String? = null): String? {
        val m = mime?.lowercase(Locale.ROOT) ?: return null
        return when {
            m == "audio/eac3-joc" -> "Dolby Atmos"
            m == "audio/eac3" -> if (codecs?.contains("joc", true) == true) "Dolby Atmos" else "E-AC-3"
            m == "audio/ac3" -> "AC-3"
            m == "audio/ac4" -> "AC-4"
            m == "audio/mp4a-latm" -> "AAC"
            m == "audio/mpeg" -> "MP3"
            m == "audio/mpeg-l2" -> "MP2"
            m == "audio/opus" -> "Opus"
            m == "audio/vorbis" -> "Vorbis"
            m == "audio/flac" -> "FLAC"
            m == "audio/true-hd" -> "TrueHD"
            m == "audio/vnd.dts" -> "DTS"
            m == "audio/vnd.dts.hd" -> "DTS-HD"
            m == "audio/vnd.dts.hd;profile=lbr" -> "DTS Express"
            m == "audio/raw" -> "PCM"
            m.startsWith("audio/") -> m.substringAfter('/').uppercase(Locale.ROOT)
            else -> null
        }
    }

    fun videoCodecName(mime: String?, codecs: String? = null): String? {
        val m = mime?.lowercase(Locale.ROOT) ?: return null
        val c = codecs?.lowercase(Locale.ROOT).orEmpty()
        return when {
            m == "video/dolby-vision" || c.startsWith("dvh1") || c.startsWith("dvhe") || c.startsWith("dav1") -> "Dolby Vision"
            m == "video/avc" -> "H.264"
            m == "video/hevc" -> "H.265"
            m == "video/av01" -> "AV1"
            m == "video/x-vnd.on2.vp9" -> "VP9"
            m == "video/x-vnd.on2.vp8" -> "VP8"
            m == "video/mpeg2" -> "MPEG-2"
            m == "video/mp4v-es" -> "MPEG-4"
            m == "video/wvc1" || m == "video/x-ms-wmv" -> "VC-1"
            m.startsWith("video/") -> m.substringAfter('/').uppercase(Locale.ROOT)
            else -> null
        }
    }

    /** «1080p», «720p»; для 2160 и выше — «4K». null, пока высота неизвестна. */
    fun resolutionName(height: Int): String? = when {
        height <= 0 || height == Format.NO_VALUE -> null
        height >= 2000 -> "4K"
        else -> "${height}p"
    }

    fun fpsName(fps: Float): String? =
        if (fps <= 1f || fps > 240f) null else "${fps.roundToInt()} fps"

    /** HDR10 / HLG, если плеер сообщил о них; Dolby Vision определяется по кодеку отдельно. */
    fun hdrName(f: Format): String? {
        val t = f.colorInfo?.colorTransfer ?: return null
        return when (t) {
            C.COLOR_TRANSFER_ST2084 -> "HDR10"
            C.COLOR_TRANSFER_HLG -> "HLG"
            else -> null
        }
    }

    /** Подпись аудиодорожки в списке: «Русский · AC-3 5.1 · 384 кбит/с». */
    fun audioLabel(f: Format, index: Int): String {
        val lang = languageName(f.language)
        val raw = f.label?.trim()?.takeIf { it.isNotEmpty() }
        // Своё название потока оставляем, если оно говорит больше, чем язык («Оригинал», «Дубляж Пифагор»).
        val english = runCatching { Locale.forLanguageTag(f.language.orEmpty()).getDisplayLanguage(Locale.ENGLISH) }.getOrNull().orEmpty()
        val base = when {
            lang != null && raw != null && english.isNotEmpty() && raw.equals(english, true) -> lang
            lang == null -> raw ?: "Дорожка ${index + 1}"
            raw == null -> lang
            raw.equals(lang, true) || raw.equals(f.language, true) || raw.contains(lang, true) -> raw.takeIf { it.length > lang.length } ?: lang
            else -> "$lang ($raw)"
        }
        val tech = listOfNotNull(audioCodecName(f.sampleMimeType, f.codecs), channelsName(f.channelCount)).joinToString(" ")
        val br = (if (f.averageBitrate > 0) f.averageBitrate else f.bitrate).takeIf { it > 0 }?.let { "${(it / 1000f).roundToInt()} кбит/с" }
        return listOfNotNull(base, tech.takeIf { it.isNotEmpty() }, br).joinToString(" · ")
    }

    /** Короткая подпись для вкладки меню: «RU 5.1». */
    fun audioShort(f: Format, index: Int): String {
        val code = f.language?.trim()?.takeIf { it.isNotEmpty() && !it.equals("und", true) }?.uppercase(Locale.ROOT)?.take(3)
        val ch = channelsName(f.channelCount)?.takeIf { it != "стерео" && it != "моно" }
        return listOfNotNull(code, ch).joinToString(" ").ifEmpty { "№${index + 1}" }
    }

    /** Значки для шапки: разрешение, кодек, fps, HDR, звук. Что плеер не сообщил — пропускается. */
    fun badges(video: Format?, audio: Format?): List<String> = buildList {
        if (video != null) {
            resolutionName(video.height)?.let { add(it) }
            videoCodecName(video.sampleMimeType, video.codecs)?.let { add(it) }
            fpsName(video.frameRate)?.let { add(it) }
            hdrName(video)?.takeIf { none { b -> b == "Dolby Vision" } }?.let { add(it) }
        }
        if (audio != null) {
            val a = listOfNotNull(audioCodecName(audio.sampleMimeType, audio.codecs), channelsName(audio.channelCount)).joinToString(" ")
            if (a.isNotEmpty()) add(a)
        }
    }
}
