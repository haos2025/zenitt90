package com.platinum.ott.presentation.phone.screens

import com.platinum.ott.ui.theme.ZenithOnSurface
import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.core.subtitles.AutoSubtitleState
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.media3.ui.PlayerView
import androidx.navigation.NavHostController
import com.platinum.ott.presentation.components.PlayerProgressStrip
import com.platinum.ott.presentation.screens.player.PlayerUiState
import com.platinum.ott.presentation.screens.player.AutoSubtitleLayer
import com.platinum.ott.presentation.screens.player.applySubtitleStyle
import com.platinum.ott.presentation.screens.player.rememberSubtitleStyle
import com.platinum.ott.presentation.screens.player.PlayerViewModel
import com.platinum.ott.ui.theme.ZenithShapeMedium
import com.platinum.ott.ui.theme.ZenithShapeSmall
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

// Раньше useController=true (дефолтный контроллер ExoPlayer) — работал, но
// без переключения качества (на TV это уже было) и без названия фильма во
// время просмотра. Теперь свой оверлей, как на TV, только под тач вместо
// D-pad — см. PhonePlayerController.kt.
@Composable
fun PhonePlayerScreen(
    movieId: String,
    navController: NavHostController?,
    onExit: (() -> Unit)? = null,
    preferredVariantUrl: String? = null,
    catchupStartMillis: Long? = null,
    catchupEndMillis: Long? = null,
    viewModel: PlayerViewModel = hiltViewModel()
) {
    // onExit — для ExternalPlayerActivity (нет NavController, «Назад» закрывает экран).
    val exitPlayer: () -> Unit = { if (onExit != null) onExit() else navController?.popBackStack() }
    com.platinum.ott.core.platform.KeepScreenOnEffect()
    // Экран плеера закрыт — поток сразу замолкает и недогруженный выбор канала отменяется (не ждём, пока система освободит ViewModel).
    androidx.compose.runtime.DisposableEffect(viewModel) { onDispose { viewModel.stopForExit() } }
    LaunchedEffect(movieId) { viewModel.loadMovie(movieId, preferredVariantUrl, catchupStartMillis, catchupEndMillis) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
    // PROMPT_SUBTITLES.md, подзадача 8.
    val autoSubtitleState by viewModel.autoSubtitleState.collectAsStateWithLifecycle()
    val mediaBadges by viewModel.mediaBadges.collectAsStateWithLifecycle()
    val autoSubtitleCues by viewModel.autoSubtitleCues.collectAsStateWithLifecycle()
    val subtitleStyle by rememberSubtitleStyle()

    var showControls by remember { mutableStateOf(true) }
    var lastInteraction by remember { mutableStateOf(0L) }
    var currentPositionMs by remember { mutableStateOf(0L) }
    // ExoPlayer.bufferedPosition существовал в проекте с самого начала, но
    // ScrubberBar о нём не знал — на баре было только "просмотрено/не
    // просмотрено", без индикации того, что уже скачано вперёд.
    var bufferedPositionMs by remember { mutableStateOf(0L) }

    // Раньше MainActivity форсила SCREEN_ORIENTATION_PORTRAIT для не-TV
    // безусловно, и ничего на экране плеера это не переопределяло — видео
    // физически не могло открыться на весь экран в альбомной ориентации.
    // Тогда же решили сразу форсить landscape-fullscreen при входе в
    // плеер — но по факту это означало, что плеер ВСЕГДА открывался на
    // весь экран с первого кадра, даже если пользователь просто хотел
    // посмотреть в портрете (как остальной интерфейс). Пересмотрено
    // (PROMPT_PLAYER_OVERLAY_REDESIGN.md): по умолчанию — портрет, как и
    // весь остальной UI; на весь экран/landscape — только по явному
    // действию (кнопка fullscreen ниже, либо физический поворот телефона,
    // если на нём уже завязана системная логика через сенсор).
    val context = LocalContext.current
    val activity = context as? Activity
    var isFullscreen by remember { mutableStateOf(false) }
    LaunchedEffect(isFullscreen) {
        activity?.requestedOrientation = if (isFullscreen) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        activity?.window?.let { window ->
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            if (isFullscreen) {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    // Восстановление при уходе с экрана плеера целиком (не при каждом
    // переключении isFullscreen) — иначе весь остальной телефонный UI
    // останется в альбомной ориентации без статус-бара.
    DisposableEffect(Unit) {
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            activity?.window?.let { window -> WindowCompat.getInsetsController(window, window.decorView).show(WindowInsetsCompat.Type.systemBars()) }
        }
    }

    // Автоскрытие управления — настройки из Настроек → Интерфейс (общие с TV).
    // 0 = выключено; null (не выбрано) — прежние 3 с.
    val overlaySettings = remember { viewModel.overlaySettings }
    val hideDelayMs = overlaySettings.hideDelayMs ?: 3000
    val holdForPause = overlaySettings.keepControlsWhenPaused && !isPlaying
    // Баннер переключения канала (как на TV): номер, имя, программа сейчас.
    val zapBannerInfo by viewModel.zapBanner.collectAsStateWithLifecycle()
    // Категория переключения каналов (общая с экраном «Каналы»): выбирается чипами в списке каналов.
    val zapCategory by viewModel.zapCategory.collectAsStateWithLifecycle()
    // Плашка «Следующая серия через N с» после конца серии.
    val autoNext by viewModel.autoNext.collectAsStateWithLifecycle()
    val isLive = movieId.startsWith("ch_")
    // Списки поверх плеера: каналы (эфир) / серии (сериал).
    var showList by remember { mutableStateOf(false) }
    var channelsList by remember { mutableStateOf<List<com.platinum.ott.data.repository.ChannelUiItem>?>(null) }
    var episodesList by remember { mutableStateOf<List<com.platinum.ott.domain.model.Movie>?>(null) }
    LaunchedEffect(showList) {
        if (!showList) return@LaunchedEffect
        if (isLive) { channelsList = null; channelsList = viewModel.getSubscribedChannels() }
        else {
            episodesList = null
            val sid = (uiState as? PlayerUiState.Ready)?.seriesId
            episodesList = if (sid != null) viewModel.getEpisodeList(sid) else emptyList()
        }
    }
    val shownBufferedMs = if (overlaySettings.showBuffered && !isLive) bufferedPositionMs else 0L
    LaunchedEffect(lastInteraction, showControls, hideDelayMs, holdForPause) {
        if (showControls && hideDelayMs > 0 && !holdForPause) { delay(hideDelayMs.toLong()); showControls = false }
    }
    LaunchedEffect(uiState) {
        while (uiState is PlayerUiState.Ready) {
            currentPositionMs = viewModel.exoPlayer.currentPosition.coerceAtLeast(0L)
            bufferedPositionMs = viewModel.exoPlayer.bufferedPosition.coerceAtLeast(0L)
            delay(500)
        }
    }

    // Раньше на экране плеера не было вообще никаких жестов — ни
    // громкости/яркости свайпом по краям экрана, ни перемотки свайпом
    // поперёк. Зона определяется ТОЧКОЙ НАЧАЛА жеста (не текущей позиции
    // пальца), иначе свайп, начатый слева и продолжающийся вправо, на
    // середине "перескакивал" бы с яркости на громкость.
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var gestureIndicator by remember { mutableStateOf<GestureIndicator?>(null) }
    val gestureScope = rememberCoroutineScope()

    Box(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(viewModel) {
            var mode: GestureMode? = null
            var accumulatedDeltaX = 0f
            var volumeFraction = 0f
            var seekStartMs = 0L
            val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

            kotlinx.coroutines.coroutineScope {
                launch {
                    detectTapGestures(
                        onTap = { showControls = !showControls; lastInteraction = System.currentTimeMillis() },
                        // Двойной тап слева/справа — перемотка ±10 с (как в YouTube/MX Player).
                        onDoubleTap = { offset ->
                            if (!isLive) {
                                val back = offset.x < size.width / 2f
                                if (back) viewModel.seekBackward() else viewModel.seekForward()
                                gestureIndicator = GestureIndicator.Skip(if (back) -10 else 10)
                                gestureScope.launch { delay(600); gestureIndicator = null }
                            }
                        }
                    )
                }
                launch {
                    detectDragGestures(
                        onDragStart = { offset ->
                            mode = null
                            accumulatedDeltaX = 0f
                            volumeFraction = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) / maxVolume.toFloat()
                            seekStartMs = viewModel.exoPlayer.currentPosition
                            mode = if (offset.x < size.width / 2f) GestureMode.PENDING_LEFT else GestureMode.PENDING_RIGHT
                        },
                        onDragEnd = {
                            if (mode == GestureMode.SEEK) {
                                val targetMs = (seekStartMs + seekDeltaFromDrag(accumulatedDeltaX, size.width, viewModel.exoPlayer.duration)).coerceAtLeast(0)
                                viewModel.seekTo(targetMs)
                            }
                            mode = null
                            lastInteraction = System.currentTimeMillis()
                            gestureScope.launch { delay(600); gestureIndicator = null }
                        },
                        // Систему может перехватить жест (смахивание шторки/панелей у
                        // края, Назад) — без этого индикатор жеста застревал на экране,
                        // а режим не сбрасывался. Перемотка при отмене НЕ применяется.
                        onDragCancel = {
                            mode = null
                            gestureScope.launch { delay(600); gestureIndicator = null }
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val horizontalWins = abs(dragAmount.x) > abs(dragAmount.y) * 1.5f
                            // Live-канал: длительности нет, перематывать нечего — горизонтальный
                            // свайп не должен превращаться ни в перемотку, ни в яркость/громкость.
                            when (mode) {
                                GestureMode.PENDING_LEFT -> mode = if (horizontalWins) (if (isLive) null else GestureMode.SEEK) else GestureMode.BRIGHTNESS
                                GestureMode.PENDING_RIGHT -> mode = if (horizontalWins) (if (isLive) null else GestureMode.SEEK) else GestureMode.VOLUME
                                else -> {}
                            }
                            when (mode) {
                                GestureMode.BRIGHTNESS -> {
                                    activity?.window?.let { window ->
                                        val current = window.attributes.screenBrightness.let { if (it < 0f) 0.5f else it }
                                        val updated = (current - dragAmount.y / size.height).coerceIn(0.02f, 1f)
                                        window.attributes = window.attributes.apply { screenBrightness = updated }
                                        gestureIndicator = GestureIndicator.Brightness(updated)
                                    }
                                }
                                GestureMode.VOLUME -> {
                                    // Раньше громкость двигалась максимум на ±1 шаг за
                                    // событие драга, с порогом отсечения — на фоне
                                    // непрерывной яркости это ощущалось "вязким",
                                    // жест как будто не всегда срабатывал. Теперь
                                    // считается так же непрерывно, как яркость —
                                    // копим дробную долю (0..1), а не целые шаги.
                                    volumeFraction = (volumeFraction - dragAmount.y / size.height).coerceIn(0f, 1f)
                                    val target = (volumeFraction * maxVolume).roundToInt().coerceIn(0, maxVolume)
                                    if (target != audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)) {
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                                    }
                                    gestureIndicator = GestureIndicator.Volume(volumeFraction)
                                }
                                GestureMode.SEEK -> {
                                    accumulatedDeltaX += dragAmount.x
                                    val deltaMs = seekDeltaFromDrag(accumulatedDeltaX, size.width, viewModel.exoPlayer.duration)
                                    gestureIndicator = GestureIndicator.Seek(deltaMs, (seekStartMs + deltaMs).coerceAtLeast(0))
                                }
                                else -> {}
                            }
                        }
                    )
                }
            }
        }
    ) {
        // PlayerView через TextureView (не SurfaceView) — тот же
        // res/layout/player_view_texture.xml, что уже используется на TV
        // (PlayerScreen.kt): SurfaceView композитится отдельным аппаратным
        // слоем и на части чипов (диагностировано на TV-приставке, но
        // причина — общая для Android, не специфична для TV) непредсказуемо
        // перекрывает Compose-контент поверх. Раньше здесь стоял
        // программный PlayerView(it) без AttributeSet — тот самый режим,
        // что по умолчанию рисует через SurfaceView; на TV эта же
        // конструкция была причиной "видна только одна из трёх кнопок".
        // Не подтверждено логами конкретно на телефоне — это устраняет
        // ОДИН известный класс причины ("плеер открылся, часть контента
        // не отрисовалась"), не гарантированный фикс для всех возможных
        // причин "не работает".
        AndroidView(
            factory = { ctx ->
                android.view.LayoutInflater.from(ctx)
                    .inflate(
                        if (com.platinum.ott.core.PlaybackPrefs.videoOutput == com.platinum.ott.core.PlaybackPrefs.VideoOutput.SURFACE)
                            com.platinum.ott.R.layout.player_view_surface else com.platinum.ott.R.layout.player_view_texture,
                        null
                    ) as PlayerView
            },
            update = { it.player = viewModel.exoPlayer; it.keepScreenOn = true; applySubtitleStyle(it, subtitleStyle) },
            modifier = Modifier.fillMaxSize()
        )
        gestureIndicator?.let { ind ->
            val skip = ind as? GestureIndicator.Skip
            GestureIndicatorOverlay(
                ind,
                Modifier.align(
                    when {
                        skip == null -> Alignment.Center
                        skip.seconds < 0 -> Alignment.CenterStart
                        else -> Alignment.CenterEnd
                    }
                ).then(if (skip != null) Modifier.padding(horizontal = 48.dp) else Modifier)
            )
        }

        // PROMPT_SUBTITLES.md, подзадача 8 — см. развёрнутый комментарий в
        // PlayerScreen.kt (TV-версия): AI-сгенерированные реплики не через
        // ExoPlayer/SubtitleView, т.к. список растёт прогрессивно, готового
        // файла нет. Пока используется OpenSubtitles, autoSubtitleCues
        // всегда пуст — двойного рендера с родной дорожкой не будет.
        // Сдвиг по времени из настроек: положительный — субтитры позже.
        AutoSubtitleLayer(autoSubtitleCues, viewModel.exoPlayer, baseSp = 18f)

        when (val state = uiState) {
            is PlayerUiState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            is PlayerUiState.Error -> Column(Modifier.align(Alignment.Center)) {
                Text("⚠ ${state.message}", color = MaterialTheme.colorScheme.error)
                Row {
                    Button(onClick = { exitPlayer() }) { Text("Назад") }
                    Spacer(Modifier.width(ZenithDimens.paddingS))
                    Button(onClick = { viewModel.loadMovie(movieId, catchupStartMillis = catchupStartMillis, catchupEndMillis = catchupEndMillis) }) { Text("Повторить") }
                }
            }
            is PlayerUiState.Ready -> {
                if (!showControls && overlaySettings.showProgressStrip) {
                    val durationMs = viewModel.exoPlayer.duration.coerceAtLeast(0L)
                    if (isLive || durationMs <= 0L) {
                        PlayerProgressStrip(
                            positionMs = currentPositionMs,
                            durationMs = durationMs,
                            thickness = overlaySettings.progressStripDp.dp,
                            color = MaterialTheme.colorScheme.primary,
                            bufferedMs = shownBufferedMs,
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    } else {
                        PhoneScrubStrip(
                            positionMs = currentPositionMs,
                            bufferedMs = shownBufferedMs,
                            durationMs = durationMs,
                            thicknessDp = overlaySettings.progressStripDp,
                            title = state.title,
                            onInteraction = { lastInteraction = System.currentTimeMillis() },
                            onSeekTo = { viewModel.seekTo(it); lastInteraction = System.currentTimeMillis() },
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    }
                }
                PhonePlayerController(
                    isVisible = showControls,
                    isPlaying = isPlaying,
                    title = state.title,
                    currentPositionMs = currentPositionMs,
                    durationMs = viewModel.exoPlayer.duration.coerceAtLeast(0L),
                    bufferedPositionMs = shownBufferedMs,
                    variants = state.variants,
                    currentVariant = state.currentVariant,
                    currentResolution = com.platinum.ott.presentation.screens.player.resolutionLabel(viewModel.exoPlayer.videoSize),
                    audioTracks = state.audioTracks,
                    subtitleTracks = state.subtitleTracks,
                    subtitlesEnabled = state.subtitlesEnabled,
                    // Кнопки ±10с убраны из PhonePlayerController (третий
                    // раунд редизайна) — onSeekForward/onSeekBackward там
                    // больше не принимаются, перемотка идёт через
                    // onSeekTo (кастомный скраббер) и жест свайпа выше в
                    // этом файле (seekDeltaFromDrag), как и раньше.
                    onInteraction = { lastInteraction = System.currentTimeMillis() },
                    onSeekTo = { viewModel.seekTo(it); lastInteraction = System.currentTimeMillis() },
                    onTogglePlay = { viewModel.togglePlayPause(); lastInteraction = System.currentTimeMillis() },
                    onSelectVariant = { viewModel.selectQuality(it); lastInteraction = System.currentTimeMillis() },
                    onSelectAudio = { viewModel.selectAudioTrack(it); lastInteraction = System.currentTimeMillis() },
                    onSelectSubtitle = { viewModel.selectSubtitleTrack(it); lastInteraction = System.currentTimeMillis() },
                    onDisableSubtitles = { viewModel.disableSubtitles(); lastInteraction = System.currentTimeMillis() },
                    onLoadExternalSubtitle = { viewModel.loadExternalSubtitle(it); lastInteraction = System.currentTimeMillis() },
                    autoSubtitleState = autoSubtitleState,
                    badges = mediaBadges,
                    onToggleAutoSubtitles = {
                        if (autoSubtitleState == AutoSubtitleState.Off) viewModel.enableAutoSubtitles()
                        else viewModel.disableAutoSubtitles()
                        lastInteraction = System.currentTimeMillis()
                    },
                    playbackSpeed = state.playbackSpeed,
                    onSelectSpeed = { viewModel.setPlaybackSpeed(it); lastInteraction = System.currentTimeMillis() },
                    onBackPressed = { exitPlayer() },
                    // Живой канал: те же кнопки пред./след. работают как заппинг
                    // по подписанным каналам (список закольцован, см.
                    // PlayerViewModel.zap()); для VOD — серии, как раньше.
                    isLive = isLive,
                    hasNextEpisode = isLive || state.nextEpisodeId != null,
                    hasPreviousEpisode = isLive || state.previousEpisodeId != null,
                    onNextEpisode = { if (isLive) viewModel.zapToNextChannel() else viewModel.playNextEpisode(); lastInteraction = System.currentTimeMillis() },
                    onPreviousEpisode = { if (isLive) viewModel.zapToPreviousChannel() else viewModel.playPreviousEpisode(); lastInteraction = System.currentTimeMillis() },
                    isFullscreen = isFullscreen,
                    onToggleFullscreen = { isFullscreen = !isFullscreen; lastInteraction = System.currentTimeMillis() },
                    listLabel = when {
                        isLive -> "Каналы"
                        state.seriesId != null -> "Серии"
                        else -> null
                    },
                    onOpenList = { showList = true; lastInteraction = System.currentTimeMillis() },
                    modifier = Modifier.fillMaxSize()
                )
                if (showList) {
                    if (isLive) PhoneChannelsSheet(
                        channels = channelsList, currentId = viewModel.currentId,
                        activeCategory = zapCategory,
                        favorites = remember { viewModel.favoriteChannelIds() },
                        special = remember { viewModel.specialChannelIds() },
                        categoryOrder = remember { viewModel.channelCategoryOrder() },
                        onCategory = { viewModel.setZapCategory(it); lastInteraction = System.currentTimeMillis() },
                        nowPlaying = { id -> viewModel.nowPlaying(id) },
                        onPick = { c -> showList = false; viewModel.switchToChannel(c) },
                        onDismiss = { showList = false }
                    ) else PhoneEpisodesSheet(
                        seriesTitle = state.title, episodes = episodesList, currentId = viewModel.currentId,
                        onPick = { m -> showList = false; viewModel.playEpisode(m.id) },
                        onDismiss = { showList = false }
                    )
                }
                autoNext?.let { info ->
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = ZenithDimens.paddingXL, start = ZenithDimens.paddingM, end = ZenithDimens.paddingM)
                            .fillMaxWidth()
                            .clip(ZenithShapeMedium)
                            .background(com.platinum.ott.ui.theme.ZenithSurface.copy(alpha = 0.95f))
                            .padding(ZenithDimens.paddingM)
                    ) {
                        Text("Следующая серия через ${info.secondsLeft} с", color = ZenithOnSurface, style = MaterialTheme.typography.titleMedium)
                        Text(info.title, color = ZenithOnSurface.copy(alpha = 0.75f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Spacer(Modifier.height(ZenithDimens.paddingS))
                        Row(horizontalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS)) {
                            androidx.compose.material3.Button(onClick = { viewModel.playNextNow() }) { Text("Смотреть сразу") }
                            androidx.compose.material3.OutlinedButton(onClick = { viewModel.cancelAutoNext() }) { Text("Отмена") }
                        }
                    }
                }
                zapBannerInfo?.let { info ->
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = ZenithDimens.paddingXL)
                            .clip(ZenithShapeMedium)
                            .background(com.platinum.ott.ui.theme.ZenithSurface.copy(alpha = 0.92f))
                            .padding(horizontal = ZenithDimens.paddingM, vertical = ZenithDimens.paddingS)
                    ) {
                        Text("${info.channelNumber} · ${info.channelName}", color = ZenithOnSurface, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        info.categoryLabel?.let {
                            Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                        info.currentProgramTitle?.let {
                            Text(it, color = ZenithOnSurface.copy(alpha = 0.75f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

private enum class GestureMode { PENDING_LEFT, PENDING_RIGHT, BRIGHTNESS, VOLUME, SEEK }

// Полный свайп через весь экран по горизонтали = 90 секунд — тот же
// порядок величины, что у большинства видеоплееров (не завязано на
// длительность ролика жёстко, иначе на 20-минутном эпизоде и на
// 3-часовом фильме один и тот же свайп мотал бы на совершенно разное
// количество процентов).
private fun seekDeltaFromDrag(accumulatedDeltaX: Float, screenWidthPx: Int, durationMs: Long): Long {
    val fraction = accumulatedDeltaX / screenWidthPx
    val maxSeekMs = 90_000L
    return (fraction * maxSeekMs).toLong().coerceIn(-durationMs.coerceAtLeast(1), durationMs.coerceAtLeast(1))
}

private sealed interface GestureIndicator {
    data class Brightness(val value: Float) : GestureIndicator
    data class Volume(val value: Float) : GestureIndicator
    data class Seek(val deltaMs: Long, val targetMs: Long) : GestureIndicator
    data class Skip(val seconds: Int) : GestureIndicator
}

@Composable
private fun GestureIndicatorOverlay(indicator: GestureIndicator, modifier: Modifier = Modifier) {
    Row(
        modifier.background(Color.Black.copy(alpha = 0.6f), ZenithShapeMedium).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        when (indicator) {
            is GestureIndicator.Brightness -> {
                Icon(Icons.Default.BrightnessHigh, null, tint = ZenithOnSurface)
                Spacer(Modifier.width(ZenithDimens.paddingS))
                Text("${(indicator.value * 100).roundToInt()}%", color = ZenithOnSurface)
            }
            is GestureIndicator.Volume -> {
                Icon(Icons.Default.VolumeUp, null, tint = ZenithOnSurface)
                Spacer(Modifier.width(ZenithDimens.paddingS))
                Text("${(indicator.value * 100).roundToInt()}%", color = ZenithOnSurface)
            }
            is GestureIndicator.Skip -> {
                Text(if (indicator.seconds < 0) "◄◄  ${-indicator.seconds} с" else "${indicator.seconds} с  ►►", color = ZenithOnSurface)
            }
            is GestureIndicator.Seek -> {
                val sign = if (indicator.deltaMs >= 0) "+" else "-"
                Text("$sign${formatSeekMs(abs(indicator.deltaMs))}  →  ${formatSeekMs(indicator.targetMs)}", color = ZenithOnSurface)
            }
        }
    }
}

private fun formatSeekMs(ms: Long): String {
    val totalSeconds = ms / 1000
    val m = totalSeconds / 60; val s = totalSeconds % 60
    return "%d:%02d".format(m, s)
}
