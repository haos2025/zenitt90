package com.platinum.ott.presentation.screens.player

import com.platinum.ott.data.repository.ChannelCategoryFilter
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.Format
import com.platinum.ott.core.AppLog
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.platinum.ott.core.QualityPreferences
import com.platinum.ott.core.InterfacePreferences
import com.platinum.ott.core.PlayerOverlaySettings
import com.platinum.ott.core.SessionGraph
import com.platinum.ott.core.SubtitlePreferences
import com.platinum.ott.core.player.ArchiveOrgMirrorResolver
import com.platinum.ott.external.ExternalHistoryStore
import com.platinum.ott.external.ExternalStoredItem
import com.platinum.ott.external.ExternalStoredPlaylist
import com.platinum.ott.presentation.components.episodeDisplayTitle
import com.platinum.ott.domain.model.StreamVariant
import com.platinum.ott.domain.usecase.CatchupWindow
import com.platinum.ott.core.subtitles.AutoSubtitleState
import com.platinum.ott.core.subtitles.SubtitleCue
import com.platinum.ott.domain.model.SubtitleFormat
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.platinum.ott.core.proxy.withGeoFallback
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/** Префикс «id» для воспроизведения внешней ссылки (ExternalPlayerActivity) — не id из каталога. */
const val EXTERNAL_PLAYER_ID_PREFIX = "ext_direct"

/**
 * Запрос на воспроизведение ссылки, пришедшей из другого приложения.
 * Историю просмотра для таких ссылок не ведём (решение Shadow, план 05).
 */
data class DirectPlayRequest(
    val url: String,
    val title: String,
    val headers: Map<String, String> = emptyMap(),
    /** null — вызывающее приложение позицию не передало (тогда берём собственную историю). */
    val startPositionMs: Long? = null,
    val subtitleUrl: String? = null,
    /** Список серий от вызывающего приложения (включая текущую); пусто — одиночный файл. */
    val playlist: List<DirectPlayItem> = emptyList(),
    val startIndex: Int = 0,
    /** Откуда пришёл запрос: «view» (обычный ACTION_VIEW), «mx» (MX/Lampa), «justplus» — по нему выбираем формат ответа. */
    val dialect: String = "view",
)

/** Один файл списка внешнего плеера: [title] — название фильма/сериала, [label] — подпись серии в списке. */
data class DirectPlayItem(
    val url: String,
    val title: String,
    val label: String = title,
    val headers: Map<String, String> = emptyMap(),
    val subtitleUrl: String? = null,
    val startPositionMs: Long? = null,
    val season: Int? = null,
    val episode: Int? = null,
)

/** Итог просмотра для ответа вызвавшему приложению (позиция, где остановились, доиграно ли). */
data class ExternalResult(
    val url: String,
    val index: Int,
    val positionMs: Long,
    val durationMs: Long,
    val completed: Boolean,
    val dialect: String,
)

private data class ExternalEntry(val id: String, val item: DirectPlayItem)

enum class PlaybackMenuTab { QUALITY, AUDIO, SUBTITLES, SPEED }

// Ссылку на TrackGroup держим напрямую (а не индекс) — это обычный
// immutable value-класс Media3, живёт ровно один снимок Tracks; каждый раз
// список опций строится заново из СВЕЖЕГО exoPlayer.currentTracks в
// onTracksChanged, так что устаревшей ссылки быть не может.
data class TrackOption(val trackGroup: TrackGroup, val trackIndexInGroup: Int, val label: String, val isSelected: Boolean, val shortLabel: String = "")

/**
 * РЕДИЗАЙН (разбор IPTV с нуля — заппинг): показывается на несколько
 * секунд при переключении живого канала (стрелками вверх/вниз или
 * набором номера) — классический "channel change banner" со спутниковых/
 * кабельных приставок. currentProgramProgress — доля ВРЕМЕНИ ТЕКУЩЕЙ
 * ПРОГРАММЫ (не позиция видео!) от её начала до конца, null если EPG для
 * этого канала сейчас нет вообще (не мешает переключению — баннер просто
 * покажет название канала без программы передач).
 */
/** Статус воспроизведения для информационной плашки в плеере («Буферизация…», «Переключился на другой источник»). */
enum class PlayerStatusKind { INFO, WARN, ERROR }
data class PlayerStatus(val text: String, val kind: PlayerStatusKind = PlayerStatusKind.INFO)

data class ZapBannerInfo(
    val channelId: String,
    val channelName: String,
    val channelLogo: String?,
    val channelNumber: Int,
    val currentProgramTitle: String?,
    val currentProgramProgress: Float?,
    val nextProgramTitle: String?,
    // «Новости · 3 из 12» — категория переключения и положение канала в ней (null — категория «Все» или канала в ней нет).
    val categoryLabel: String? = null
)

/** Плашка «Следующая серия через N с» после окончания серии. */
data class AutoNextInfo(val episodeId: String, val title: String, val secondsLeft: Int)

sealed interface PlayerUiState {
    object Loading : PlayerUiState
    data class Ready(
        val variants: List<StreamVariant>,
        val currentVariant: StreamVariant,
        val title: String = "",
        val showPlaybackMenu: Boolean = false,
        val menuTab: PlaybackMenuTab = PlaybackMenuTab.QUALITY,
        val audioTracks: List<TrackOption> = emptyList(),
        val subtitleTracks: List<TrackOption> = emptyList(),
        val subtitlesEnabled: Boolean = false,
        val playbackSpeed: Float = 1f,
        // Убрали перемотку на ±10с из панели управления при просмотре
        // сериала — при линейном последовательном просмотре следующий/
        // предыдущий эпизод нужнее чаще, чем перемотка внутри одной серии
        // (сама перемотка никуда не делась: остаётся на D-pad Left/Right на
        // TV, свайпе прогресс-бара на телефоне). null у обоих — контент не
        // сериал (обычный фильм, или единственная известная серия), тогда
        // остаются кнопки перемотки, см. PlayerController.kt/PhonePlayerController.kt.
        val nextEpisodeId: String? = null,
        val previousEpisodeId: String? = null,
        // Названия соседних эпизодов — нужны только для короткой надписи
        // по центру экрана при DirectionLeft/DirectionRight на TV (см.
        // PlayerScreen.kt), сам переход по-прежнему работает по id.
        val nextEpisodeTitle: String? = null,
        val previousEpisodeTitle: String? = null,
        // Для оверлея: id сериала (кнопка «Серии») и признак записи из архива
        // (кнопка «В эфир» вместо живого эфира).
        val seriesId: String? = null,
        val isCatchup: Boolean = false
    ) : PlayerUiState
    data class Error(val message: String) : PlayerUiState
}

// AndroidViewModel, а не обычный ViewModel — Application нужен напрямую
// (ConnectivityManager для isOnMeteredConnection(), ExoPlayer.Builder).
// Hilt поддерживает это "из коробки": Application доступен для инъекции в
// @HiltViewModel без дополнительных квалификаторов, специальный ViewModel-
// компонент Hilt даёт его сам.
@OptIn(UnstableApi::class)
@HiltViewModel
class PlayerViewModel @Inject constructor(
    application: Application,
    sessionGraph: SessionGraph,
    private val interfacePreferences: InterfacePreferences
) : AndroidViewModel(application) {
    /** Читается один раз при открытии плеера (настройка меняется только в Настройках). */
    val overlaySettings: PlayerOverlaySettings = interfacePreferences.playerOverlaySettings()
    private val getPlayableUrl = sessionGraph.getPlayableUrlUseCase
    // Настройки веб-архива: запасной сервер archive.org при ошибке воспроизведения можно выключить.
    private val webCatalogStore = sessionGraph.webCatalogStore
    private val getMovie = sessionGraph.getMovieByIdUseCase
    private val watchHistory = sessionGraph.watchHistoryUseCase
    // Next/Previous episode (см. loadMovie()) — переиспользует тот же
    // источник, что и SeriesEpisodesViewModel (уже сортирует по
    // seasonNumber/episodeNumber), отдельного use case заводить не стали
    // ради одного вызова.
    private val playlistRepository = sessionGraph.playlistRepository
    // РЕДИЗАЙН (заппинг стрелками вверх/вниз + мини-EPG баннер): раньше
    // channelRepository был нужен только для поиска канала по номеру
    // (zapToChannelNumber()), теперь также для соседнего канала
    // (getAdjacentSubscribed(), см. ниже) — и epgProgramRepository для
    // "что сейчас идёт" на баннере переключения.
    private val channelRepository = sessionGraph.channelRepository
    private val epgProgramRepository = sessionGraph.epgProgramRepository
    // PROMPT_SUBTITLES.md, подзадача 6 — оркестратор сам решает
    // OpenSubtitles/облако по приоритету; PlayerViewModel
    // только даёт ему контекст (URL/заголовки/позицию) и слушает состояние.
    // Прямой searchOpenSubtitlesUseCase (был здесь в подзадаче 1) больше не
    // нужен — оркестратор владеет им сам.
    private val subtitleOrchestrator = sessionGraph.subtitleOrchestrator
    private val qualityPrefs = QualityPreferences(application)
    // "Показывать субтитры по умолчанию" (см. loadMovie()) — раньше эта
    // настройка была убрана из SettingsScreen.kt как выдуманная под
    // несуществующую фичу; теперь субтитры реально поддерживаются
    // (TrackOption/selectSubtitleTrack), настройка снова осмысленна.
    private val subtitlePrefs = SubtitlePreferences(application)
    // Раньше ExoPlayer собирался с дефолтным ExoPlayer.Builder(application).build()
    // без кастомного HTTP data source — MediaItem.fromUri() уходил на сервер
    // с дефолтным User-Agent'ом ExoPlayer'а. Многие IPTV-панели (M3U/Xtream —
    // ровно то, о чём сообщили как о "http 404, ни каких кнопок") отклоняют
    // запросы без узнаваемого UA — теперь явно разрешено.
    // User-Agent выбирается в «Настройки → Воспроизведение» (Zenith / как VLC / как браузер): часть IPTV-панелей
    // отсекает незнакомый UA. Читается на каждый запуск потока, поэтому смена вступает в силу сразу.
    private val defaultHeaders: Map<String, String>
        get() = mapOf("User-Agent" to com.platinum.ott.core.PlaybackPrefs.userAgent)

    // РАУНД РАЗБОРА "веб-архив не воспроизводится" (ROADMAP.md, баг
    // ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, подтверждено на реальном
    // устройстве, метаданные/поиск archive.org при этом работают). Раньше
    // здесь был один общий, МУТИРУЕМЫЙ инстанс DefaultHttpDataSource.Factory
    // (обёртка над java.net.HttpURLConnection): playVariant() перевыставлял
    // defaultRequestProperties перед каждым показом — безопасно ровно пока
    // воспроизводится один поток за раз, и с жёстким дефолтным таймаутом
    // Media3 в 8 секунд на коннект/чтение, нигде в проекте не увеличенным.
    // Два независимых недостатка этой связки, оба бьют именно по archive.org:
    //
    //  1. 8 секунд — мало для физических узлов archive.org (ia8xxxxx.us.archive.org):
    //     запрос сперва идёт на archive.org/download/..., который РЕДИРЕКТИТ
    //     на конкретный узел — сама эта цепочка плюс собственная перегрузка
    //     таких узлов легко выходит за 8с, даже когда узел в принципе жив.
    //  2. HttpURLConnection исторически менее надёжен OkHttp именно на
    //     МЕЖХОСТОВЫХ редиректах (archive.org -> ia*.us.archive.org — это
    //     ВСЕГДА смена хоста) — реальные репорты по всему интернету про
    //     обрывы и потерю заголовков на таких редиректах у HttpURLConnection
    //     не редкость.
    //
    // Переход на OkHttpDataSource — тот же HTTP-стек, что и у остального
    // приложения (RetrofitFactory), с отдельным, куда более щедрым
    // таймаутом. Отдельным клиентом, не переиспользующим NetworkPreferences —
    // та настройка про обычные API-запросы к бэкенду (секунды), у потокового
    // видео принципиально другая природа (потенциально часы).
    // Российские прокси для каналов, закрытых по гео (настройка «Воспроизведение»; по умолчанию выключено).
    // Перехватчик стоит ТОЛЬКО на этом клиенте: API, TMDB и синхронизация через прокси не ходят.
    private val proxyPool = com.platinum.ott.core.proxy.ProxyPool.get(application)

    private val mediaHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .withGeoFallback(proxyPool)

    init { proxyPool.ensureFresh() }

    // Свежая фабрика НА КАЖДЫЙ вызов playVariant() (см. ниже) — ничего не
    // мутируется после создания, поэтому гонка заголовков (пункт 1 в
    // комментарии выше про общий мутируемый инстанс) структурно невозможна,
    // даже если в будущем появится второй одновременный MediaSource
    // (предзагрузка следующей серии и т.п.). DefaultDataSource.Factory
    // поверх OkHttp-фабрики — на случай (маловероятный, но дёшево
    // защититься) ссылки не по http(s): транслирует file://Content:// в
    // штатный локальный DataSource вместо падения "unsupported scheme",
    // которое выдал бы чистый OkHttpDataSource, умеющий только http(s).
    private fun buildDataSourceFactory(headers: Map<String, String>): DataSource.Factory {
        val okHttpFactory = OkHttpDataSource.Factory(mediaHttpClient).setDefaultRequestProperties(headers)
        return DefaultDataSource.Factory(getApplication<Application>(), okHttpFactory)
    }

    // ---- 4K/UHD и слабый аппаратный декодер ----
    // Декодер MediaTek в приставках (Xiaomi Stick и т.п.) не тянет H.264 3840×2160 — Media3 падает с DECODING_FAILED, хотя
    // другие плееры такой канал показывают программным декодером Android. Если аппаратный декодер упал на видео, этот
    // же поток перезапускается со следующим декодером из системного списка (программным). Только для него: остальные
    // каналы идут на железе, как раньше. Сработавший выбор помним 14 дней (по ссылке без query), чтобы не падать каждый раз.
    private val decoderPrefs = application.getSharedPreferences("zenith_decoder_fallback", android.content.Context.MODE_PRIVATE)
    // Выбор субтитров пользователем в сериале: следующие серии открываются с теми же субтитрами.
    private val seriesSubsPrefs = application.getSharedPreferences("zenith_series_subs", android.content.Context.MODE_PRIVATE)
    // Выравнивание громкости каналов (Настройки → Воспроизведение); по умолчанию выключено.
    private val flaky = com.platinum.ott.core.FlakyChannels(application)
    // Само выравнивание — LoudnessLevelerProcessor в аудиоконвейере плеера (см. renderersFactory ниже). Режим читаем при создании плеера.
    init { com.platinum.ott.core.AudioLeveler.mode(application) }
    private val badVideoDecoders: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())
    private val softwareVideoKeys: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())
    @Volatile private var currentStreamKey: String? = null
    private var pendingSoftwareKey: String? = null

    private fun streamKey(url: String): String = url.substringBefore('?').hashCode().toString()

    // ---- Источник, выбранный для канала ----
    // Выбор в плеере запоминается только для этого канала; «Качество по умолчанию» не меняется.
    private val channelSourcePrefs = application.getSharedPreferences("zenith_channel_source", android.content.Context.MODE_PRIVATE)

    private fun rememberChannelSource(channelId: String, v: StreamVariant) {
        channelSourcePrefs.edit().putString(channelId, streamKey(v.url) + "\n" + v.quality).apply()
    }

    /** Ставит запомненный источник первым: остальные остаются запасными. Сначала ищем по ссылке, потом по названию. */
    private fun preferRememberedSource(channelId: String, variants: List<StreamVariant>): List<StreamVariant> {
        val saved = channelSourcePrefs.getString(channelId, null) ?: return variants
        val key = saved.substringBefore('\n')
        val label = saved.substringAfter('\n')
        val found = variants.firstOrNull { streamKey(it.url) == key }
            ?: variants.firstOrNull { it.quality == label }
            ?: return variants
        return listOf(found) + variants.filter { it !== found }
    }

    private fun loadDecoderMemory() {
        runCatching {
            val now = System.currentTimeMillis()
            // Старый список «потоков на программном декодере» мог включать FHD/4K — на слабой приставке это зависание и
            // перезагрузка. Он забывается; новый заполняется только потоками, которым программный декодер по силам.
            if (decoderPrefs.contains("software_streams")) decoderPrefs.edit().remove("software_streams").remove("bad_decoders").apply()
            badVideoDecoders.addAll(decoderPrefs.getStringSet("bad_decoders", emptySet()).orEmpty())
            decoderPrefs.getStringSet("software_streams_v2", emptySet()).orEmpty().forEach { e ->
                val ts = e.substringAfter('|', "0").toLongOrNull() ?: 0L
                if (now - ts < DECODER_MEMORY_MS) softwareVideoKeys.add(e.substringBefore('|'))
            }
        }
    }

    private fun rememberSoftwareStream(key: String) {
        runCatching {
            val now = System.currentTimeMillis()
            val kept = decoderPrefs.getStringSet("software_streams_v2", emptySet()).orEmpty().filter {
                !it.startsWith("$key|") && now - (it.substringAfter('|', "0").toLongOrNull() ?: 0L) < DECODER_MEMORY_MS
            }
            decoderPrefs.edit()
                .putStringSet("software_streams_v2", (kept + "$key|$now").takeLast(200).toSet())
                .putStringSet("bad_decoders", badVideoDecoders.toSet())
                .apply()
        }
    }

    init { loadDecoderMemory() }

    private var bufferCapBytes: Int = 0

    val exoPlayer: ExoPlayer = run {
        // Список декодеров для видео: у потока, которому аппаратный декодер не по силам, упавшие декодеры исключаются.
        val codecSelector = androidx.media3.exoplayer.mediacodec.MediaCodecSelector { mime, secure, tunneling ->
            val all = androidx.media3.exoplayer.mediacodec.MediaCodecUtil.getDecoderInfos(mime, secure, tunneling)
            val key = currentStreamKey
            if (key != null && mime.startsWith("video/") && key in softwareVideoKeys && badVideoDecoders.isNotEmpty())
                all.filter { it.name !in badVideoDecoders }.ifEmpty { all }
            else if (mime.startsWith("video/"))
                // Программный декодер видео — только по явному решению (fallbackOnDecoderIssue: поток небольшого размера).
                // Раньше Media3 сам молча уходил на него при любом сбое аппаратного; на FHD/4K слабая приставка при этом
                // упирается в процессор, зависает и перезагружается. Если аппаратного декодера для формата нет совсем —
                // список остаётся как есть.
                all.filter { !isSoftwareDecoderName(it.name) }.ifEmpty { all }
            else all
        }
        // Некоторые IPTV-каналы кодируют звук в AC-3/E-AC-3/MP2: у части устройств платформенного
        // декодера для них нет — видео идёт, звука нет. FFmpeg-расширение (app/libs/*.aar, см.
        // build-ffmpeg-aar.yml) добавляет программный декодер. Режим ON: расширение подключается ПОСЛЕ
        // штатного MediaCodec, то есть работает только там, где штатный декодер формат не берёт;
        // AAC и остальное, как и раньше, идёт на железе. Нет AAR в сборке — режим ничего не меняет.
        val renderersFactory = object : androidx.media3.exoplayer.DefaultRenderersFactory(application) {
            // Свой аудиоконвейер: впереди стандартной обработки (скорость, пропуск тишины) стоит выравнивание громкости.
            // При режиме «Выкл» оно неактивно и звук идёт ровно так же, как раньше.
            override fun buildAudioSink(
                context: android.content.Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean
            ): androidx.media3.exoplayer.audio.AudioSink =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(com.platinum.ott.core.LoudnessLevelerProcessor()))
                    .build()
        }
            .setExtensionRendererMode(androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            // Если основной аппаратный декодер не создался/упал — пробуем следующий
            // из списка (в т.ч. программный) вместо молчаливого отсутствия звука/видео.
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector(codecSelector)
        // Больше не .setMediaSourceFactory(...) на Builder — playVariant()
        // теперь всегда собирает MediaSource сам, свежей фабрикой (см. выше),
        // и отдаёт его через setMediaSource(), а не setMediaItem()/prepare()
        // на голом MediaItem. Фабрика на Builder имела бы смысл, только если
        // где-то в коде остался setMediaItem()/addMediaItem() — таких мест
        // не осталось.
        // БУФЕР ДЛЯ БЫСТРОГО ПЕРЕКЛЮЧЕНИЯ: по умолчанию Media3 начинает показ, только накопив 2,5 с, и держит до
        // 50 с впрок (много памяти на слабой приставке). Для эфира старт после 1 с заметно ускоряет смену канала;
        // после остановки на подгрузку ждём 3 с, чтобы картинка не «дёргалась». Максимум 40 с — для фильмов хватает.
        // ГЛАВНОЕ — потолок буфера в БАЙТАХ. По умолчанию Media3 разрешает копить в памяти сотни мегабайт видео
        // (до 40 с потока в 25–40 Мбит/с у 4K и до 15–20 Мбит/с у FHD-эфиров): куча приложения раздувается, у
        // приставки с 1–2 ГБ памяти система начинает убивать процессы — зависание, обрыв Wi-Fi, перезагрузка.
        // Потолок по объёму памяти устройства; при достижении потолка загрузка буфера останавливается раньше времени.
        val totalRamMb = runCatching {
            val am = application.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem / (1024L * 1024L)
        }.getOrDefault(2048L)
        val bufferCapMb = when {
            totalRamMb <= 1600L -> 16
            totalRamMb <= 2560L -> 24
            else -> 40
        }
        bufferCapBytes = bufferCapMb * 1024 * 1024
        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 40_000, 1_000, 3_000)
            .setTargetBufferBytes(bufferCapBytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        // Аудиофокус: звонок/голосовой помощник/другое приложение ставят воспроизведение на паузу или приглушают его,
        // а при отключении HDMI/наушников звук не продолжает греметь из динамиков (handleAudioBecomingNoisy).
        val audioAttributes = androidx.media3.common.AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        ExoPlayer.Builder(application, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    // Сессия мультимедиа: по ней Android TV понимает, что идёт воспроизведение, и не включает заставку
    // (одного флага экрана на части приставок мало). Уведомления и сервис не создаются. Идентификатор
    // уникален на экземпляр — две сессии с одним id система не допускает.
    private val mediaSession: androidx.media3.session.MediaSession? = try {
        androidx.media3.session.MediaSession.Builder(application, exoPlayer)
            .setId("zenith_player_" + System.identityHashCode(this))
            .build()
    } catch (_: Exception) {
        null
    }
    // Журнал остановок на подгрузку (метка «Буфер»).
    private val bufferingMonitor = com.platinum.ott.core.player.BufferingMonitor(exoPlayer, viewModelScope)
    // Сторожевой таймер: картинка стоит без ошибки дольше порога (Настройки → Воспроизведение) — лесенка восстановления.
    private val stallWatchdog = com.platinum.ott.core.player.StallWatchdog(
        exoPlayer, viewModelScope,
        thresholdProvider = { com.platinum.ott.core.PlaybackPrefs.stallRestartSec * 1000L },
        onStall = { frozenMs, buffering -> onStreamStalled(frozenMs, buffering) }
    ).also { it.start() }
    private val _uiState = MutableStateFlow<PlayerUiState>(PlayerUiState.Loading)
    val uiState: StateFlow<PlayerUiState> = _uiState

    /** Диагностика звука: есть ли FFmpeg-декодер в сборке, загрузился ли он и берёт ли этот кодек (через рефлексию — AAR необязателен). */
    private fun ffmpegStatus(mime: String?): String = try {
        val c = Class.forName("androidx.media3.decoder.ffmpeg.FfmpegLibrary")
        val loaded = c.getMethod("isAvailable").invoke(null) as Boolean
        if (!loaded) {
            "FFmpeg есть в сборке, но библиотека не загрузилась"
        } else {
            val version = runCatching { c.getMethod("getVersion").invoke(null) as? String }.getOrNull()
            val supports = mime?.let { runCatching { c.getMethod("supportsFormat", String::class.java).invoke(null, it) as Boolean }.getOrNull() }
            "FFmpeg ${version ?: ""}: " + if (supports == true) "декодер ${mime} есть, но плеер его не выбрал" else "декодера ${mime ?: "?"} в нём нет"
        }
    } catch (_: ClassNotFoundException) {
        "FFmpeg-декодера нет в приложении"
    } catch (e: Throwable) {
        "FFmpeg: ${e.javaClass.simpleName}"
    }

    // Звук есть в потоке, но ни одна аудиодорожка не поддерживается устройством
    // (AC-3/E-AC-3/DTS и т.п. без декодера) — раньше канал просто молчал без
    // объяснений. Текст показывает PlayerScreen; null — проблем нет.
    private val _audioIssue = MutableStateFlow<String?>(null)
    val audioIssue: StateFlow<String?> = _audioIssue

    // Значки в шапке плеера (разрешение · кодек · fps · HDR · звук): то, что плеер сообщает о реально играющем потоке.
    private val _mediaBadges = MutableStateFlow<List<String>>(emptyList())
    val mediaBadges: StateFlow<List<String>> = _mediaBadges

    /** Пересобрать значки: берём формат, который играет сейчас; если плеер его ещё не назвал — выбранные дорожки. */
    private fun refreshMediaBadges(tracks: Tracks = exoPlayer.currentTracks) {
        fun selected(type: Int): Format? {
            for (g in tracks.groups) if (g.type == type) for (i in 0 until g.length) if (g.isTrackSelected(i)) return g.getTrackFormat(i)
            return null
        }
        val video = exoPlayer.videoFormat ?: selected(C.TRACK_TYPE_VIDEO)
        val audio = exoPlayer.audioFormat ?: selected(C.TRACK_TYPE_AUDIO)
        _mediaBadges.value = MediaInfo.badges(video, audio)
    }

    // Раньше PlayerScreen передавал useController=false и не выводил вообще
    // никакого UI управления — PlayerController.kt/PlaybackMenuOverlay.kt
    // лежали неиспользуемыми. isPlaying нужен PlayerController для иконки
    // play/pause; у ExoPlayer нет готового Flow под это, поэтому слушаем
    // через Player.Listener и прокидываем в StateFlow.
    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying

    // PROMPT_SUBTITLES.md, подзадача 6 — состояние и накопленные AI-подписи
    // приходят напрямую из оркестратора, PlayerViewModel их не хранит сам.
    val autoSubtitleState: StateFlow<AutoSubtitleState> = subtitleOrchestrator.state
    val autoSubtitleCues: StateFlow<List<SubtitleCue>> = subtitleOrchestrator.cues

    // WatchHistoryUseCase.saveProgress() существовал с самого начала, но
    // PlayerViewModel ни разу его не вызывал — история просмотра никогда
    // не записывалась, экран "История" всегда был пуст не из-за бага чтения,
    // а потому что писать было некому.
    private var currentMovieId: String = ""
    /** id того, что играет сейчас (серия/канал могут меняться без смены маршрута экрана). */
    val currentId: String get() = currentMovieId
    private var currentTitle: String = ""
    // PROMPT_SUBTITLES.md, подзадача 1 — год нужен только для поиска по
    // OpenSubtitles (title+year, см. searchAndApplyOpenSubtitles()), больше
    // нигде в PlayerViewModel не использовался.
    private var currentYear: Int = 0
    private var currentPoster: String? = null
    // Группировка серий одного сериала в истории (PROMPT_HISTORY_UPGRADE.md) —
    // тот же movie?.seriesId, что уже используется чуть ниже в loadMovie()
    // для next/previous episode, просто сохраняется до saveHistoryNow().
    private var currentSeriesId: String? = null
    private var historyAutosaveJob: Job? = null

    // Автоматические повторы при разрыве соединения (см. onPlayerError) —
    // раньше ЛЮБОЙ сетевой сбой (в т.ч. одиночный, преходящий) сразу
    // показывал PlayerUiState.Error, если у фильма не было второго варианта
    // потока — пользователю приходилось выходить и заходить в плеер заново
    // руками, даже если реальная причина — секундный сбой сети, а не
    // "ссылка не работает". Счётчики сбрасываются в loadMovie() — попытки
    // не должны накапливаться и переноситься на следующий открытый фильм.
    private var archiveMirrorAttempts = 0
    private var genericRetryAttempts = 0
    private var behindLiveAttempts = 0
    // Устойчивое восстановление эфира (HTTP 404/403/5xx и обрывы, когда обычные повторы исчерпаны): отсчёт и повтор.
    private var liveRecoveryAttempts = 0
    private var liveRecoveryStartedAt = 0L
    private var liveRecoveryJob: Job? = null
    private var retryJob: Job? = null
    // Счётчики повторов в эфире сбрасываются не при первом кадре, а после STABLE_PLAY_MS непрерывной игры: иначе
    // поток, который играет секунду и обрывается, каждый раз начинал повторы с нуля и долбил сервер по кругу.
    private var stableJob: Job? = null
    private var stallRecoveries = 0
    private var stallCapApplied = false
    private val triedArchiveHosts = mutableSetOf<String>()

    // Потоки, для которых при ошибке видеодекодера уже пробовали замену (чтобы не ходить по кругу).
    private val decoderTriedUrls = mutableSetOf<String>()
    private val capTriedUrls = mutableSetOf<String>()
    private companion object {
        const val SERIES_SUBS_AUTO = "auto"
        const val MAX_ARCHIVE_MIRROR_ATTEMPTS = 2
        const val MAX_GENERIC_RETRY_ATTEMPTS = 1
        const val STABLE_PLAY_MS = 45_000L
        // Прямой эфир: сбои чаще короткие (перезапуск ленты у провайдера, 502/503) — 2–3 повтора с растущей паузой
        // до того, как сдаться или перейти к следующему варианту потока.
        const val MAX_LIVE_RETRY_ATTEMPTS = 3
        const val MAX_LIVE_RETRY_WITH_FALLBACK = 2
        const val MAX_BEHIND_LIVE_ATTEMPTS = 3
        const val GENERIC_RETRY_DELAY_MS = 1500L
        const val FLAKY_EXTRA_RETRIES = 5
        // Эфир с временным отказом (404/403/5xx/обрыв): паузы 2, 5, 10, 30 с, дальше раз в минуту, не дольше 3 минут подряд.
        val LIVE_RECOVERY_DELAYS_MS = longArrayOf(2_000L, 5_000L, 10_000L, 30_000L)
        const val LIVE_RECOVERY_REPEAT_MS = 60_000L
        const val LIVE_RECOVERY_WINDOW_MS = 3L * 60 * 1000
        const val DECODER_MEMORY_MS = 14L * 24 * 60 * 60 * 1000
        // РЕДИЗАЙН (заппинг) — сколько показывать мини-EPG баннер после
        // переключения канала, если не пришло новое переключение раньше.
        const val ZAP_BANNER_DURATION_MS = 4000L
        // Автозапуск следующей серии: сколько секунд показывать отсчёт.
        const val AUTO_NEXT_SECONDS = 5
    }

    // ---- Автовоспроизведение следующей серии ----
    private val _autoNext = MutableStateFlow<AutoNextInfo?>(null)
    val autoNext: StateFlow<AutoNextInfo?> = _autoNext
    private var autoNextJob: Job? = null

    /** Вызывается, когда серия доиграла до конца: если следующая есть и настройка включена — отсчёт и запуск. */
    private fun startAutoNext() {
        if (!interfacePreferences.autoPlayNextEpisode) return
        if (currentMovieId.startsWith("ch_")) return
        val ready = _uiState.value as? PlayerUiState.Ready ?: return
        val nextId = ready.nextEpisodeId ?: return
        autoNextJob?.cancel()
        autoNextJob = viewModelScope.launch {
            var left = AUTO_NEXT_SECONDS
            while (left > 0) {
                _autoNext.value = AutoNextInfo(nextId, ready.nextEpisodeTitle ?: "Следующая серия", left)
                delay(1000)
                left--
            }
            _autoNext.value = null
            loadMovie(nextId)
        }
    }

    /** «Отмена» на плашке (и любой ручной переход) — остаёмся на концовке текущей серии. */
    fun cancelAutoNext() {
        autoNextJob?.cancel()
        autoNextJob = null
        _autoNext.value = null
    }

    /** «Смотреть сразу» на плашке. */
    fun playNextNow() {
        val id = _autoNext.value?.episodeId
        cancelAutoNext()
        if (id != null) loadMovie(id) else playNextEpisode()
    }

    init {
        exoPlayer.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                // Конец серии — запускаем отсчёт; любое другое состояние (перемотали назад, начали заново) его отменяет.
                if (playbackState == Player.STATE_ENDED) { extEnded = true; startAutoNext() } else cancelAutoNext()
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        bufferingJob?.cancel()
                        val first = !hasPlayedThisVariant
                        bufferingJob = viewModelScope.launch {
                            // Короткие подгрузки плашкой не показываем — только то, что пользователь заметит.
                            delay(if (first) 700L else 1_500L)
                            if (exoPlayer.playbackState == Player.STATE_BUFFERING && _uiState.value is PlayerUiState.Ready) {
                                showStatus(if (first) "Подключение к каналу…" else "Буферизация…", PlayerStatusKind.INFO, clearOnPlay = true)
                            }
                        }
                    }
                    Player.STATE_READY -> {
                        bufferingJob?.cancel()
                        if (statusClearsOnPlay) clearStatus()
                    }
                    else -> bufferingJob?.cancel()
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int,
            ) {
                // Перемотка: автосубтитры должны сразу переключиться на новое место (см. SubtitleOrchestrator.onSeek).
                if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                    subtitleOrchestrator.onSeek()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _isPlaying.value = isPlaying
                if (isPlaying) {
                    hasPlayedThisVariant = true; bufferingJob?.cancel(); if (statusClearsOnPlay) clearStatus()
                    if (currentMovieId.startsWith("ch_")) flaky.notePlaying(currentMovieId)
                }
                // Поток снова играет — счётчики повторов начинаются заново (иначе три сбоя за вечер исчерпали бы их навсегда).
                if (isPlaying) {
                    // Окно восстановления эфира считается от последнего кадра, как раньше; остальные счётчики эфира —
                    // только после стабильной игры (armStableReset). Для фильмов — сразу, как раньше.
                    liveRecoveryStartedAt = 0L
                    if (isLiveNow()) armStableReset()
                    else {
                        genericRetryAttempts = 0; behindLiveAttempts = 0; liveRecoveryAttempts = 0
                        armStableReset()
                    }
                    // Программный декодер реально заиграл — запоминаем этот поток (и упавший аппаратный декодер).
                    pendingSoftwareKey?.let { rememberSoftwareStream(it); pendingSoftwareKey = null }
                }
                // Сохраняем сразу на паузу/остановку — это ловит выход
                // пользователя из плеера куда надёжнее, чем только
                // периодический автосейв (viewModelScope уже отменён к
                // моменту onCleared(), досохранить "последнюю точку" там
                // технически нельзя — это его компенсирует).
                if (!isPlaying) viewModelScope.launch { saveHistoryNow() }
            }

            // Раньше слушался только onIsPlayingChanged — реальные ошибки
            // ExoPlayer (HTTP 404/403 при попытке получить поток, не при
            // резолвинге ссылки) вообще никогда не долетали до
            // PlayerUiState.Error, потому что на них никто не был подписан.
            // Экран просто зависал без плеера и без единой кнопки — именно
            // то, что было описано как баг ("http 404, ни каких кнопок").
            override fun onPlayerError(error: PlaybackException) {
                disarmStableReset()
                val current = _uiState.value as? PlayerUiState.Ready
                val currentIndex = current?.variants?.indexOf(current.currentVariant) ?: -1
                val nextVariant = current?.variants?.getOrNull(currentIndex + 1)
                val triedUrl = current?.currentVariant?.url
                val isLive = currentMovieId.startsWith("ch_") && current?.isCatchup != true
                val httpStatus = generateSequence(error as Throwable) { it.cause }
                    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                    .firstOrNull()?.responseCode
                if (isLive) {
                    flaky.noteFailure(currentMovieId)
                    // Отказ, похожий на лимит подключений: на время просмотра фоновые проверки потоков не запускаем.
                    if (httpStatus == 403 || httpStatus == 404 || httpStatus == 429 || httpStatus == 509) com.platinum.ott.core.PlaybackGate.noteLimitSignal()
                }
                AppLog.e(
                    "Плеер",
                    "${error.errorCodeName}${httpStatus?.let { " (HTTP $it)" } ?: ""} | ${currentTitle.ifBlank { currentMovieId }}" +
                        " | ${triedUrl?.let { AppLog.maskUrl(it) } ?: "ссылка не определена"}" +
                        (if (isLive) " | эфир, повтор ${genericRetryAttempts}/${maxLiveRetries(nextVariant != null)}" else ""),
                    error.cause
                )
                // ERROR_CODE_IO_* целиком (не только один конкретный код) —
                // таймаут/обрыв соединения/DNS/неспецифичная IO-ошибка все
                // одинаково стоит хотя бы попробовать пережить повтором,
                // прежде чем показывать пользователю окончательную ошибку.
                // HTTP-коды (403/404 — ERROR_CODE_IO_BAD_HTTP_STATUS) сюда
                // НЕ входят: тот случай — не "сеть моргнула", а "сервер
                // прямо ответил, что тут ничего нет", повтор того же URL
                // ничего не изменит. Исключение — прямой эфир: 5xx/408/429 там
                // чаще всего секундный сбой раздатчика, повтор помогает.
                val serverGlitch = httpStatus != null && (httpStatus >= 500 || httpStatus == 408 || httpStatus == 429)
                val isTransientNetworkError = (error.errorCodeName.startsWith("ERROR_CODE_IO_") &&
                    error.errorCodeName != "ERROR_CODE_IO_BAD_HTTP_STATUS") || (isLive && serverGlitch)
                val retryLimit = if (isLive) maxLiveRetries(nextVariant != null) else MAX_GENERIC_RETRY_ATTEMPTS

                when {
                    // HLS-эфир: после долгой паузы/лага окно ушло вперёд — штатное лечение: перейти к «живому» краю и
                    // подготовиться заново. Без этого пользователь получал экран ошибки.
                    error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW &&
                        behindLiveAttempts < MAX_BEHIND_LIVE_ATTEMPTS -> {
                        behindLiveAttempts++
                        exoPlayer.seekToDefaultPosition()
                        exoPlayer.prepare()
                        exoPlayer.play()
                    }
                    // Сбой именно звука (декодер/AudioTrack): видео не должно из-за этого умирать. Один раз на поток:
                    // другая дорожка звука, а если её нет — продолжаем без звука с понятной плашкой.
                    current != null && isAudioFailure(error) && audioRecoveryTried.add(triedUrl.orEmpty()) -> {
                        recoverFromAudioFailure(error, current)
                    }
                    // Эфир: сначала повторяем тот же поток (растущая пауза), и только потом уходим на другой вариант.
                    isLive && current != null && triedUrl != null && isTransientNetworkError && genericRetryAttempts < retryLimit -> {
                        retryOrShowError(error, current, 0L)
                    }
                    // Эфир: декодер устройства не тянет видео (4K/UHD). Повтор тем же декодером бесполезен: сначала
                    // этот же поток другим (программным) декодером, потом другой поток канала, и только потом ошибка.
                    isLive && current != null && decoderIssueOf(error) != null -> {
                        fallbackOnDecoderIssue(error, current, decoderIssueOf(error)!!)
                    }
                    current != null && nextVariant != null -> {
                        // Текущий источник не проигрался — пробуем следующий по
                        // списку автоматически (гибридная гонка backend/плагины
                        // уже может дать несколько вариантов на один фильм),
                        // прежде чем сдаваться и показывать ошибку целиком.
                        genericRetryAttempts = 0
                        behindLiveAttempts = 0
                        AppLog.w("Плеер", "Переключаюсь на следующий вариант потока (${currentIndex + 2} из ${current.variants.size})")
                        showStatus("Источник не отвечает — переключился на другой (${currentIndex + 2} из ${current.variants.size})", PlayerStatusKind.WARN, autoClearMs = 6_000L)
                        playVariant(nextVariant, 0L)
                        _uiState.value = current.copy(currentVariant = nextVariant)
                    }
                    // Веб-архив (см. комментарий у mediaHttpClient) — второй,
                    // более прицельный уровень восстановления ПОСЛЕ того, как
                    // альтернативных вариантов потока (ветка выше) больше нет:
                    // archive.org хранит каждый файл на 1-2 физических серверах
                    // (поля d1/d2 публичного /metadata/ API) именно на случай,
                    // если один из них недоступен — пробуем второй НАПРЯМУЮ, не
                    // через редиректящий /download/, который может заново
                    // отправить на тот же неисправный узел.
                    current != null && triedUrl != null && isTransientNetworkError &&
                        triedUrl.contains("archive.org", ignoreCase = true) &&
                        archiveMirrorAttempts < MAX_ARCHIVE_MIRROR_ATTEMPTS && webCatalogStore.get().mirrorFallback -> {
                        archiveMirrorAttempts++
                        val failedHost = runCatching { java.net.URI(triedUrl).host }.getOrNull()
                        if (failedHost != null) triedArchiveHosts += failedHost
                        val resumePosition = exoPlayer.currentPosition
                        viewModelScope.launch {
                            val alternate = withContext(Dispatchers.IO) {
                                runCatching { ArchiveOrgMirrorResolver.resolveAlternate(triedUrl, triedArchiveHosts) }.getOrNull()
                            }
                            if (alternate != null) {
                                triedArchiveHosts += alternate.server
                                playVariant(current.currentVariant.copy(url = alternate.url), resumePosition)
                            } else {
                                // Ни архивный зеркальный узел не нашёлся, ни его
                                // не удалось запросить (сам /metadata/ тоже мог
                                // упереться в ту же сетевую проблему) — переходим
                                // к обычному финальному повтору того же URL ниже,
                                // не сдаёмся сразу на первом провале резолвера.
                                retryOrShowError(error, current, resumePosition)
                            }
                        }
                    }
                    // Общий повтор для ЛЮБОГО источника (не только archive.org) —
                    // раньше единичный сетевой сбой без альтернативного варианта
                    // сразу становился окончательной ошибкой на экране, даже
                    // если реальная причина — секундная просадка сети.
                    current != null && triedUrl != null && isTransientNetworkError &&
                        genericRetryAttempts < MAX_GENERIC_RETRY_ATTEMPTS -> {
                        retryOrShowError(error, current, exoPlayer.currentPosition)
                    }
                    // Эфир: сервер ответил 404/403/5xx или связь оборвалась, а обычные повторы и другие варианты потока
                    // кончились. У многих провайдеров это временно (лимит подключений, перезапуск ленты) — канал сам
                    // возвращается через секунды или минуты. Не показываем окончательную ошибку, а повторяем с отсчётом
                    // на плашке (на нескольких источниках — по кругу), пока не пройдёт LIVE_RECOVERY_WINDOW_MS.
                    isLive && current != null && triedUrl != null && (httpStatus != null || isTransientNetworkError) &&
                        canRecoverLive() -> {
                        startLiveRecovery(current, httpStatus)
                    }
                    else -> showFinalError(error, currentMovieId, triedUrl)
                }
            }

            // Раньше аудиодорожки и субтитры вообще нигде не читались —
            // ExoPlayer сам автоматически выбирал первую подходящую
            // дорожку, переключить вручную было нельзя. onTracksChanged
            // вызывается Media3 на каждую смену состава дорожек (новый
            // MediaItem, ответ HLS-манифеста и т.п.) — пересобираем список
            // опций из АКТУАЛЬНОГО снимка, не храним ничего между вызовами.
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) { refreshMediaBadges() }

            override fun onTracksChanged(tracks: Tracks) {
                refreshMediaBadges(tracks)
                var audioGroups = 0
                var audioSupported = 0
                val unsupportedMimes = linkedSetOf<String>()
                val unsupportedRaw = linkedSetOf<String>()
                for (g in tracks.groups) if (g.type == C.TRACK_TYPE_AUDIO) {
                    for (i in 0 until g.length) {
                        audioGroups++
                        if (g.isTrackSupported(i)) audioSupported++
                        else g.getTrackFormat(i).sampleMimeType?.let { unsupportedMimes += it.substringAfter('/').uppercase(); unsupportedRaw += it }
                    }
                }
                _audioIssue.value = if (audioFailText != null) audioFailText
                else if (audioGroups > 0 && audioSupported == 0)
                    "Звук не воспроизводится: кодек ${unsupportedMimes.joinToString().ifEmpty { "неизвестен" }} не поддерживается устройством" +
                        " [${ffmpegStatus(unsupportedRaw.firstOrNull())}]"
                else null
                val current = _uiState.value as? PlayerUiState.Ready ?: return
                val audio = mutableListOf<TrackOption>()
                val subtitles = mutableListOf<TrackOption>()
                for (group in tracks.groups) {
                    for (i in 0 until group.length) {
                        if (!group.isTrackSupported(i)) continue
                        val format = group.getTrackFormat(i)
                        // Безымянные дорожки субтитров (ни названия, ни языка) и «закрытые титры» CEA-608/708
                        // потоки часто объявляют пустыми — в списке они только сбивают с толку.
                        if (group.type == C.TRACK_TYPE_TEXT &&
                            ((format.label == null && format.language == null) ||
                                format.sampleMimeType == "application/cea-608" || format.sampleMimeType == "application/cea-708")
                        ) continue
                        val isAudio = group.type == C.TRACK_TYPE_AUDIO
                        // Аудио: язык, кодек, каналы, битрейт («Русский · AC-3 5.1 · 384 кбит/с»); субтитры — как было.
                        val label = if (isAudio) MediaInfo.audioLabel(format, i)
                        else format.label ?: format.language?.uppercase() ?: "Дорожка ${i + 1}"
                        val option = TrackOption(group.mediaTrackGroup, i, label, group.isTrackSelected(i),
                            shortLabel = if (isAudio) MediaInfo.audioShort(format, i) else "")
                        when (group.type) {
                            C.TRACK_TYPE_AUDIO -> audio += option
                            C.TRACK_TYPE_TEXT -> subtitles += option
                            else -> {}
                        }
                    }
                }
                // Пользователь включал субтитры в этом сериале — на новой серии включаем те же.
                val remembered = seriesSubsPending
                if (remembered != null && remembered != SERIES_SUBS_AUTO && !subsUserOff && !subsAutoPicked && subtitles.isNotEmpty()) {
                    subsAutoPicked = true
                    val parts = remembered.split('\t')
                    val wantLang = parts.getOrNull(0).orEmpty()
                    val wantLabel = parts.getOrNull(1).orEmpty()
                    fun langOf(o: TrackOption) = o.trackGroup.getFormat(o.trackIndexInGroup).language?.lowercase().orEmpty()
                    val match = subtitles.firstOrNull { it.label == wantLabel && langOf(it) == wantLang }
                        ?: subtitles.firstOrNull { wantLang.isNotEmpty() && langOf(it) == wantLang }
                        ?: subtitles.firstOrNull { wantLabel.isNotEmpty() && it.label == wantLabel }
                        ?: autoPickSubtitle(subtitles)
                    if (!match.isSelected) selectSubtitleTrack(match, remember = false)
                }
                // Запомнены автосубтитры, а готовых дорожек у этой серии нет — запускаем генерацию.
                if (remembered == SERIES_SUBS_AUTO && !subsUserOff && !subsAutoGenTried &&
                    subtitles.isEmpty() && externalSubtitleUrl == null && currentMovieId.isNotEmpty() && !currentMovieId.startsWith("ch_") &&
                    tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO || it.type == C.TRACK_TYPE_VIDEO }
                ) {
                    subsAutoGenTried = true
                    val forId = currentMovieId
                    viewModelScope.launch {
                        delay(2_000)
                        if (currentMovieId == forId && !subsUserOff && subtitleOrchestrator.state.value is AutoSubtitleState.Off &&
                            !exoPlayer.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT)
                        ) enableAutoSubtitles(silent = true)
                    }
                }
                // «Субтитры по умолчанию»: если плеер сам ничего не выбрал — берём лучшую дорожку (один раз на загрузку).
                if (subtitlePrefs.getShowByDefault() && !subsUserOff && !subsAutoPicked &&
                    subtitles.isNotEmpty() && subtitles.none { it.isSelected }
                ) {
                    subsAutoPicked = true
                    selectSubtitleTrack(autoPickSubtitle(subtitles))
                }
                // «Готовые + авто»: готовых субтитров нет совсем — через пару секунд запускаем автосубтитры
                // (один раз на загрузку; не для эфира и не после ручного «Выключить»).
                if (subtitlePrefs.getShowByDefault() && subtitlePrefs.getAutoGenerate() && !subsUserOff && !subsAutoGenTried &&
                    subtitles.isEmpty() && externalSubtitleUrl == null && currentMovieId.isNotEmpty() && !currentMovieId.startsWith("ch_") &&
                    tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO || it.type == C.TRACK_TYPE_VIDEO }
                ) {
                    subsAutoGenTried = true
                    val forId = currentMovieId
                    viewModelScope.launch {
                        delay(2_000)
                        if (currentMovieId == forId && !subsUserOff && subtitleOrchestrator.state.value is AutoSubtitleState.Off &&
                            !exoPlayer.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT)
                        ) enableAutoSubtitles(silent = true)
                    }
                }
                _uiState.value = current.copy(
                    // Одна дорожка — выбирать не из чего: список пуст, меню покажет «Только одна дорожка».
                    audioTracks = if (audio.size > 1) audio else emptyList(),
                    subtitleTracks = subtitles,
                    subtitlesEnabled = tracks.isTypeSelected(C.TRACK_TYPE_TEXT)
                )
            }
        })
    }

    /**
     * Раньше error.message от ExoPlayer часто был неинформативным техническим
     * текстом. HttpDataSource.InvalidResponseCodeException внутри cause-цепочки
     * содержит реальный HTTP-код ответа сервера — вытаскиваем его явно, чтобы
     * в UI было видно "HTTP 404", а не общее "ошибка воспроизведения".
     *
     * Раунд 2 (реальный репорт с телефона: "Source error" при попытке
     * воспроизвести веб-архив) — если HttpDataSource.InvalidResponseCodeException
     * НЕТ в цепочке причин, значит до сервера дело вообще не дошло (ответ
     * не пришёл), и голое error.message ExoPlayer в таком случае обычно
     * буквально "Source error"/"Player error" — само по себе бесполезно.
     * PlaybackException.errorCodeName — встроенная в Media3 более
     * конкретная диагностика именно на этот случай (например
     * ERROR_CODE_IO_DNS_FAILED / ERROR_CODE_IO_NETWORK_CONNECTION_FAILED /
     * ERROR_CODE_IO_CONNECTION_TIMEOUT) — показываем его вместо голого
     * message, не теряя message как дополнение.
     */
    private fun describePlaybackError(error: PlaybackException): String {
        val httpCause = generateSequence(error as Throwable) { it.cause }
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
            .firstOrNull()
        return if (httpCause != null) {
            "Сервер вернул HTTP ${httpCause.responseCode} — ссылка недоступна"
        } else {
            "Ошибка воспроизведения: ${error.errorCodeName} (${error.message ?: "нет деталей"})"
        }
    }

    // Финальный повтор ТОГО ЖЕ URL с небольшой задержкой — на случай, если
    // сбой был секундным (сеть моргнула, а не действительно недоступна).
    // Один раз, не больше (MAX_GENERIC_RETRY_ATTEMPTS) — иначе при реально
    // недоступном источнике пользователь просто ждал бы дольше того же
    // результата, вместо того чтобы сразу увидеть ошибку.
    private fun isFlakyNow(): Boolean = currentMovieId.startsWith("ch_") && flaky.isFlaky(currentMovieId)
    // «Капризные» каналы (после сбоя уже возвращались) повторяем настойчивее: +5 попыток и более длинные паузы.
    private fun maxLiveRetries(hasFallback: Boolean) =
        (if (hasFallback) MAX_LIVE_RETRY_WITH_FALLBACK else MAX_LIVE_RETRY_ATTEMPTS) + (if (isFlakyNow()) FLAKY_EXTRA_RETRIES else 0)

    private fun isLiveNow() = currentMovieId.startsWith("ch_") && (_uiState.value as? PlayerUiState.Ready)?.isCatchup != true

    /** Заводим отсчёт «стабильной игры»: 45 с, в которые плеер реально играл, — и счётчики повторов обнуляются. */
    private fun armStableReset() {
        if (stableJob?.isActive == true) return
        stableJob = viewModelScope.launch {
            var played = 0L
            while (played < STABLE_PLAY_MS) {
                delay(5_000L)
                if (exoPlayer.isPlaying) played += 5_000L
            }
            genericRetryAttempts = 0; behindLiveAttempts = 0
            liveRecoveryAttempts = 0
            stallRecoveries = 0
        }
    }

    private fun disarmStableReset() { stableJob?.cancel(); stableJob = null }

    /**
     * Картинка встала без ошибки (см. StallWatchdog). Лесенка, пока поток не отыграет стабильно:
     * 1) перезапуск того же потока; 2) другой источник (если он есть); 3) качество ниже (потолок 720p, затем 480p);
     * дальше — снова другой источник или перезапуск. Каждый шаг пишется в журнал («Плеер»).
     */
    private fun onStreamStalled(frozenMs: Long, buffering: Boolean) {
        val current = _uiState.value as? PlayerUiState.Ready ?: return
        disarmStableReset()
        val n = ++stallRecoveries
        val live = isLiveNow()
        val resume = if (live) 0L else exoPlayer.currentPosition
        val idx = current.variants.indexOf(current.currentVariant)
        val canSwitch = current.variants.size > 1
        val what = if (buffering) "подгрузка не заканчивается" else "картинка встала"
        // Потолок качества: от текущего размера вниз на ступень; null — ниже некуда.
        val h = exoPlayer.videoSize.height.takeIf { it > 0 } ?: 1080
        val cap: Pair<Int, Int>? = when { h > 720 -> 1280 to 720; h > 480 -> 854 to 480; else -> null }
        val step = when {
            n == 1 -> 1
            n == 2 -> if (canSwitch) 2 else if (cap != null) 3 else 1
            n == 3 -> if (cap != null) 3 else if (canSwitch) 2 else 1
            else -> if (canSwitch) 2 else 1
        }
        when (step) {
            2 -> {
                val target = current.variants[(idx + 1) % current.variants.size]
                AppLog.w("Плеер", "Зависание №$n ($what ${frozenMs / 1000} с): переключаюсь на источник ${current.variants.indexOf(target) + 1} из ${current.variants.size}")
                showStatus("Картинка встала — пробую другой источник", PlayerStatusKind.WARN, autoClearMs = 6_000L)
                _uiState.value = current.copy(currentVariant = target)
                playVariant(target, resume)
            }
            3 -> {
                val (w, hh) = cap!!
                stallCapApplied = true
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon().setMaxVideoSize(w, hh).build()
                AppLog.w("Плеер", "Зависание №$n ($what ${frozenMs / 1000} с): прошу у потока качество не выше ${hh}p")
                showStatus("Картинка встала — понижаю качество до ${hh}p", PlayerStatusKind.WARN, autoClearMs = 6_000L)
                playVariant(current.currentVariant, resume)
            }
            else -> {
                AppLog.w("Плеер", "Зависание №$n ($what ${frozenMs / 1000} с): перезапускаю поток")
                showStatus("Картинка встала — перезапускаю поток", PlayerStatusKind.WARN, autoClearMs = 6_000L)
                playVariant(current.currentVariant, resume)
            }
        }
    }

    private fun retryOrShowError(error: PlaybackException, current: PlayerUiState.Ready, resumePosition: Long) {
        val isLive = currentMovieId.startsWith("ch_") && !current.isCatchup
        val hasFallback = current.variants.indexOf(current.currentVariant).let { current.variants.getOrNull(it + 1) != null }
        val limit = if (isLive) maxLiveRetries(hasFallback) else MAX_GENERIC_RETRY_ATTEMPTS
        if (genericRetryAttempts < limit) {
            genericRetryAttempts++
            // Пауза растёт: 1,5 с → 3 с → 4,5 с (для обычного видео повтор один — 1,5 с).
            val flakyChannel = isLive && isFlakyNow()
            val pause = if (flakyChannel) minOf(2_000L * genericRetryAttempts, 15_000L) else GENERIC_RETRY_DELAY_MS * genericRetryAttempts
            AppLog.w("Плеер", "Повтор $genericRetryAttempts из $limit через ${pause} мс" + (if (flakyChannel) " (капризный канал)" else ""))
            showStatus(
                (if (flakyChannel) "Канал капризный — повтор" else "Нет связи с источником — повтор") + " $genericRetryAttempts из $limit…",
                PlayerStatusKind.WARN, clearOnPlay = true
            )
            retryJob?.cancel()
            retryJob = viewModelScope.launch {
                delay(pause)
                playVariant(current.currentVariant, resumePosition)
            }
        } else {
            showFinalError(error, currentMovieId, current.currentVariant.url)
        }
    }

    private fun canRecoverLive(): Boolean =
        liveRecoveryStartedAt == 0L || System.currentTimeMillis() - liveRecoveryStartedAt < LIVE_RECOVERY_WINDOW_MS

    /** Повтор эфира с живым отсчётом на плашке. Несколько источников — следующий по кругу, один — тот же. */
    private fun startLiveRecovery(current: PlayerUiState.Ready, httpStatus: Int?) {
        if (liveRecoveryStartedAt == 0L) liveRecoveryStartedAt = System.currentTimeMillis()
        val n = liveRecoveryAttempts++
        val delayMs = LIVE_RECOVERY_DELAYS_MS.getOrElse(n) { LIVE_RECOVERY_REPEAT_MS }
        val idx = current.variants.indexOf(current.currentVariant)
        val target = if (current.variants.size > 1) current.variants[(idx + 1) % current.variants.size] else current.currentVariant
        val codeText = httpStatus?.let { " (HTTP $it)" } ?: ""
        AppLog.w("Плеер", "Эфир временно недоступен$codeText — повтор №${n + 1} через ${delayMs / 1000} с" +
            (if (target != current.currentVariant) ", источник ${current.variants.indexOf(target) + 1} из ${current.variants.size}" else ""))
        retryJob?.cancel()
        liveRecoveryJob?.cancel()
        liveRecoveryJob = viewModelScope.launch {
            var left = (delayMs + 999) / 1000
            while (left > 0) {
                showStatus("Канал временно недоступен$codeText — повтор через $left с", PlayerStatusKind.WARN, clearOnPlay = true)
                delay(1000L)
                left--
            }
            showStatus("Подключаюсь к каналу заново…", PlayerStatusKind.WARN, clearOnPlay = true)
            if (target != current.currentVariant) {
                (_uiState.value as? PlayerUiState.Ready)?.let { _uiState.value = it.copy(currentVariant = target) }
            }
            playVariant(target, 0L)
        }
    }

    private val audioRecoveryTried = mutableSetOf<String>()
    private var audioFailText: String? = null

    /** Ошибка звукового тракта: декодер звука или AudioTrack (а не видео и не сеть). */
    private fun isAudioFailure(error: PlaybackException): Boolean {
        val code = error.errorCode
        if (code == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED || code == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED) return true
        val mime = (error as? androidx.media3.exoplayer.ExoPlaybackException)?.rendererFormat?.sampleMimeType ?: return false
        val decoderCode = code == PlaybackException.ERROR_CODE_DECODING_FAILED || code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
            code == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES || code == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
        return decoderCode && mime.startsWith("audio/")
    }

    private fun recoverFromAudioFailure(error: PlaybackException, current: PlayerUiState.Ready) {
        AppLog.w("Звук", "Сбой звука (${error.errorCodeName}) — пробую продолжить: ${currentTitle.ifBlank { currentMovieId }}")
        val alt = current.audioTracks.firstOrNull { !it.isSelected }
        if (alt != null) {
            selectAudioTrack(alt)
            showStatus("Звук не заработал — включена другая дорожка: ${alt.label}", PlayerStatusKind.WARN, autoClearMs = 7_000L)
        } else {
            audioFailText = "Звук этого потока не воспроизводится (${error.errorCodeName}) — видео идёт без звука"
            _audioIssue.value = audioFailText
            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
            showStatus("Звук недоступен — видео идёт без звука", PlayerStatusKind.WARN, autoClearMs = 8_000L)
        }
        exoPlayer.prepare()
        exoPlayer.play()
    }

    private class DecoderIssue(val width: Int, val height: Int, val mime: String?)

    /** Ошибка именно видеодекодера (не звука): не тянет разрешение/кодек. Иначе null — прежнее поведение. */
    private fun decoderIssueOf(error: PlaybackException): DecoderIssue? {
        val code = error.errorCode
        val isDecoderCode = code == PlaybackException.ERROR_CODE_DECODING_FAILED ||
            code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
            code == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
            code == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
        if (!isDecoderCode) return null
        val format = (error as? androidx.media3.exoplayer.ExoPlaybackException)?.rendererFormat
        val mime = format?.sampleMimeType
        if (mime != null && !mime.startsWith("video/")) return null
        return DecoderIssue(format?.width ?: -1, format?.height ?: -1, mime)
    }

    /** Имя упавшего декодера из текста исключения Media3 («Decoder failed: OMX.MTK.VIDEO.DECODER.AVC»). */
    private fun failedDecoderName(error: PlaybackException): String? =
        generateSequence(error as Throwable) { it.cause }
            .mapNotNull { it.message }
            .firstOrNull { it.startsWith("Decoder failed: ") }
            ?.removePrefix("Decoder failed: ")?.trim()?.takeIf { it.isNotEmpty() }

    private fun isSoftwareDecoderName(name: String): Boolean =
        name.startsWith("OMX.google.") || name.startsWith("c2.android.") || name.startsWith("c2.google.")

    private fun toastLong(text: String) {
        android.widget.Toast.makeText(getApplication<Application>(), text, android.widget.Toast.LENGTH_LONG).show()
    }

    private fun fallbackOnDecoderIssue(error: PlaybackException, current: PlayerUiState.Ready, issue: DecoderIssue) {
        val url = current.currentVariant.url
        val res = if (issue.width > 0 && issue.height > 0) "${issue.width}×${issue.height}" else "?"
        // Программный декодер тянет лишь небольшое видео. Крупное (больше 1280×720) на слабой приставке упирается в
        // процессор до зависания и перезагрузки — его программным декодером не включаем никогда.
        val tooBigForSoftware = issue.width > 1280 || issue.height > 720
        // 1а) Крупное видео: просим у потока более скромную версию (у HLS обычно несколько качеств в одном потоке),
        //     сначала не выше 1080p, затем не выше 720p; аппаратный декодер справляется с ними заметно легче.
        if (tooBigForSoftware && url !in capTriedUrls) {
            capTriedUrls += url
            val cap = if (issue.width > 1920 || issue.height > 1080) 1920 to 1080 else 1280 to 720
            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
                .setMaxVideoSize(cap.first, cap.second).build()
            genericRetryAttempts = 0
            behindLiveAttempts = 0
            AppLog.w("Плеер", "Декодер приставки не тянет видео $res — запрашиваю у потока версию не выше ${cap.first}×${cap.second}")
            showStatus("Видео $res не тянет устройство — выбираю качество ниже", PlayerStatusKind.WARN, autoClearMs = 6_000L)
            playVariant(current.currentVariant, 0L)
            return
        }
        // 1) Тот же поток, но другим декодером из системного списка (после аппаратного — программный; только для небольшого видео).
        if (!tooBigForSoftware && url !in decoderTriedUrls) {
            decoderTriedUrls += url
            val infos = runCatching {
                androidx.media3.exoplayer.mediacodec.MediaCodecUtil
                    .getDecoderInfos(issue.mime ?: MimeTypes.VIDEO_H264, false, false).map { it.name }
            }.getOrDefault(emptyList())
            val failed = failedDecoderName(error) ?: infos.firstOrNull { !isSoftwareDecoderName(it) }
            val alternatives = infos.filter { it != failed && it !in badVideoDecoders }
            // Если упал уже программный декодер — менять нечего.
            if (failed != null && !isSoftwareDecoderName(failed) && alternatives.isNotEmpty()) {
                badVideoDecoders += failed
                softwareVideoKeys += streamKey(url)
                pendingSoftwareKey = streamKey(url)
                genericRetryAttempts = 0
                behindLiveAttempts = 0
                AppLog.w("Плеер", "Декодер $failed не тянет видео $res — перезапускаю поток другим декодером (${alternatives.first()})")
                toastLong("Декодер приставки не тянет $res — включён программный, возможны подтормаживания")
                showStatus("Видео $res: включён программный декодер, возможны подтормаживания", PlayerStatusKind.WARN, autoClearMs = 7_000L)
                playVariant(current.currentVariant, 0L)
                return
            }
        }
        if (tooBigForSoftware) decoderTriedUrls += url
        // 2) Другой поток ЭТОГО ЖЕ канала (потоки с «4K/UHD» в названии — в самый конец).
        val other = current.variants
            .filter { it.url !in decoderTriedUrls && it.url != url }
            .sortedBy { if (com.platinum.ott.data.repository.ChannelNameParts.parse(it.quality).quality == "4K") 1 else 0 }
            .firstOrNull()
        if (other != null) {
            genericRetryAttempts = 0
            behindLiveAttempts = 0
            AppLog.w("Плеер", "Видео $res не воспроизводится — пробую другой поток этого канала")
            showStatus("Видео $res не тянет устройство — другой поток этого канала", PlayerStatusKind.WARN, autoClearMs = 6_000L)
            playVariant(other, 0L)
            _uiState.value = current.copy(currentVariant = other)
            return
        }
        // 3) Совсем не вышло — понятная причина вместо голого DECODING_FAILED.
        val urlInfo = " | url: ${AppLog.maskUrl(url)}"
        val text = AppLog.maskSecrets(
            "Не удалось показать видео $res: аппаратный декодер устройства не тянет такое видео" +
                (if (tooBigForSoftware) ", а программный для него слишком слаб (его не включаем, чтобы не зависла приставка). " else ", программный тоже не справился. ") +
                "${error.errorCodeName} (id: $currentMovieId)$urlInfo"
        )
        AppLog.e("Плеер", "Показана ошибка: $text")
        clearStatus()
        _uiState.value = PlayerUiState.Error(text)
    }

    private fun showFinalError(error: PlaybackException, movieId: String, url: String?) {
        // movieId и ссылка остаются в тексте — по ним видно, что именно не открылось, — но секреты закрыты:
        // у Xtream в ссылке логин и пароль (/live/логин/пароль/id), у других — токены в query. Раньше полная ссылка
        // попадала на экран, скриншоты и в чат вместе с логом.
        val urlInfo = url?.let { " | url: ${AppLog.maskUrl(it)}" } ?: ""
        val text = AppLog.maskSecrets("${describePlaybackError(error)} (id: $movieId)$urlInfo")
        AppLog.e("Плеер", "Показана ошибка: $text")
        clearStatus()
        _uiState.value = PlayerUiState.Error(text)
    }

    fun togglePlayPause() { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() }
    fun seekForward() {
        val target = exoPlayer.currentPosition + 10_000
        val duration = exoPlayer.duration
        exoPlayer.seekTo(if (duration > 0) target.coerceAtMost(duration) else target)
    }
    fun seekBackward() { exoPlayer.seekTo((exoPlayer.currentPosition - 10_000).coerceAtLeast(0)) }
    /** Перемотка на произвольный шаг (ускоряющаяся перемотка при удержании Влево/Вправо): + вперёд, − назад. */
    fun seekBy(deltaMs: Long) {
        val duration = exoPlayer.duration
        val target = exoPlayer.currentPosition + deltaMs
        exoPlayer.seekTo(
            if (duration > 0) target.coerceIn(0L, duration) else target.coerceAtLeast(0L)
        )
    }
    // Нужен для перетаскивания слайдера прогресса на телефоне — на TV его
    // не было, там перемотка только шагами по 10с с пульта.
    fun seekTo(positionMs: Long) {
        val duration = exoPlayer.duration
        exoPlayer.seekTo(if (duration > 0) positionMs.coerceIn(0, duration) else positionMs.coerceAtLeast(0))
    }

    private var pendingDirect: DirectPlayRequest? = null

    /** Вызывается ДО loadMovie("ext_direct…") — кладёт запрос, который loadMovie затем запустит. */
    fun prepareDirect(request: DirectPlayRequest) { pendingDirect = request }

    // ---- Внешний плеер: список серий, история, предзагрузка следующей ----
    private val externalStore = ExternalHistoryStore(application)
    private var extEntries: List<ExternalEntry> = emptyList()
    private var extIndex = -1
    private var extCardTitle: String = ""
    private var extSeriesId: String? = null
    private var extDialect: String = "view"
    private var extEnded = false
    private var prefetchJob: Job? = null
    private var currentHistoryTitle: String? = null

    /** Запуск или продолжение из истории: «ext_direct…» — свежий запрос, «exth_…» — файл из списка/истории. */
    private fun loadExternal(movieId: String) {
        var explicitStart: Long? = null
        var enrichFor: DirectPlayRequest? = null
        if (movieId.startsWith(EXTERNAL_PLAYER_ID_PREFIX)) {
            val request = pendingDirect
            if (request == null) { _uiState.value = PlayerUiState.Error("Нет ссылки для воспроизведения"); return }
            setupExternalSession(request)
            explicitStart = request.startPositionMs
            if (request.playlist.size <= 1) enrichFor = request
        } else {
            if (extEntries.none { it.id == movieId }) {
                val stored = externalStore.findByItem(movieId)
                if (stored == null) {
                    _uiState.value = PlayerUiState.Error("Ссылка из истории недоступна: откройте видео заново из приложения-источника")
                    return
                }
                restoreExternalSession(stored)
            }
            extIndex = extEntries.indexOfFirst { it.id == movieId }
        }
        playExternalIndex(extIndex, explicitStart)
        enrichFor?.let { enrichFromTorrServe(it) }
    }

    /** Сообщения для экрана вызывающей активити (тост): например, «TorrServe не отдал список файлов». */
    val externalNotice = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /**
     * Приложение-источник прислало одну ссылку без списка серий. Если это поток TorrServe — спрашиваем у него
     * список файлов торрента и подставляем: появляется окно «Серии», кнопки «Предыдущая/Следующая» и автопереход.
     * Воспроизведение при этом не прерывается: текущий файл остаётся тем же (тот же id и ссылка).
     */
    private fun enrichFromTorrServe(request: DirectPlayRequest) {
        val ref = com.platinum.ott.external.TorrServePlaylist.parseStreamUrl(request.url) ?: return
        viewModelScope.launch {
            val entries = withContext(Dispatchers.IO) { com.platinum.ott.external.TorrServePlaylist.fetch(ref, request.headers) }
            if (entries == null) {
                externalNotice.tryEmit("Zenith: TorrServe не отдал список серий (сервер недоступен или не поддерживает плейлист)")
                return@launch
            }
            if (entries.size < 2) return@launch
            val cur = extEntries.getOrNull(extIndex) ?: return@launch
            if (cur.id != ExternalHistoryStore.itemId(request.url)) return@launch // за это время открыли другой файл
            val idx = entries.indexOfFirst { it.index == ref.index }
            if (idx < 0) return@launch
            val items = entries.mapIndexed { i, e ->
                if (i == idx) cur.item.copy(
                    label = e.name, season = e.season ?: cur.item.season, episode = e.episode ?: cur.item.episode,
                ) else DirectPlayItem(
                    url = e.url, title = request.title, label = e.name, headers = request.headers,
                    season = e.season, episode = e.episode,
                )
            }
            var ids = items.map { ExternalHistoryStore.itemId(it.url) }
            if (ids.distinct().size != ids.size) ids = ids.mapIndexed { i, id -> if (ids.count { it == id } > 1) "${id}_$i" else id }
            // Текущий файл сохраняет прежний id — история и позиция не «теряются».
            ids = ids.toMutableList().also { it[idx] = cur.id }
            extEntries = items.mapIndexed { i, it -> ExternalEntry(ids[i], it) }
            extIndex = idx
            val key = ExternalHistoryStore.playlistKey(ids)
            extSeriesId = ExternalHistoryStore.SERIES_PREFIX + key
            currentSeriesId = extSeriesId
            currentHistoryTitle = "$extCardTitle — ${episodeDisplayTitle(items[idx].label, extCardTitle, items[idx].episode ?: (idx + 1))}"
            val stored = ExternalStoredPlaylist(
                key = key, cardTitle = extCardTitle,
                items = extEntries.map {
                    ExternalStoredItem(it.id, it.item.url, it.item.title, it.item.label, it.item.headers, it.item.subtitleUrl, it.item.startPositionMs ?: 0L)
                },
            )
            launch(Dispatchers.IO) { externalStore.remember(stored) }
            val previous = extEntries.getOrNull(idx - 1)
            val next = extEntries.getOrNull(idx + 1)
            fun labelOf(e: ExternalEntry, i: Int) = episodeDisplayTitle(e.item.label, extCardTitle, e.item.episode ?: (i + 1))
            (_uiState.value as? PlayerUiState.Ready)?.let { r ->
                _uiState.value = r.copy(
                    nextEpisodeId = next?.id, previousEpisodeId = previous?.id,
                    nextEpisodeTitle = next?.let { labelOf(it, idx + 1) },
                    previousEpisodeTitle = previous?.let { labelOf(it, idx - 1) },
                    seriesId = extSeriesId,
                )
            }
            startPrefetch()
        }
    }

    private fun setupExternalSession(request: DirectPlayRequest) {
        val base: List<DirectPlayItem> = if (request.playlist.size > 1) request.playlist else listOf(
            DirectPlayItem(
                url = request.url, title = request.title, label = request.title, headers = request.headers,
                subtitleUrl = request.subtitleUrl, startPositionMs = request.startPositionMs,
            )
        )
        val start = request.startIndex.coerceIn(0, base.size - 1)
        val items = base.toMutableList()
        // Субтитры и заголовки запроса относятся к стартовому файлу.
        items[start] = items[start].copy(
            subtitleUrl = items[start].subtitleUrl ?: request.subtitleUrl,
            headers = if (items[start].headers.isEmpty()) request.headers else items[start].headers,
        )
        var ids = items.map { ExternalHistoryStore.itemId(it.url) }
        if (ids.distinct().size != ids.size) ids = ids.mapIndexed { i, id -> if (ids.count { it == id } > 1) "${id}_$i" else id }
        extEntries = items.mapIndexed { i, it -> ExternalEntry(ids[i], it) }
        extIndex = start
        extCardTitle = request.title
        extDialect = request.dialect
        val key = if (items.size > 1) ExternalHistoryStore.playlistKey(ids) else ids[0]
        extSeriesId = if (items.size > 1) ExternalHistoryStore.SERIES_PREFIX + key else null
        val stored = ExternalStoredPlaylist(
            key = key, cardTitle = request.title,
            items = extEntries.map {
                ExternalStoredItem(it.id, it.item.url, it.item.title, it.item.label, it.item.headers, it.item.subtitleUrl, it.item.startPositionMs ?: 0L)
            },
        )
        viewModelScope.launch(Dispatchers.IO) { externalStore.remember(stored) }
    }

    private fun restoreExternalSession(stored: ExternalStoredPlaylist) {
        extEntries = stored.items.map {
            ExternalEntry(it.id, DirectPlayItem(it.url, it.title, it.label, it.headers, it.subtitleUrl, it.startPositionMs.takeIf { p -> p > 0 }))
        }
        extCardTitle = stored.cardTitle
        extDialect = "view"
        extSeriesId = if (stored.items.size > 1) ExternalHistoryStore.SERIES_PREFIX + stored.key else null
    }

    private fun playExternalIndex(index: Int, explicitStartMs: Long?) {
        val entry = extEntries.getOrNull(index) ?: return
        autoNextJob?.cancel(); autoNextJob = null; _autoNext.value = null
        prefetchJob?.cancel()
        historyAutosaveJob?.cancel()
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.value = PlayerUiState.Loading
            try {
                // Прогресс предыдущего файла досохраняем ДО смены полей (при первом запуске id пустой — ничего не пишется).
                runCatching { saveHistoryNow() }
                archiveMirrorAttempts = 0
                genericRetryAttempts = 0
                triedArchiveHosts.clear()
                exoPlayer.playbackParameters = androidx.media3.common.PlaybackParameters.DEFAULT
                extIndex = index
                extEnded = false
                currentMovieId = entry.id
                currentTitle = extCardTitle.ifBlank { entry.item.title }
                currentYear = 0
                currentPoster = null
                currentSeriesId = extSeriesId
                val label = entry.item.label
                currentHistoryTitle = if (extEntries.size > 1 && label.isNotBlank() && !label.equals(currentTitle, ignoreCase = true))
                    "$currentTitle — ${episodeDisplayTitle(label, currentTitle, entry.item.episode ?: (index + 1))}" else currentTitle
                subtitleOrchestrator.stop()

                // Где продолжить: что явно передало приложение-источник; иначе наша история (доделанное — сначала); иначе позиция из списка.
                val history = watchHistory.getByContentId(entry.id)
                val start = when {
                    explicitStartMs != null -> explicitStartMs
                    history != null -> if (history.completed) 0L else history.positionMs
                    else -> entry.item.startPositionMs ?: 0L
                }.let { if (it < 5_000L) 0L else it }

                val variant = StreamVariant("Ссылка", entry.item.url, "Внешний", entry.item.headers)
                externalSubtitleUrl = entry.item.subtitleUrl
                externalSubtitleLanguage = "ru"
                externalSubtitleMimeType = if (entry.item.subtitleUrl?.substringBefore('?')?.endsWith(".vtt", ignoreCase = true) == true)
                    MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
                applySubtitleDefault(forceOn = entry.item.subtitleUrl != null)
                playVariant(variant, start)

                val previous = extEntries.getOrNull(index - 1)
                val next = extEntries.getOrNull(index + 1)
                fun labelOf(e: ExternalEntry, i: Int) = episodeDisplayTitle(e.item.label, currentTitle, e.item.episode ?: (i + 1))
                _uiState.value = PlayerUiState.Ready(
                    listOf(variant), variant, currentTitle,
                    nextEpisodeId = next?.id, previousEpisodeId = previous?.id,
                    nextEpisodeTitle = next?.let { labelOf(it, index + 1) },
                    previousEpisodeTitle = previous?.let { labelOf(it, index - 1) },
                    seriesId = extSeriesId,
                )
                startHistoryAutosave()
                startPrefetch()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) { _uiState.value = PlayerUiState.Error(e.message ?: "Ошибка") }
        }
    }

    /** Список серий для окна «Серии» в плеере (ту же модель, что и у каталога). */
    private fun externalEpisodeList(): List<com.platinum.ott.domain.model.Movie> = extEntries.mapIndexed { i, e ->
        val number = e.item.episode ?: (i + 1)
        com.platinum.ott.domain.model.Movie(
            id = e.id, year = 0,
            title = episodeDisplayTitle(e.item.label, extCardTitle, number),
            poster = "", seriesId = extSeriesId, seriesTitle = extCardTitle,
            seasonNumber = e.item.season, episodeNumber = number,
        )
    }

    /**
     * За полторы минуты до конца серии «прогреваем» следующую: запрашиваем первый мегабайт. TorrServe при этом
     * заранее подключается к раздаче и начинает качать, так что следующая серия стартует без долгого ожидания.
     */
    private fun startPrefetch() {
        val next = extEntries.getOrNull(extIndex + 1) ?: return
        prefetchJob = viewModelScope.launch {
            while (true) {
                delay(5_000)
                val duration = exoPlayer.duration
                val position = exoPlayer.currentPosition
                if (duration > 0 && (duration - position <= 90_000L || position.toFloat() / duration >= 0.92f)) break
            }
            withContext(Dispatchers.IO) { warmUp(next.item) }
        }
    }

    private fun warmUp(item: DirectPlayItem) {
        try {
            val builder = okhttp3.Request.Builder().url(item.url).header("Range", "bytes=0-1048575")
            (defaultHeaders + item.headers).forEach { (k, v) -> if (!k.equals("Range", ignoreCase = true)) builder.header(k, v) }
            mediaHttpClient.newCall(builder.build()).execute().use { response ->
                val stream = response.body?.byteStream() ?: return
                val buffer = ByteArray(16 * 1024)
                var left = 1_048_576
                while (left > 0) {
                    val n = stream.read(buffer, 0, minOf(buffer.size, left))
                    if (n <= 0) break
                    left -= n
                }
            }
        } catch (_: Exception) { /* прогрев необязателен */ }
    }

    /** Ответ вызвавшему приложению: где остановились. null — это не внешний запуск. */
    fun externalResult(): ExternalResult? {
        val entry = extEntries.getOrNull(extIndex) ?: return null
        val duration = exoPlayer.duration.takeIf { it > 0 } ?: 0L
        val position = exoPlayer.currentPosition.coerceAtLeast(0L)
        val completed = extEnded || (duration > 0 && position >= duration - 1_500L)
        return ExternalResult(entry.item.url, extIndex, if (completed) duration else position, duration, completed, extDialect)
    }

    /** Перед закрытием экрана: пауза (она же досохраняет историю). */
    fun stopForExit() {
        bufferingMonitor.finish(); stallWatchdog.stop(); disarmStableReset()
        loadJob?.cancel(); liveRecoveryJob?.cancel(); retryJob?.cancel(); bufferingJob?.cancel()
        exoPlayer.pause()
        com.platinum.ott.core.PlaybackGate.clear()
    }

    private var loadJob: Job? = null

    // ---- Диагностика тяжёлого видео: после зависания/перезагрузки приставки в журнале остаётся, что играло ----
    private var lastVideoDecoder: String? = null
    init {
        exoPlayer.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long
            ) { lastVideoDecoder = decoderName }

            override fun onVideoInputFormatChanged(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                format: androidx.media3.common.Format,
                decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?
            ) {
                runCatching {
                    val name = lastVideoDecoder
                    val software = name != null && isSoftwareDecoderName(name)
                    val am = getApplication<Application>().getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                    val mi = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
                    val rt = Runtime.getRuntime()
                    val text = "Видео ${format.width}×${format.height} ${format.sampleMimeType?.removePrefix("video/") ?: "?"}" +
                        (if (format.frameRate > 0f) " ${format.frameRate.toInt()} к/с" else "") +
                        (if (format.bitrate > 0) " ~${format.bitrate / 100_000 / 10.0} Мбит/с" else "") +
                        " | декодер ${name ?: "?"} (${if (software) "ПРОГРАММНЫЙ" else "аппаратный"})" +
                        " | буфер до ${bufferCapBytes / (1024 * 1024)} МБ | ОЗУ свободно ${mi.availMem / (1024 * 1024)} из ${mi.totalMem / (1024 * 1024)} МБ" +
                        " | куча ${(rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)} МБ"
                    val heavy = format.width > 1280 || format.height > 720
                    if (software && heavy) AppLog.w("Плеер", text) else AppLog.i("Плеер", text)
                }
            }
        })
    }

    // ---- Приложение ушло в фон: «Домой», другое приложение, экран/ТВ погас ---------------------------------------
    // Раньше плеер об этом не знал: поток продолжал играть и качаться «в никуда» (приставка держит аппаратный декодер
    // и сеть, звук идёт при чёрном экране), а процесс без экрана система закрывала сигналом (reason=2 в журнале).
    // Теперь эфир останавливается (при возврате запускается заново с того же варианта), фильм/серия ставится на паузу
    // с сохранением места.
    private var startedActivities = 1   // плеер создаётся, пока экран на виду
    private var liveResumeVariant: StreamVariant? = null
    private var reloadOnReturn: String? = null
    private val appVisibility = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: android.app.Activity) {
            startedActivities++
            if (startedActivities == 1) onAppForeground()
        }
        override fun onActivityStopped(activity: android.app.Activity) {
            startedActivities = (startedActivities - 1).coerceAtLeast(0)
            if (startedActivities == 0) onAppBackground()
        }
        override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {}
        override fun onActivityResumed(activity: android.app.Activity) {}
        override fun onActivityPaused(activity: android.app.Activity) {}
        override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {}
        override fun onActivityDestroyed(activity: android.app.Activity) {}
    }
    init { getApplication<Application>().registerActivityLifecycleCallbacks(appVisibility) }

    private fun onAppBackground() {
        if (currentMovieId.isEmpty()) return
        historyAutosaveJob?.cancel()
        val ready = _uiState.value as? PlayerUiState.Ready
        if (_uiState.value is PlayerUiState.Loading) {
            // Ссылка ещё ищется — не даём ей включить поток в фоне; по возвращении загрузим заново.
            loadJob?.cancel()
            reloadOnReturn = currentMovieId
            return
        }
        if (currentMovieId.startsWith("ch_") && ready != null && !ready.isCatchup) {
            liveResumeVariant = ready.currentVariant
            bufferingMonitor.finish()
            liveRecoveryJob?.cancel(); retryJob?.cancel(); bufferingJob?.cancel()
            exoPlayer.stop()
            com.platinum.ott.core.PlaybackGate.clear()
        } else {
            exoPlayer.pause()
        }
    }

    private fun onAppForeground() {
        reloadOnReturn?.let { id -> reloadOnReturn = null; loadMovie(id); return }
        val ready = _uiState.value as? PlayerUiState.Ready ?: return
        val live = liveResumeVariant
        liveResumeVariant = null
        if (live != null && currentMovieId.startsWith("ch_")) {
            com.platinum.ott.core.PlaybackGate.setWatching(live = true, singleSourceChannel = ready.variants.size <= 1)
            playVariant(live)
        }
        startHistoryAutosave()
    }

    fun loadMovie(movieId: String, preferredVariantUrl: String? = null, catchupStartMillis: Long? = null, catchupEndMillis: Long? = null) {
        if (movieId.startsWith(EXTERNAL_PLAYER_ID_PREFIX) || ExternalHistoryStore.isExternalId(movieId)) {
            loadExternal(movieId)
            return
        }
        currentHistoryTitle = null
        prefetchJob?.cancel()
        // Любой переход (ручной, из списка серий, автозапуск) гасит отсчёт автозапуска.
        autoNextJob?.cancel(); autoNextJob = null; _autoNext.value = null
        // Предыдущий канал — для «вернуться» (клавиша LAST на пульте или «0»): запоминаем, только когда переход
        // идёт между двумя разными каналами.
        if (movieId.startsWith("ch_") && currentMovieId.startsWith("ch_") && currentMovieId != movieId) {
            previousChannelId = currentMovieId
        }
        currentMovieId = movieId
        historyAutosaveJob?.cancel()
        // Новый фильм — попытки восстановления с предыдущего не должны
        // "донашиваться" сюда (см. поля объявления выше).
        archiveMirrorAttempts = 0
        genericRetryAttempts = 0
        disarmStableReset(); stallRecoveries = 0; stallCapApplied = false
        // Отложенные повторы прошлого канала не должны сработать на новом.
        liveRecoveryJob?.cancel(); retryJob?.cancel()
        liveRecoveryAttempts = 0; liveRecoveryStartedAt = 0L
        triedArchiveHosts.clear()
        decoderTriedUrls.clear()
        pendingSoftwareKey = null
        // Звук, отключённый после сбоя аудио на прошлом канале/серии, на новом снова включается.
        audioRecoveryTried.clear()
        audioFailText = null
        _audioIssue.value = null
        // Ограничение размера видео, поставленное из-за слабого декодера на прошлом канале, на новом не действует.
        capTriedUrls.clear()
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .clearVideoSizeConstraints().build()
        // Внешние субтитры прошлой серии не должны «прилипать» к следующей.
        externalSubtitleUrl = null
        clearStatus()
        exoPlayer.playbackParameters = androidx.media3.common.PlaybackParameters.DEFAULT
        // Прошлая загрузка (прошлый канал/серия) ещё могла искать ссылку: без отмены она заканчивала позже новой
        // и включала УЖЕ НЕНУЖНЫЙ поток поверх выбранного (быстрое листание каналов), да ещё запускала второй автосейв.
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.value = PlayerUiState.Loading
            try {
                // PROMPT_EPG.md, подзадача 5 — оба параметра приходят
                // ВМЕСТЕ или не приходят вообще (см. player/{id} route в
                // ZenithNavHost.kt), null-проверка на любой из двух
                // достаточна: обычный переход "Смотреть" их не передаёт.
                val catchupWindow = if (catchupStartMillis != null && catchupEndMillis != null) {
                    CatchupWindow(catchupStartMillis, catchupEndMillis)
                } else null
                // Данные канала грузим ПАРАЛЛЕЛЬНО со ссылками на поток (раньше — друг за другом, три запроса
                // к базе подряд до старта воспроизведения).
                val liveDeferred = if (movieId.startsWith("ch_")) async { runCatching { channelRepository.getById(movieId) }.getOrNull() } else null
                val foundVariants = getPlayableUrl.execute(movieId, catchupWindow)
                val variants = if (movieId.startsWith("ch_") && catchupWindow == null) preferRememberedSource(movieId, foundVariants) else foundVariants
                if (variants.isEmpty()) {
                    // Раньше — голое "Нет потоков", без единой зацепки, какой
                    // из трёх независимых путей получения ссылки
                    // (GetPlayableUrlUseCase: yt_/ia_ — Zenith backend + гонка
                    // плагинов; m3u_/xt_ — собственный плейлист; всё
                    // остальное — ScriptProvider-парсер) вообще сработал и
                    // почему вернул пусто — там ТРИ разные причины пустого
                    // списка с разной диагностикой, а сообщение не говорило,
                    // какая именно. Префикс movieId виден уже здесь и хотя
                    // бы сужает круг без похода в logcat.
                    // См. подробный разбор в GetPlayableUrlUseCase.kt —
                    // тот же баг с определением типа по movieId был и тут,
                    // просто для текста, а не для маршрутизации: реальный id
                    // — "<UUID источника>_m3u_N", а не голое "m3u_N",
                    // substringBefore('_') возвращал весь UUID и всегда
                    // попадал в этот else, даже когда причина была другой.
                    val reason = when {
                        movieId.startsWith("m3u_") || movieId.contains("_m3u_") ||
                            movieId.startsWith("xt_") || movieId.contains("_xt_") ->
                            "нет ссылки в собственном плейлисте (не найден элемент или пуст streamUrl — источник стоит обновить в Настройках)"
                        // Каталоги веб-архива: Archive.org напрямую, JSON-лента, дополнительные каталоги.
                        com.platinum.ott.domain.ContentIdKind.webCatalogIdOf(movieId)?.let { cid -> webCatalogStore.catalog(cid) }
                            ?.let { !it.usesZenithClassicPath } == true ->
                            "каталог «${webCatalogStore.ownerOf(movieId)?.name.orEmpty()}» не отдал ссылку на видео (у тайтла нет подходящих файлов или ссылка устарела)"
                        com.platinum.ott.domain.ContentIdKind.webCatalogIdOf(movieId) != null && webCatalogStore.ownerOf(movieId) == null ->
                            "каталог этого тайтла удалён из настроек"
                        movieId.startsWith("yt_") || movieId.contains("_yt_") ||
                            movieId.startsWith("ia_") || movieId.contains("_ia_") ->
                            "backend и подключённые плагины не нашли поток"
                        else -> "источник не вернул поток"
                    }
                    // Реальный репорт: сообщение показывало ветку "источник
                    // не вернул поток" там, где по логике prefix должен был
                    // быть "m3u" (эпизод собственного плейлиста) — то есть
                    // реальный movieId не в том формате, что ожидался.
                    // Вместо гадания вслепую — просто печатаем сам movieId,
                    // одного скриншота хватит, чтобы увидеть его формат.
                    _uiState.value = PlayerUiState.Error("Нет потоков: $reason (id: $movieId)")
                    return@launch
                }

                // Название/постер нужны для записи в историю (WatchHistoryEntity
                // хранит их денормализованно, как и FavoriteEntity) — раньше
                // PlayerViewModel вообще не знал название фильма, только id.
                // Живой канал ("ch_") — не Movie: бэкенд про него ничего не знает,
                // название и логотип берём из своей таблицы каналов. Раньше
                // запись истории получала пустое название и без логотипа.
                val movie = if (movieId.startsWith("ch_")) null else getMovie.execute(movieId).getOrNull()
                // Канал 18+/«Особый» при включённой блокировке не воспроизводим (прямая ссылка из истории/избранного).
                // getById() для заблокированного канала возвращает null — тогда уточняем причину отдельным запросом.
                val liveChannel = liveDeferred?.await()
                if (movieId.startsWith("ch_") && liveChannel == null && channelRepository.isParentalLocked(movieId)) {
                    _uiState.value = PlayerUiState.Error("Канал закрыт блокировкой 18+. Выключите её в меню каналов.")
                    return@launch
                }
                // Запоминаем канал: список «Каналы» при следующем входе поставит фокус на него.
                if (liveChannel != null) runCatching {
                    getApplication<Application>().getSharedPreferences("tv_channels", android.content.Context.MODE_PRIVATE)
                        .edit().putString("last_channel_id", movieId).apply()
                }
                currentTitle = liveChannel?.canonicalName ?: movie?.title ?: ""
                currentYear = movie?.year ?: 0
                currentPoster = liveChannel?.logo ?: movie?.poster
                currentSeriesId = movie?.seriesId
                // Новый показ — предыдущий результат/процесс автосубтитров
                // (если был) относился к другому фильму/серии.
                subtitleOrchestrator.stop()

                // "Продолжить N%" на DetailScreen показывал прогресс из истории,
                // но кнопка "Смотреть"/"Продолжить" вела в плеер без передачи
                // позиции — воспроизведение всегда начиналось с нуля, несмотря
                // на то что процент был показан честно. Теперь действительно
                // продолжает, если фильм не был досмотрен (completed == false).
                val existingHistory = if (movieId.startsWith("ch_")) null else watchHistory.getByContentId(movieId)
                // Для живого канала позиция из истории бессмысленна — всегда с «сейчас».
                val resumePositionMs = if (!movieId.startsWith("ch_") && existingHistory != null && !existingHistory.completed) existingHistory.positionMs else 0L

                val saved = qualityPrefs.getSelectedQuality()
                // Выбор озвучки/варианта в едином окне сериала
                // (SeriesEpisodesScreen.kt) приходит сюда как конкретный
                // URL — если он есть и совпадает с одним из реально
                // доступных вариантов, он приоритетнее сохранённого
                // качества по умолчанию (пользователь только что выбрал
                // осознанно, это не то же самое, что "начать как обычно").
                val preferred = variants.firstOrNull { it.url == preferredVariantUrl }
                    ?: variants.firstOrNull { it.quality == saved }
                    ?: variants.first()
                // "Макс. качество на моб." (QualityPreferences.getMaxQualityOnMobile)
                // существовал в коде с самого начала, но нигде не читался — экран
                // настроек показывал захардкоженное "720p", которое ни на что не
                // влияло. Теперь реально ограничивает СТАРТОВОЕ качество, если
                // активное соединение метровое (мобильные данные/раздача Wi-Fi),
                // не трогая ручной выбор пользователя в плеере после старта.
                val initial = capForMeteredNetwork(variants, preferred)
                // "Показывать субтитры по умолчанию" (Настройки →
                // Воспроизведение) — не даёт стопроцентной гарантии, что
                // ExoPlayer сразу выберет конкретную дорожку (это по-прежнему
                // системное поведение DefaultTrackSelector/CaptioningManager,
                // если явно не выбрать трек через selectSubtitleTrack()), но
                // явно РАЗРЕШАЕТ или ЗАПРЕЩАЕТ тип трека — реальный переключатель,
                // а не фиктивный, как было убрано из настроек раньше.
                applySubtitleDefault(forceOn = false)
                // Прямой эфир с единственным источником: пока смотрим, фоновые проверки потоков не занимают подключения.
                com.platinum.ott.core.PlaybackGate.setWatching(live = movieId.startsWith("ch_"), singleSourceChannel = variants.size <= 1)
                playVariant(initial, resumePositionMs)

                // "Следующий/предыдущий эпизод" вместо перемотки в панели
                // управления (просили заменить кнопки ±10с при просмотре
                // сериала) — раньше в проекте вообще не было понятия
                // "следующий эпизод" нигде (см. старый комментарий в
                // SettingsScreen.kt про несуществующие настройки). movie.seriesId
                // — тот же признак, что уже использует SeriesEpisodesScreen.
                var nextEpisodeId: String? = null
                var previousEpisodeId: String? = null
                var nextEpisodeTitle: String? = null
                var previousEpisodeTitle: String? = null
                if (movie?.seriesId != null) {
                    try {
                        val episodes = playlistRepository.getEpisodesForSeries(movie.seriesId)
                        val idx = episodes.indexOfFirst { it.id == movieId }
                        if (idx >= 0) {
                            val previous = episodes.getOrNull(idx - 1)
                            val next = episodes.getOrNull(idx + 1)
                            previousEpisodeId = previous?.id
                            previousEpisodeTitle = previous?.title
                            nextEpisodeId = next?.id
                            nextEpisodeTitle = next?.title
                        }
                    } catch (_: Exception) { /* не сериал/плейлист недоступен — оставляем перемотку как есть */ }
                }

                _uiState.value = PlayerUiState.Ready(
                    variants, initial, currentTitle,
                    nextEpisodeId = nextEpisodeId, previousEpisodeId = previousEpisodeId,
                    nextEpisodeTitle = nextEpisodeTitle, previousEpisodeTitle = previousEpisodeTitle,
                    seriesId = movie?.seriesId,
                    isCatchup = catchupStartMillis != null && catchupEndMillis != null
                )
                startHistoryAutosave()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) { _uiState.value = PlayerUiState.Error(e.message ?: "Ошибка") }
        }
    }

    // loadMovie() уже сохраняет позицию/переинициализирует всё нужное —
    // следующий/предыдущий эпизод переиспользуют его целиком, а не
    // отдельный облегчённый путь, чтобы история просмотра/качество/
    // субтитры вели себя одинаково что при обычном открытии, что при
    // переключении серии.
    fun playNextEpisode() {
        val id = (_uiState.value as? PlayerUiState.Ready)?.nextEpisodeId ?: return
        loadMovie(id)
    }

    fun playPreviousEpisode() {
        val id = (_uiState.value as? PlayerUiState.Ready)?.previousEpisodeId ?: return
        loadMovie(id)
    }

    /**
     * PROMPT_EPG.md, подзадача 6 (заппинг по номерам) — набор цифр на
     * пульте копится в PlayerScreen.kt (UI-таймаут ввода — забота
     * composable, не ViewModel), сюда приходит уже готовое число.
     * Тот же принцип, что и у playNextEpisode()/playPreviousEpisode() —
     * переиспользует loadMovie() целиком, не отдельный облегчённый путь.
     * Работает только поверх уже открытого живого канала (currentMovieId
     * с префиксом "ch_" — VOD/сериал таким образом не переключить, у них
     * нет понятия номера канала); канал с таким номером не найден среди
     * ПОДПИСАННЫХ (ChannelRepository.getSubscribedByNumber()) — тихо
     * ничего не делает, тот же принцип, что и остальные "не найдено —
     * просто не сработало" места в этом файле, отдельного тоста с ошибкой
     * не показываем (набор произвольных цифр мимо кассы — обычный сценарий
     * опечатки, не что-то, что нужно отдельно объяснять пользователю).
     */
    private var previousChannelId: String? = null

    /** Быстрый возврат на предыдущий канал (как «LAST» на обычном пульте); повторное нажатие возвращает обратно. */
    fun returnToPreviousChannel(): Boolean {
        val id = previousChannelId ?: return false
        if (!currentMovieId.startsWith("ch_")) return false
        switchToChannelById(id)
        return true
    }

    fun zapToChannelNumber(number: Int) {
        if (!currentMovieId.startsWith("ch_")) return
        viewModelScope.launch {
            val channel = channelRepository.getSubscribedByNumber(number) ?: return@launch
            if (channel.id != currentMovieId) loadMovie(channel.id)
            showZapBanner(channel)
        }
    }

    // РЕДИЗАЙН (заппинг стрелками вверх/вниз): Key.DirectionUp/Down раньше
    // не были ничем заняты во время просмотра живого канала (см.
    // PlayerScreen.kt) — Left/Right уже заняты перемоткой/сменой серии.
    // getAdjacentSubscribed() сам закольцовывает список — на последнем
    // канале forward=true уводит на первый, и наоборот, как на обычном ТВ.
    fun zapToNextChannel() = zap(forward = true)
    fun zapToPreviousChannel() = zap(forward = false)

    // Переключение стрелками/CH+/CH− идёт только внутри «категории переключения»: «Все каналы», «★ Избранные» или
    // группа. Она общая с экраном «Каналы» (хранится в тех же настройках, что и последняя выбранная там категория):
    // выбрали в шторке плеера — экран «Каналы» откроется в ней, и наоборот. Номером канала (zapToChannelNumber)
    // по-прежнему можно перейти на любой.
    private fun channelPrefs(): android.content.SharedPreferences {
        val app = getApplication<Application>()
        val name = if (com.platinum.ott.core.platform.isTV(app)) ChannelCategoryFilter.PREFS_TV else ChannelCategoryFilter.PREFS_PHONE
        return app.getSharedPreferences(name, android.content.Context.MODE_PRIVATE)
    }

    private val _zapCategory = MutableStateFlow(channelPrefs().getString(ChannelCategoryFilter.KEY_CATEGORY, ChannelCategoryFilter.ALL) ?: ChannelCategoryFilter.ALL)
    val zapCategory: StateFlow<String> = _zapCategory

    fun setZapCategory(raw: String) {
        if (_zapCategory.value == raw) return
        _zapCategory.value = raw
        channelPrefs().edit().putString(ChannelCategoryFilter.KEY_CATEGORY, raw).apply()
    }

    /** Избранные каналы (локально на устройстве) — читаем каждый раз: пользователь мог снять звезду. */
    fun favoriteChannelIds(): Set<String> =
        channelPrefs().getStringSet(ChannelCategoryFilter.KEY_FAVS, emptySet()).orEmpty().toSet()

    private val favoritesUseCase = sessionGraph.favoritesUseCase

    /**
     * Быстрое меню: можно ли добавить текущее в избранное. Каналы — локальный список «★ Избранные» (тот же, что
     * звезда в списке каналов); фильмы — общее «Избранное». Серии сериалов сюда не входят: у них своя папка/карточка.
     */
    fun canFavoriteCurrent(): Boolean =
        currentMovieId.isNotBlank() && (currentMovieId.startsWith("ch_") || currentSeriesId == null)

    suspend fun isCurrentFavorite(): Boolean {
        val id = currentMovieId
        if (id.isBlank()) return false
        return if (id.startsWith("ch_")) id in favoriteChannelIds()
        else runCatching { favoritesUseCase.isFavorite(id) }.getOrDefault(false)
    }

    /** Переключает избранное у текущего; возвращает короткую надпись для экрана. */
    suspend fun toggleCurrentFavorite(): String {
        val id = currentMovieId
        if (id.isBlank()) return "Нечего добавлять"
        return if (id.startsWith("ch_")) {
            val now = favoriteChannelIds()
            val added = id !in now
            channelPrefs().edit().putStringSet(ChannelCategoryFilter.KEY_FAVS, if (added) now + id else now - id).apply()
            if (added) "Канал добавлен в избранное" else "Канал убран из избранного"
        } else runCatching {
            if (favoritesUseCase.isFavorite(id)) {
                favoritesUseCase.remove(id)
                "Убрано из избранного"
            } else {
                favoritesUseCase.add(
                    com.platinum.ott.data.local.entity.FavoriteEntity(
                        contentId = id, contentType = "MOVIE", title = currentTitle, poster = currentPoster?.takeIf { it.isNotBlank() }
                    )
                )
                "Добавлено в избранное"
            }
        }.getOrElse { "Не удалось изменить избранное" }
    }

    /** Порядок категорий, заданный пользователем вручную (для чипов в шторке). */
    fun channelCategoryOrder(): List<String> = channelRepository.categoryOrder()

    /** Переставить канал при просмотре (список каналов в плеере): [viewIds] — показанный сейчас список. */
    fun reorderChannel(viewIds: List<String>, channelId: String, newIndex: Int) {
        viewModelScope.launch { runCatching { channelRepository.reorder(viewIds, channelId, newIndex) } }
    }

    private val specialStore by lazy { com.platinum.ott.data.repository.SpecialChannelsStore(getApplication<Application>()) }

    /** Личный список «Особые» — читаем каждый раз: его правят на экране «Каналы». */
    fun specialChannelIds(): Set<String> = specialStore.ids()

    private val parentalControl = sessionGraph.parentalControl

    /** Закрыта ли категория «Особые» блокировкой (тогда она и всё, что с ней связано, скрыто). */
    fun specialLocked(): Boolean = parentalControl.locked

    /**
     * Текущий канал в «Особые» / убрать из них; возвращает короткую надпись для экрана. Пока включена блокировка 18+ и
     * «Особых», категория скрыта, поэтому действие недоступно — это касается только «Особых», остальное работает всегда.
     */
    fun toggleCurrentSpecial(): String {
        val id = currentMovieId
        if (!id.startsWith("ch_")) return "«Особые» — только для каналов"
        if (parentalControl.locked) return "«Особые» скрыты блокировкой"
        val added = id !in specialStore.ids()
        specialStore.toggle(id)
        return if (added) "Канал добавлен в «Особые»" else "Канал убран из «Особых»"
    }

    // «Недавние» из окна «Каналы» — не категория для переключения CH+/CH−: считаем это «Все каналы».
    private fun effectiveZapCategory(): String = _zapCategory.value.let { if (it == "__recent__") ChannelCategoryFilter.ALL else it }

    private fun selectedCategoryFilter(): (com.platinum.ott.data.repository.ChannelUiItem) -> Boolean {
        val raw = effectiveZapCategory()
        val special = specialChannelIds()
        // «Особые» опустели (канал убрали из списка) — переключаем по всем, а не по пустоте.
        if (raw == ChannelCategoryFilter.SPECIAL && special.isEmpty()) return { true }
        return ChannelCategoryFilter.predicate(raw, favoriteChannelIds(), special)
    }

    /** Подпись для баннера: «Новости · 3 из 12». Для «Все каналы» подпись не нужна. */
    private suspend fun zapCategoryLabel(channelId: String): String? {
        val raw = effectiveZapCategory()
        if (raw == ChannelCategoryFilter.ALL) return null
        if (raw == ChannelCategoryFilter.SPECIAL && specialChannelIds().isEmpty()) return null
        // Лёгкий список (без потоков): для «3 из 12» полный разбор всех каналов не нужен.
        val all = channelRepository.getSubscribedLight().sortedBy { it.channelNumber }
        val (pos, total) = ChannelCategoryFilter.positionIn(all, channelId, selectedCategoryFilter()) ?: return null
        return "${ChannelCategoryFilter.label(raw)} · $pos из $total"
    }

    private fun zap(forward: Boolean) {
        if (!currentMovieId.startsWith("ch_")) return
        viewModelScope.launch {
            val channel = channelRepository.getAdjacentSubscribed(currentMovieId, forward, selectedCategoryFilter()) ?: return@launch
            if (channel.id != currentMovieId) loadMovie(channel.id)
            showZapBanner(channel)
        }
    }

    // ---- Модальные окна оверлея (серии / каналы / программа) ----
    suspend fun getEpisodeList(seriesId: String): List<com.platinum.ott.domain.model.Movie> =
        if (seriesId.startsWith(ExternalHistoryStore.SERIES_PREFIX)) externalEpisodeList()
        else runCatching { playlistRepository.getEpisodesForSeries(seriesId) }.getOrDefault(emptyList())

    fun playEpisode(id: String) { if (id != currentMovieId) loadMovie(id) }

    suspend fun getSubscribedChannels(): List<com.platinum.ott.data.repository.ChannelUiItem> =
        runCatching { channelRepository.getSubscribed() }.getOrDefault(emptyList())

    /** Выбор канала в боковой панели (она — тот же экран «Каналы»): категория переключения могла смениться там. */
    fun switchToChannelById(id: String) {
        _zapCategory.value = channelPrefs().getString(ChannelCategoryFilter.KEY_CATEGORY, ChannelCategoryFilter.ALL) ?: ChannelCategoryFilter.ALL
        viewModelScope.launch {
            val ch = runCatching { channelRepository.getById(id) }.getOrNull()
            if (id != currentMovieId) loadMovie(id)
            if (ch != null) showZapBanner(ch)
        }
    }

    fun switchToChannel(channel: com.platinum.ott.data.repository.ChannelUiItem) {
        if (channel.id != currentMovieId) loadMovie(channel.id)
        showZapBanner(channel)
    }

    suspend fun getCurrentChannel(): com.platinum.ott.data.repository.ChannelUiItem? =
        if (currentMovieId.startsWith("ch_")) runCatching { channelRepository.getById(currentMovieId) }.getOrNull() else null

    /** Текущая передача канала и доля прошедшего времени (для списка каналов в плеере). */
    suspend fun nowPlaying(channelId: String): Pair<String, Float>? = try {
        val now = System.currentTimeMillis()
        epgProgramRepository.getCurrentForChannel(channelId, now)?.let { p ->
            val total = (p.endTimeMillis - p.startTimeMillis).coerceAtLeast(1L)
            p.title to ((now - p.startTimeMillis).toFloat() / total).coerceIn(0f, 1f)
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    suspend fun getChannelProgram(channelId: String, fromMs: Long, toMs: Long): List<com.platinum.ott.data.local.entity.EpgProgramEntity> =
        runCatching { epgProgramRepository.getForChannelInRange(channelId, fromMs, toMs) }.getOrDefault(emptyList())

    /** Текущая и следующая передача для постоянной шапки оверлея на живом канале. */
    suspend fun getNowNext(): ZapBannerInfo? {
        val channel = getCurrentChannel() ?: return null
        val current = epgProgramRepository.getCurrentForChannel(channel.id)
        val next = current?.let {
            epgProgramRepository.getForChannelInRange(channel.id, it.endTimeMillis, it.endTimeMillis + TimeUnit.HOURS.toMillis(6)).firstOrNull()
        }
        val progress = current?.let {
            val total = (it.endTimeMillis - it.startTimeMillis).toFloat()
            if (total <= 0f) null else ((System.currentTimeMillis() - it.startTimeMillis) / total).coerceIn(0f, 1f)
        }
        return ZapBannerInfo(channel.id, channel.canonicalName, channel.logo, channel.channelNumber, current?.title, progress, next?.title)
    }

    fun playCatchup(startMs: Long, endMs: Long) {
        if (currentMovieId.startsWith("ch_")) loadMovie(currentMovieId, catchupStartMillis = startMs, catchupEndMillis = endMs)
    }

    /**
     * «С начала передачи»: включает архив с момента старта текущей передачи.
     * Возвращает текст причины, если не вышло (нет архива у канала / нет данных программы), иначе null.
     */
    suspend fun restartCurrentProgram(): String? {
        if (!currentMovieId.startsWith("ch_")) return null
        val channel = runCatching { channelRepository.getById(currentMovieId) }.getOrNull() ?: return "Канал не найден"
        if (channel.catchupDaysAvailable <= 0) return "У этого канала нет архива"
        val program = runCatching { epgProgramRepository.getCurrentForChannel(channel.id, System.currentTimeMillis()) }.getOrNull()
            ?: return "Нет данных о текущей передаче"
        playCatchup(program.startTimeMillis, program.endTimeMillis)
        return null
    }

    fun playLive() { if (currentMovieId.startsWith("ch_")) loadMovie(currentMovieId) }

    // Информационная плашка: что сейчас происходит с потоком. Буферизация и повторы гаснут, как только поток заиграл;
    // сообщения о переключении источника/декодера — сами через несколько секунд.
    private val _status = MutableStateFlow<PlayerStatus?>(null)
    val status: StateFlow<PlayerStatus?> = _status
    private var statusJob: Job? = null
    private var bufferingJob: Job? = null
    private var statusClearsOnPlay = false
    private var hasPlayedThisVariant = false
    private fun showStatus(text: String, kind: PlayerStatusKind = PlayerStatusKind.INFO, autoClearMs: Long = 0L, clearOnPlay: Boolean = false) {
        statusJob?.cancel()
        statusClearsOnPlay = clearOnPlay
        _status.value = PlayerStatus(text, kind)
        if (autoClearMs > 0) statusJob = viewModelScope.launch { delay(autoClearMs); _status.value = null; statusClearsOnPlay = false }
    }
    private fun clearStatus() {
        statusJob?.cancel(); bufferingJob?.cancel()
        statusClearsOnPlay = false
        _status.value = null
    }

    private val _zapBanner = MutableStateFlow<ZapBannerInfo?>(null)
    val zapBanner: StateFlow<ZapBannerInfo?> = _zapBanner

    // Отдельная Job — быстрый повторный заппинг (удержание/несколько
    // нажатий подряд, обычное дело при пролистывании каналов) должен
    // каждый раз сбрасывать таймер показа заново, а не плодить несколько
    // одновременных "сам себя погасит через N сек" копий поверх друг друга.
    private var zapBannerJob: Job? = null

    private fun showZapBanner(channel: com.platinum.ott.data.repository.ChannelUiItem) {
        zapBannerJob?.cancel()
        zapBannerJob = viewModelScope.launch {
            val current = epgProgramRepository.getCurrentForChannel(channel.id)
            val next = current?.let {
                epgProgramRepository.getForChannelInRange(channel.id, it.endTimeMillis, it.endTimeMillis + TimeUnit.HOURS.toMillis(6))
                    .firstOrNull()
            }
            val progress = current?.let {
                val total = (it.endTimeMillis - it.startTimeMillis).toFloat()
                if (total <= 0f) null else ((System.currentTimeMillis() - it.startTimeMillis) / total).coerceIn(0f, 1f)
            }
            _zapBanner.value = ZapBannerInfo(
                channelId = channel.id,
                channelName = channel.canonicalName,
                channelLogo = channel.logo,
                channelNumber = channel.channelNumber,
                currentProgramTitle = current?.title,
                currentProgramProgress = progress,
                nextProgramTitle = next?.title,
                categoryLabel = runCatching { zapCategoryLabel(channel.id) }.getOrNull()
            )
            delay(ZAP_BANNER_DURATION_MS)
            _zapBanner.value = null
        }
    }

    private val qualityRankOrder = listOf("240p", "360p", "480p", "720p", "1080p", "1440p", "2160p")
    private fun isOnMeteredConnection(): Boolean {
        val cm = getApplication<Application>().getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
    private fun capForMeteredNetwork(variants: List<StreamVariant>, chosen: StreamVariant): StreamVariant {
        val cap = qualityPrefs.getMaxQualityOnMobile()
        if (cap == "Без ограничений" || !isOnMeteredConnection()) return chosen
        val capRank = qualityRankOrder.indexOf(cap)
        val chosenRank = qualityRankOrder.indexOf(chosen.quality)
        // Неизвестная метка качества (не из стандартного списка, например
        // произвольная метка из плагина) — не трогаем, лучше оставить выбор
        // как есть, чем сломать воспроизведение неверным сравнением.
        if (capRank == -1 || chosenRank == -1 || chosenRank <= capRank) return chosen
        return variants.filter { qualityRankOrder.indexOf(it.quality) in 0..capRank }
            .maxByOrNull { qualityRankOrder.indexOf(it.quality) } ?: chosen
    }

    private fun startHistoryAutosave() {
        historyAutosaveJob?.cancel()
        historyAutosaveJob = viewModelScope.launch {
            while (true) {
                delay(10_000)
                saveHistoryNow()
            }
        }
    }

    private suspend fun saveHistoryNow() {
        if (currentMovieId.isEmpty()) return
        val duration = exoPlayer.duration
        if (duration <= 0) return // длительность ещё не определена — нечего сохранять
        watchHistory.saveProgress(currentMovieId, currentHistoryTitle ?: currentTitle, currentPoster, exoPlayer.currentPosition, duration, currentSeriesId)
    }

    fun selectQuality(variant: StreamVariant) {
        val current = _uiState.value as? PlayerUiState.Ready ?: return
        playVariant(variant, exoPlayer.currentPosition)
        if (currentMovieId.startsWith("ch_") && !current.isCatchup) rememberChannelSource(currentMovieId, variant)
        // Выбор в плеере действует только на этот просмотр: «Качество по умолчанию» меняется только в настройках.
        _uiState.value = current.copy(currentVariant = variant, showPlaybackMenu = false)
    }
    fun togglePlaybackMenu() { val c = _uiState.value as? PlayerUiState.Ready ?: return; _uiState.value = c.copy(showPlaybackMenu = !c.showPlaybackMenu) }
    // Клик по одной из четырёх иконок в капсуле (PlayerController.kt)
    // должен открыть панель СРАЗУ на нужной вкладке одним действием, не
    // переключать вкладку отдельным вторым шагом после открытия через
    // togglePlaybackMenu() — тот остаётся как есть для Menu/DirectionUp.
    fun openPlaybackMenu(tab: PlaybackMenuTab) {
        val c = _uiState.value as? PlayerUiState.Ready ?: return
        _uiState.value = c.copy(showPlaybackMenu = true, menuTab = tab)
    }
    fun dismissPlaybackMenu() { val c = _uiState.value as? PlayerUiState.Ready ?: return; if (c.showPlaybackMenu) { _uiState.value = c.copy(showPlaybackMenu = false); exoPlayer.play() } }
    fun setMenuTab(tab: PlaybackMenuTab) { val c = _uiState.value as? PlayerUiState.Ready ?: return; _uiState.value = c.copy(menuTab = tab) }

    // pitch всегда 1f, независимо от speed — PlaybackParameters(speed, pitch)
    // это два независимых параметра Media3, SonicAudioProcessor умеет
    // растягивать/сжимать время БЕЗ изменения тона. Без этого голоса на
    // 1.5x звучали бы писклявее ("эффект бурундука") — для видео это почти
    // всегда нежелательно, в отличие от аудиокниг/подкастов.
    fun setPlaybackSpeed(speed: Float) {
        exoPlayer.playbackParameters = androidx.media3.common.PlaybackParameters(speed, 1f)
        val current = _uiState.value as? PlayerUiState.Ready ?: return
        _uiState.value = current.copy(playbackSpeed = speed)
    }

    // «Субтитры по умолчанию». Раньше настройка только СНИМАЛА запрет на тип дорожки
    // (setTrackTypeDisabled(false)), а сама дорожка выбиралась стандартным
    // DefaultTrackSelector: он берёт субтитры лишь если язык совпал с предпочитаемым
    // (у него это язык из системных «Субтитров», которые у большинства выключены) или у
    // дорожки стоит флаг DEFAULT/FORCED. Обычная дорожка «Русский» без флага оставалась
    // невыбранной — выглядело так, будто переключатель не работает.
    // Теперь при включённой настройке: предпочитаем русский и язык устройства, берём
    // дорожки без указанного языка, а если плеер всё равно ничего не выбрал —
    // onTracksChanged сам выбирает лучшую (см. autoPickSubtitle).
    private var subsUserOff = false
    private var subsAutoPicked = false
    private var subsAutoGenTried = false
    /** Сохранённый выбор субтитров для текущей серии/сериала: null — не было, SERIES_SUBS_AUTO или "язык\tназвание". */
    private var seriesSubsPending: String? = null
    private fun seriesSubsKey(): String? =
        currentSeriesId?.takeIf { it.isNotBlank() && !currentMovieId.startsWith("ch_") }
    private fun rememberSeriesSubs(value: String?) {
        val key = seriesSubsKey() ?: return
        runCatching {
            seriesSubsPrefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
        }
        seriesSubsPending = value
    }
    private fun applySubtitleDefault(forceOn: Boolean) {
        subsUserOff = false
        subsAutoPicked = false
        subsAutoGenTried = false
        seriesSubsPending = seriesSubsKey()?.let { runCatching { seriesSubsPrefs.getString(it, null) }.getOrNull() }
        val on = subtitlePrefs.getShowByDefault()
        val builder = exoPlayer.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !(on || forceOn || seriesSubsPending != null))
        if (on || seriesSubsPending != null) {
            val device = java.util.Locale.getDefault().language
            val langs = linkedSetOf("ru", "rus")
            if (device.isNotBlank()) langs += device
            builder.setPreferredTextLanguages(*langs.toTypedArray())
                .setSelectUndeterminedTextLanguage(true)
        }
        exoPlayer.trackSelectionParameters = builder.build()
    }

    /** Лучшая дорожка субтитров для «по умолчанию»: русская → с флагом DEFAULT → язык устройства → первая. */
    private fun autoPickSubtitle(options: List<TrackOption>): TrackOption {
        fun fmt(o: TrackOption) = o.trackGroup.getFormat(o.trackIndexInGroup)
        fun lang(o: TrackOption) = fmt(o).language?.lowercase().orEmpty()
        val device = java.util.Locale.getDefault().language.lowercase()
        return options.firstOrNull { lang(it).startsWith("ru") }
            ?: options.firstOrNull { (fmt(it).selectionFlags and C.SELECTION_FLAG_DEFAULT) != 0 }
            ?: options.firstOrNull { device.isNotBlank() && lang(it).startsWith(device) }
            ?: options.first()
    }

    fun selectAudioTrack(option: TrackOption) {
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(option.trackGroup, option.trackIndexInGroup))
            .build()
    }
    fun selectSubtitleTrack(option: TrackOption, remember: Boolean = true) {
        subsUserOff = false
        subsAutoPicked = true
        if (remember) {
            val f = option.trackGroup.getFormat(option.trackIndexInGroup)
            rememberSeriesSubs((f.language?.lowercase().orEmpty()) + "\t" + option.label)
        }
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(option.trackGroup, option.trackIndexInGroup))
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
    }
    // "Выключить субтитры" — не то же самое, что просто не выбирать
    // дорожку: ExoPlayer по умолчанию сам может включить подходящую по
    // системному языку, если явно не запретить тип трека.
    fun disableSubtitles() {
        // «Выключены» выключает и автосубтитры (раньше они продолжали генерироваться и рисоваться).
        subtitleOrchestrator.stop()
        subsUserOff = true
        rememberSeriesSubs(null)
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
    }

    private var externalSubtitleUrl: String? = null
    // Раньше единственный источник внешних субтитров был ручной ввод .srt-
    // ссылки на телефоне (всегда русский SRT — отсюда старые хардкоды).
    // OpenSubtitles (подзадача 1) может отдать и VTT, и другой язык, поэтому
    // язык/MIME теперь хранятся отдельно, с теми же дефолтами, что были
    // раньше — существующий вызов loadExternalSubtitle(url) не меняет
    // поведение.
    private var externalSubtitleLanguage: String = "ru"
    private var externalSubtitleMimeType: String = MimeTypes.APPLICATION_SUBRIP
    // Внешние субтитры по ссылке — раньше субтитры могли быть только те, что
    // зашиты в сам поток/контейнер. SubtitleConfiguration можно приложить
    // только при сборке MediaItem, а не добавить "на лету" в уже играющий
    // поток — поэтому пересобираем текущий вариант через playVariant(),
    // сохраняя позицию воспроизведения.
    fun loadExternalSubtitle(url: String, language: String = "ru", format: SubtitleFormat = SubtitleFormat.SRT) {
        externalSubtitleUrl = url
        externalSubtitleLanguage = language
        externalSubtitleMimeType = if (format == SubtitleFormat.VTT) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
        val current = _uiState.value as? PlayerUiState.Ready ?: return
        playVariant(current.currentVariant, exoPlayer.currentPosition)
    }

    // PROMPT_SUBTITLES.md, подзадача 6 — ручной переключатель "Субтитры"
    // (сама UI-кнопка — подзадача 8) вызывает это при включении. Вся логика
    // приоритета (OpenSubtitles → облако) — в
    // SubtitleOrchestrator; здесь только даём ему контекст текущего
    // воспроизведения. Для живых каналов (seriesId==null не помогает
    // отличить) это пока не сработает осмысленно — оркестратор сам это
    // не проверяет (открытый вопрос ещё с подзадачи 2), поэтому вызывать
    // эту функцию для каналов преждевременно, до появления отдельного
    // пути для live.
    fun enableAutoSubtitles(silent: Boolean = false) {
        // Раньше все три выхода были молчаливыми: нажатие «Автосубтитры» ничего не делало
        // и не объясняло почему. Теперь причина показывается коротким сообщением
        // (при запуске по настройке «по умолчанию» — только в лог, без всплывающих окон).
        fun refuse(reason: String) {
            android.util.Log.w("ZenithSubs", "enableAutoSubtitles refused: $reason")
            if (!silent) android.widget.Toast.makeText(getApplication<Application>(), reason, android.widget.Toast.LENGTH_LONG).show()
        }
        if (currentTitle.isBlank()) { refuse("Автосубтитры: нет названия видео"); return }
        val current = _uiState.value as? PlayerUiState.Ready ?: run { refuse("Автосубтитры: видео ещё не готово"); return }
        val durationMs = exoPlayer.duration
        if (durationMs <= 0) { refuse("Автосубтитры: плеер ещё не знает длительность видео"); return } // C.TIME_UNSET или ещё не готово
        android.util.Log.d("ZenithSubs", "enableAutoSubtitles start: title=$currentTitle year=$currentYear duration=$durationMs")
        if (!silent) rememberSeriesSubs(SERIES_SUBS_AUTO)
        subtitleOrchestrator.start(
            scope = viewModelScope,
            title = currentTitle,
            year = currentYear,
            streamUrl = current.currentVariant.url,
            headers = headersFor(current.currentVariant),
            contentDurationMs = durationMs,
            currentPositionMsProvider = { exoPlayer.currentPosition },
            // Для логов сервера: какая по счёту аудиодорожка выбрана у плеера (звук для распознавания берётся
            // из потока отдельно, и если дорожки у плеера и у извлечения разные, текст будет «выдуманным»).
            audioInfo = current.audioTracks.let { t ->
                if (t.isEmpty()) "at=1" else "at=${t.indexOfFirst { it.isSelected } + 1}/${t.size}"
            },
            onOpenSubtitlesFound = { url, language, format -> loadExternalSubtitle(url, language, format) },
        )
    }

    fun disableAutoSubtitles() {
        subtitleOrchestrator.stop()
    }
    /**
     * Заголовки, с которыми плеер ходит к источнику: общий User-Agent + собственные заголовки варианта
     * (+ Referer для archive.org). Те же заголовки нужны и извлечению звука для автосубтитров: раньше туда шли
     * только заголовки варианта (чаще всего пустые), запрос уходил как «okhttp», и CDN, которые режут чужие
     * клиенты (cdnvideohub), отвечали отказом, хотя сам плеер играл.
     */
    private fun headersFor(v: StreamVariant): Map<String, String> {
        var h = if (v.headers.isNotEmpty()) defaultHeaders + v.headers else defaultHeaders
        if (v.url.contains("archive.org", ignoreCase = true)) h = h + ("Referer" to "https://archive.org/")
        return h
    }

    private fun playVariant(v: StreamVariant, seekTo: Long = 0L) {
        currentStreamKey = streamKey(v.url)
        hasPlayedThisVariant = false
        // Свои заголовки канала (#EXTVLCOPT) поверх общего дефолта — если
        // канал ничего не требует явно, edge-case не ломается, просто
        // используется тот же generic User-Agent, что и раньше.
        val effectiveHeaders = headersFor(v)
        // ИСПРАВЛЕНО: раньше здесь стояла проверка `v.source == "Zenith"` —
        // но source="Zenith" стоит у ЛЮБОГО backend-варианта, и у yt_, и у
        // ia_ (см. GetPlayableUrlUseCase.executeWithPluginRace — оба
        // префикса дают один и тот же source). Реально Archive.org — это
        // ТОЛЬКО ia_. Добавление Referer archive.org к yt_-вариантам,
        // которые к Archive.org никакого отношения не имеют, могло сбивать
        // их собственные CDN (часть проверяет Referer на конкретный домен
        // и не ожидает чужой) — правдоподобное объяснение репорта "один
        // раз сработало, потом опять сломалось": скорее всего сработавший
        // раз был ia_, а сломавшийся — yt_ с другим сервером. Проверяем
        // по фактическому хосту URL, не по source.
        val mediaItemBuilder = MediaItem.Builder().setUri(v.url)
        // ВТОРАЯ гипотеза той же природы: ExoPlayer определяет контейнер по
        // расширению в URL (Util.inferContentType) — рабочие М3У/Xtream-
        // ссылки почти всегда оканчиваются на .m3u8/.mp4/.ts явно, а
        // backend/Archive.org иногда отдаёт ссылку на файл без узнаваемого
        // расширения (редирект/API-эндпоинт). Без подсказки MIME-типа
        // ExoPlayer в этом случае либо падает с ошибкой (тогда её увидит
        // onPlayerError), либо в редких случаях зависает на буферизации
        // без явной ошибки — снаружи выглядит как "плеер открылся, видео
        // нет". Явный video/mp4 не трогает случаи, где расширение уже
        // узнаётся (в т.ч. HLS-плейлисты М3У/Xtream — там ветка не сработает).
        if (v.source == "Zenith" && !hasRecognizableMediaExtension(v.url)) {
            mediaItemBuilder.setMimeType(MimeTypes.VIDEO_MP4)
        }
        externalSubtitleUrl?.let { subUrl ->
            mediaItemBuilder.setSubtitleConfigurations(listOf(
                MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(subUrl))
                    .setMimeType(externalSubtitleMimeType)
                    .setLanguage(externalSubtitleLanguage)
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
            ))
        }
        // Свежая фабрика с уже запечёнными заголовками (см. buildDataSourceFactory
        // и комментарий у mediaHttpClient) — не setMediaItem()+prepare() на
        // общем плеерном MediaSourceFactory, а собственный MediaSource на
        // каждый вызов через setMediaSource(). Структурно исключает гонку
        // заголовков между разными потоками на одном ExoPlayer.
        // Отставание от эфира (Настройки → Воспроизведение), только для прямого эфира канала; 0 — как раньше.
        val liveDelaySec = com.platinum.ott.core.PlaybackPrefs.liveDelaySec
        if (liveDelaySec > 0 && v.source == "Прямой эфир") {
            mediaItemBuilder.setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(liveDelaySec * 1000L).build()
            )
        }
        bufferingMonitor.start(currentTitle.ifBlank { currentMovieId }, "${v.source}: ${v.quality}")
        stallWatchdog.reset()
        val dataSourceFactory = buildDataSourceFactory(effectiveHeaders)
        val mediaSource = DefaultMediaSourceFactory(getApplication<Application>())
            .setDataSourceFactory(dataSourceFactory)
            .createMediaSource(mediaItemBuilder.build())
        exoPlayer.setMediaSource(mediaSource)
        exoPlayer.prepare()
        if (seekTo > 0) exoPlayer.seekTo(seekTo)
        exoPlayer.play()
    }
    private fun hasRecognizableMediaExtension(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#')
        return listOf(".mp4", ".m3u8", ".mkv", ".webm", ".ts", ".mov", ".avi", ".ogv")
            .any { path.endsWith(it, ignoreCase = true) }
    }

    override fun onCleared() {
        super.onCleared()
        bufferingMonitor.finish(); stallWatchdog.stop()
        historyAutosaveJob?.cancel()
        prefetchJob?.cancel()
        runCatching { getApplication<Application>().unregisterActivityLifecycleCallbacks(appVisibility) }
        com.platinum.ott.core.PlaybackGate.clear()
        // PROMPT_SUBTITLES.md, подзадача 6 — subtitleOrchestrator живёт в
        // SessionGraph (на весь процесс, переиспользуется между экранами
        // плеера), а не создаётся заново на каждый PlayerViewModel — явно
        // останавливаем его фоновую задачу здесь, не полагаясь только на
        // отмену viewModelScope (job внутри оркестратора запущен именно в
        // нём, но _state/_cues без явного stop() остались бы в "зависшем"
        // состоянии до следующего loadMovie()).
        subtitleOrchestrator.stop()
        try { mediaSession?.release() } catch (_: Exception) {}
        exoPlayer.release()
    }
}
