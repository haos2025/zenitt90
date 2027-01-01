package com.platinum.ott.presentation.screens.player

import com.platinum.ott.ui.theme.ZenithOnSurface
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.platinum.ott.core.KeyAction
import com.platinum.ott.core.KeyContext
import com.platinum.ott.core.KeyPress
import com.platinum.ott.core.LiveArrowMode
import com.platinum.ott.core.RemoteKey
import com.platinum.ott.core.companion.LocalNetworkUtils
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.core.platform.safeRequestFocus
import com.platinum.ott.presentation.components.PlayerProgressStrip
import com.platinum.ott.core.subtitles.AutoSubtitleState
import com.platinum.ott.presentation.screens.nearby.PhoneInputOverlay
import com.platinum.ott.sync.local.LocalProto
import com.platinum.ott.ui.theme.ZenithDurationMedium
import com.platinum.ott.ui.theme.ZenithEasingStandard
import com.platinum.ott.ui.theme.ZenithShapeMedium
import com.platinum.ott.ui.theme.ZenithShapeSmall
import com.platinum.ott.ui.theme.ZenithSurface
import androidx.tv.material3.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Плеер ТВ. Оверлей управления — двухуровневый (модель Б), содержимое зависит от
 * типа воспроизведения (PlayerKind: фильм / сериал / эфир / запись):
 *
 *  Фокус Compose всегда на корне экрана; подсвеченная кнопка оверлея — selectedAction
 *  («виртуальный фокус», см. PlayerController.kt).
 *  Управление на видео (selectedAction == null): Влево/Вправо — перемотка ±10 с (в эфире
 *    не заняты), OK — пауза, Вниз — на ряд кнопок, Вверх — скрыть оверлей (в эфире Вверх
 *    открывает список каналов).
 *  Ряд кнопок: Влево/Вправо — выбор кнопки, OK — нажать, Вверх — назад на видео.
 *  Назад (BackHandler) — на ступень выше: закрыть модальное окно/меню → с кнопок на видео →
 *    скрыть оверлей → выйти из плеера. Скрытый оверлей показывается любой стрелкой/OK.
 *  Модальные окна (PlayerModals.kt): серии, каналы, программа канала; закрываются Назад.
 *  Menu — меню качества/звука/субтитров/скорости. CH+/CH− и цифры — каналы (эфир),
 *  медиа-клавиши работают всегда. Кнопки «Назад» на экране нет — только системная клавиша.
 */
@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun PlayerScreen(
    movieId: String,
    onBackPressed: () -> Unit,
    preferredVariantUrl: String? = null,
    catchupStartMillis: Long? = null,
    catchupEndMillis: Long? = null,
    onOpenEpg: () -> Unit = {},
    viewModel: PlayerViewModel = hiltViewModel()
) {
    com.platinum.ott.core.platform.KeepScreenOnEffect()
    // Экран плеера закрыт — поток сразу замолкает и недогруженный выбор канала отменяется (не ждём, пока система освободит ViewModel).
    androidx.compose.runtime.DisposableEffect(viewModel) { onDispose { viewModel.stopForExit() } }
    LaunchedEffect(movieId) { viewModel.loadMovie(movieId, preferredVariantUrl, catchupStartMillis, catchupEndMillis) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
    val mediaBadges by viewModel.mediaBadges.collectAsStateWithLifecycle()
    // PROMPT_SUBTITLES.md, подзадача 8.
    val autoSubtitleState by viewModel.autoSubtitleState.collectAsStateWithLifecycle()
    val autoSubtitleCues by viewModel.autoSubtitleCues.collectAsStateWithLifecycle()
    val subtitleStyle by rememberSubtitleStyle()

    var currentPositionMs by remember { mutableStateOf(0L) }
    var bufferedPositionMs by remember { mutableStateOf(0L) }
    val focusRequester = remember { FocusRequester() }
    // «Виртуальный фокус» оверлея: null — управление на видео (Влево/Вправо = перемотка),
    // иначе — подсвеченная кнопка ряда. Настоящий фокус Compose всегда остаётся на корне.
    var selectedAction by remember { mutableStateOf<OverlayAction?>(null) }
    val retryFocusRequester = remember { FocusRequester() }

    // Модальные окна оверлея и их данные (null — ещё грузится).
    var modal by remember { mutableStateOf(PlayerModal.NONE) }
    // Как открыть панель каналов: сразу «Недавние» / сразу с полем поиска (кнопки «Недавние каналы» и «Поиск каналов»).
    var panelStartRecent by remember { mutableStateOf(false) }
    var panelStartSearch by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(modal) {
        if (modal != PlayerModal.CHANNELS) { panelStartRecent = false; panelStartSearch = false }
    }
    var episodes by remember { mutableStateOf<List<com.platinum.ott.domain.model.Movie>?>(null) }
    var channelsList by remember { mutableStateOf<List<com.platinum.ott.data.repository.ChannelUiItem>?>(null) }
    var programChannel by remember { mutableStateOf<com.platinum.ott.data.repository.ChannelUiItem?>(null) }
    var programs by remember { mutableStateOf<List<com.platinum.ott.data.local.entity.EpgProgramEntity>?>(null) }
    // «Сейчас / далее» для постоянной шапки оверлея на живом канале.
    var liveInfo by remember { mutableStateOf<ZapBannerInfo?>(null) }
    // Назначение кнопок: состояние текущего нажатия (короткое/долгое), см. KeyHoldState внизу файла.
    val keyHold = remember { KeyHoldState() }
    // Кнопка оверлея, с которой открыли окно/меню: после закрытия («Назад» по шагам) подсветка возвращается на неё.
    var returnAction by remember { mutableStateOf<OverlayAction?>(null) }
    // Быстрое меню: стоит ли текущее в избранном (null — неизвестно/недоступно). Грузится при открытии меню.
    var quickFavorite by remember { mutableStateOf<Boolean?>(null) }

    // Кнопки перемотки/эпизодов в капсуле — decorative (см.
    // PlayerController.kt: не получают фокус пульта напрямую, реальное
    // действие идёт через DirectionLeft/DirectionRight ниже). Короткая
    // полупрозрачная надпись по центру экрана ("10 сек" / название серии),
    // сама гаснет через 700ms — независимо от капсулы снизу, которая
    // (с четвёртого раунда) больше не автоскрывается вообще.
    var seekToast by remember { mutableStateOf<String?>(null) }
    // Таймер завязан на счётчик, а не на сам текст. Раньше эффект зависел от текста: если на стыке «таймер сбросил
    // в null» и «пришло следующее нажатие» значение снова становилось тем же «+10 сек», Compose видел его
    // неизменным, новый таймер не запускался, и надпись зависала навсегда.
    var seekToastNonce by remember { mutableStateOf(0) }
    LaunchedEffect(seekToastNonce) {
        if (seekToastNonce > 0) {
            delay(900)
            seekToast = null
        }
    }
    val showSeekToast: (String) -> Unit = { text -> seekToast = text; seekToastNonce++ }
    val restartScope = rememberCoroutineScope()

    // PROMPT_EPG.md, подзадача 6 (заппинг по номерам) — только для живых
    // каналов (movieId с префиксом "ch_", проверяется и здесь, и ещё раз в
    // PlayerViewModel.zapToChannelNumber() — UI просто не должен копить
    // буфер там, где им всё равно некому воспользоваться). До 4 цифр — при
    // достижении лимита переход происходит сразу, не дожидаясь паузы в
    // вводе; иначе после ZAP_INPUT_TIMEOUT_MS с момента последней цифры.
    // LaunchedEffect(zapBuffer) перезапускается на каждую новую цифру — тот
    // же паттерн, что и у seekToast/seekPulseNonce рядом.
    var zapBuffer by remember { mutableStateOf("") }
    LaunchedEffect(zapBuffer) {
        if (zapBuffer.isEmpty()) return@LaunchedEffect
        if (zapBuffer.length < ZAP_MAX_DIGITS) delay(ZAP_INPUT_TIMEOUT_MS)
        // «0» одной цифрой — быстрый возврат на предыдущий канал (у многих пультов нет клавиши LAST).
        zapBuffer.toIntOrNull()?.let { if (it == 0) viewModel.returnToPreviousChannel() else viewModel.zapToChannelNumber(it) }
        zapBuffer = ""
    }
    // РЕДИЗАЙН (заппинг стрелками вверх/вниз + мини-EPG баннер) — отдельно
    // от zapBuffer выше: тот показывает набираемые ЦИФРЫ (до переключения),
    // этот — результат уже СОСТОЯВШЕГОСЯ переключения (стрелками или по
    // номеру), с названием канала и текущей программой из EPG.
    val zapBannerInfo by viewModel.zapBanner.collectAsStateWithLifecycle()
    // Информационная плашка: буферизация, повтор, переключение источника.
    val statusInfo by viewModel.status.collectAsStateWithLifecycle()
    // Плашка «Следующая серия через N с» (после конца серии): OK — смотреть сразу, Назад — отмена.
    val autoNext by viewModel.autoNext.collectAsStateWithLifecycle()
    val audioIssue by viewModel.audioIssue.collectAsStateWithLifecycle()

    // Растущий прогресс-бар (PlayerController.ProgressBar, isSeekActive) —
    // seekPulseNonce увеличивается на каждое реальное нажатие
    // Left/Right-перемотки (не переключение серии — там позиция скачком
    // меняется на новую серию, "разбухание" бара в момент скачка не несёт
    // смысла скраббинга, поэтому не триггерим). LaunchedEffect перезапускается
    // на каждое новое значение nonce, поэтому при удержании клавиши
    // (повторные KeyDown от Android) индикатор остаётся включённым
    // непрерывно, гаснет только через 400ms после последнего события.
    var seekPulseNonce by remember { mutableStateOf(0) }
    var isDpadSeekActive by remember { mutableStateOf(false) }
    LaunchedEffect(seekPulseNonce) {
        if (seekPulseNonce > 0) {
            isDpadSeekActive = true
            delay(400)
            isDpadSeekActive = false
        }
    }

    // Оверлей: автоскрытие капсулы (настройка "Автоскрытие управления
    // плеера"). interactionNonce растёт на любое нажатие клавиши (см.
    // onPreviewKeyEvent ниже) — перезапускает таймер. Таймер НЕ тикает, пока
    // клавиша перемотки физически зажата (isDpadSeekActive), открыто меню
    // воспроизведения или QR телефона-компаньона — иначе капсула гасла бы
    // посреди удержания перемотки (см. комментарий вверху файла, 4-й раунд).
    val overlaySettings = remember { viewModel.overlaySettings }
    val hideDelayMs = overlaySettings.hideDelayMs ?: 0  // TV: по умолчанию не скрывать
    // У live-каналов буфер — единицы секунд, подложка не несёт смысла.
    val showBuffered = overlaySettings.showBuffered && !movieId.startsWith("ch_")
    var controlsVisible by remember { mutableStateOf(true) }
    var interactionNonce by remember { mutableStateOf(0) }

    // «Ввод с телефона» (замена QR): связанный телефон присылает ссылку на субтитры по защищённому каналу.
    // Само окно ожидания и приём — в PhoneInputOverlay.
    var showPhoneInput by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    val menuOpen = (uiState as? PlayerUiState.Ready)?.showPlaybackMenu == true
    val holdForPause = overlaySettings.keepControlsWhenPaused && !isPlaying
    val readyState = uiState as? PlayerUiState.Ready
    val isLiveKind = movieId.startsWith("ch_") && readyState != null && !readyState.isCatchup
    val modalOpen = modal != PlayerModal.NONE

    // У ExoPlayer нет готового Flow под текущую позицию — опрашиваем, но только пока она где-то видна:
    // пока показана капсула управления, либо тонкая полоска прогресса (не в прямом эфире). Раньше опрос шёл
    // всегда, каждые 500 мс, и каждый тик перекомпоновал весь экран плеера — даже при скрытом оверлее и в эфире,
    // где позиция не нужна; на слабой приставке это лишняя нагрузка.
    val needPosition = controlsVisible || (overlaySettings.showProgressStrip && !isLiveKind)
    LaunchedEffect(uiState is PlayerUiState.Ready, needPosition) {
        if (!needPosition) return@LaunchedEffect
        val interval = if (controlsVisible) 500L else 1000L
        while (uiState is PlayerUiState.Ready) {
            val pos = viewModel.exoPlayer.currentPosition.coerceAtLeast(0L)
            val buf = viewModel.exoPlayer.bufferedPosition.coerceAtLeast(0L)
            if (pos != currentPositionMs) currentPositionMs = pos
            if (buf != bufferedPositionMs) bufferedPositionMs = buf
            delay(interval)
        }
    }

    // Автоскрытие (если включено в настройках). Само «показать» делает touchControls() в
    // обработчике клавиш — этот эффект ничего не показывает насильно, поэтому ручное
    // «Вверх = скрыть» не перебивается.
    LaunchedEffect(hideDelayMs, interactionNonce, isDpadSeekActive, menuOpen, showPhoneInput, holdForPause, modalOpen, controlsVisible, uiState is PlayerUiState.Ready) {
        if (!controlsVisible || hideDelayMs <= 0 || uiState !is PlayerUiState.Ready) return@LaunchedEffect
        if (isDpadSeekActive || menuOpen || showPhoneInput || holdForPause || modalOpen) return@LaunchedEffect
        delay(hideDelayMs.toLong())
        controlsVisible = false
        selectedAction = null
        focusRequester.safeRequestFocus()
    }

    // «Сейчас / далее» на живом канале: обновляем при смене канала и раз в 30 секунд.
    LaunchedEffect(isLiveKind, readyState?.title) {
        liveInfo = null
        while (isLiveKind) {
            liveInfo = viewModel.getNowNext()
            delay(30_000)
        }
    }

    // Данные модальных окон грузим при открытии.
    LaunchedEffect(modal) {
        when (modal) {
            PlayerModal.EPISODES -> {
                episodes = null
                val sid = readyState?.seriesId
                episodes = if (sid != null) viewModel.getEpisodeList(sid) else emptyList()
            }
            // Панель каналов (ChannelsSidePanel) сама грузит данные — тот же экран, что и окно «Каналы».
            PlayerModal.CHANNELS -> {}
            PlayerModal.PROGRAM -> {
                programs = null
                val ch = viewModel.getCurrentChannel()
                programChannel = ch
                val now = System.currentTimeMillis()
                val archiveMs = (ch?.catchupDaysAvailable ?: 0).coerceAtLeast(1) * 86_400_000L
                programs = if (ch != null) viewModel.getChannelProgram(ch.id, now - archiveMs, now + 2 * 86_400_000L) else emptyList()
            }
            PlayerModal.QUICK -> {
                quickFavorite = if (viewModel.canFavoriteCurrent()) viewModel.isCurrentFavorite() else null
            }
            PlayerModal.NONE -> {}
        }
    }
    // Корень экрана должен держать фокус всегда, когда нет модального окна/меню/QR —
    // иначе клавиши пульта не дойдут до обработчика ниже.
    val isReady = uiState is PlayerUiState.Ready
    LaunchedEffect(modalOpen, menuOpen, showPhoneInput, isReady) {
        if (isReady && !modalOpen && !menuOpen && !showPhoneInput) {
            delay(30)
            focusRequester.safeRequestFocus()
        }
    }
    // В экране ошибки фокус на «Повторить», чтобы OK сразу работал.
    LaunchedEffect(uiState is PlayerUiState.Error) {
        if (uiState is PlayerUiState.Error) { delay(50); retryFocusRequester.safeRequestFocus() }
    }

    // ВИРТУАЛЬНЫЙ ФОКУС: кнопки оверлея не фокусируемые, настоящий фокус всегда на этом корне,
    // а какая кнопка подсвечена — хранит selectedAction. Так фокус нельзя «потерять» при
    // скрытии оверлея/закрытии модалки (из-за этого раньше переставали работать Вниз и Назад).
    fun touchControls() { controlsVisible = true; interactionNonce++ }
    fun hideControls() { controlsVisible = false; selectedAction = null }

    // Закрытие меню настроек после выбора пункта / по крестику: то же
    // поведение, что у «Назад» (см. BackHandler ниже, настройка backClosesAll).
    fun closeMenuAfterPick() {
        viewModel.dismissPlaybackMenu()
        val back = returnAction; returnAction = null
        // Режим «Назад по шагам»: фокус возвращается на кнопку, с которой открыли меню (а не теряется).
        selectedAction = if (overlaySettings.backClosesAll) null else back
        if (overlaySettings.backClosesAll) controlsVisible = false else touchControls()
    }

    // Назад — ступенями: QR/модалка/меню → кнопки → видео → скрыть оверлей → выйти.
    // BackHandler надёжнее, чем перехват Key.Back: работает и с жестом/системной кнопкой.
    fun handleBack() {
        val closeAll = overlaySettings.backClosesAll
        fun afterWindowClosed() {
            val back = returnAction; returnAction = null
            selectedAction = if (closeAll) null else back
            if (closeAll) controlsVisible = false else touchControls()
        }
        when {
            autoNext != null -> viewModel.cancelAutoNext()
            uiState !is PlayerUiState.Ready -> onBackPressed()
            showPhoneInput -> { showPhoneInput = false; afterWindowClosed() }
            modal != PlayerModal.NONE -> { modal = PlayerModal.NONE; afterWindowClosed() }
            menuOpen -> { viewModel.dismissPlaybackMenu(); afterWindowClosed() }
            selectedAction != null -> { selectedAction = null; touchControls() }
            controlsVisible -> hideControls()
            else -> onBackPressed()
        }
    }
    BackHandler(enabled = true) { handleBack() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                // Нажатие, которое уже сработало как «долгое», дальше (повторы и отпускание) никому не отдаём:
                // иначе открывшееся окно (список каналов, быстрое меню) получило бы «хвост» этого нажатия и само
                // нажало бы строку под фокусом. Новое нажатие той же клавиши снимает защиту.
                val swallowed = keyHold.swallow
                if (swallowed != null && event.key == swallowed) {
                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                        keyHold.swallow = null
                    } else {
                        if (event.type == KeyEventType.KeyUp) keyHold.swallow = null
                        return@onPreviewKeyEvent true
                    }
                }
                // Пока идёт отсчёт автозапуска: OK — следующая серия сразу, Назад — отмена (остаёмся на этой серии).
                if (autoNext != null) {
                    if (event.key == Key.Back) { if (event.type == KeyEventType.KeyDown) viewModel.cancelAutoNext(); return@onPreviewKeyEvent true }
                    if (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter) {
                        if (event.type == KeyEventType.KeyDown) viewModel.playNextNow()
                        return@onPreviewKeyEvent true
                    }
                }
                // «Назад» в окне (меню/каналы/серии/программа/QR) закрывает его сразу, до того как
                // Compose успеет сначала снять фокус с элемента (из-за этого было два нажатия).
                if (event.key == Key.Back && (showPhoneInput || modal != PlayerModal.NONE || menuOpen)) {
                    if (event.type == KeyEventType.KeyDown) handleBack()
                    return@onPreviewKeyEvent true
                }
                if (event.type == KeyEventType.KeyDown) interactionNonce++
                false
            }
            .onKeyEvent { event ->
                // Отпускание клавиши: если у неё есть долгое назначение и долгое не сработало — выполняем короткое.
                if (event.type == KeyEventType.KeyUp) {
                    val pending = keyHold.pendingShort
                    if (pending != null && pending == event.key) {
                        val run = keyHold.pendingRun
                        keyHold.pendingShort = null
                        keyHold.pendingRun = null
                        run?.invoke()
                        return@onKeyEvent true
                    }
                    return@onKeyEvent false
                }
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val ready = uiState as? PlayerUiState.Ready ?: return@onKeyEvent false
                val isChannel = movieId.startsWith("ch_")

                // Поверх экрана модальное окно / QR / меню — клавиши отдаём им (Назад — в BackHandler).
                if (showPhoneInput || modal != PlayerModal.NONE) return@onKeyEvent false
                if (ready.showPlaybackMenu) {
                    return@onKeyEvent if (event.key == Key.Menu) { viewModel.dismissPlaybackMenu(); true } else false
                }
                if (event.key == Key.Menu) { viewModel.togglePlaybackMenu(); return@onKeyEvent true }

                // Медиа-клавиши и CH+/CH− — всегда.
                when (event.key) {
                    Key.MediaPlay -> { viewModel.exoPlayer.play(); return@onKeyEvent true }
                    Key.MediaPause -> { viewModel.exoPlayer.pause(); return@onKeyEvent true }
                    Key.MediaPlayPause -> { touchControls(); viewModel.togglePlayPause(); return@onKeyEvent true }
                    Key.MediaFastForward -> { if (isChannel && !ready.isCatchup) return@onKeyEvent false; viewModel.seekForward(); showSeekToast("+10 сек"); return@onKeyEvent true }
                    Key.MediaRewind -> {
                        // В прямом эфире «Перемотка» = смотреть текущую передачу с начала (архив канала).
                        if (isChannel && !ready.isCatchup) {
                            restartScope.launch {
                                val problem = viewModel.restartCurrentProgram()
                                showSeekToast(problem ?: "С начала передачи")
                            }
                            return@onKeyEvent true
                        }
                        viewModel.seekBackward(); showSeekToast("-10 сек"); return@onKeyEvent true
                    }
                    Key.ChannelUp -> { if (isChannel) { viewModel.zapToNextChannel(); touchControls(); return@onKeyEvent true } else return@onKeyEvent false }
                    Key.ChannelDown -> { if (isChannel) { viewModel.zapToPreviousChannel(); touchControls(); return@onKeyEvent true } else return@onKeyEvent false }
                    // Клавиша «LAST» (KEYCODE_LAST_CHANNEL) — предыдущий канал.
                    Key(android.view.KeyEvent.KEYCODE_LAST_CHANNEL) -> { if (isChannel && viewModel.returnToPreviousChannel()) { touchControls(); return@onKeyEvent true } else return@onKeyEvent false }
                    else -> {}
                }

                val kind = playerKindOf(movieId, ready)
                val actions = overlayActions(kind, ready.previousEpisodeId != null, ready.nextEpisodeId != null, ready.audioTracks.isNotEmpty(), ready.subtitleTracks.isNotEmpty(), ready.subtitlesEnabled)
                val canSeek = !isChannel || ready.isCatchup
                val isCenter = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter

                // Оверлей скрыт: любая стрелка/OK сначала его показывает (OK ещё и ставит паузу/play,
                // Влево/Вправо — перематывают, в эфире Вверх сразу открывает «Каналы»).
                val sel = selectedAction
                if (sel != null && controlsVisible) {
                    // Кнопки ряда.
                    val idx = actions.indexOf(sel).let { if (it < 0) actions.indexOf(OverlayAction.PLAY).coerceAtLeast(0) else it }
                    return@onKeyEvent when {
                        event.key == Key.DirectionRight -> { selectedAction = actions[(idx + 1).coerceAtMost(actions.lastIndex)]; touchControls(); true }
                        event.key == Key.DirectionLeft -> { selectedAction = actions[(idx - 1).coerceAtLeast(0)]; touchControls(); true }
                        event.key == Key.DirectionUp -> { selectedAction = null; touchControls(); true }
                        event.key == Key.DirectionDown -> { touchControls(); true }
                        isCenter -> {
                            touchControls()
                            // Зажатое OK не должно «нажимать» кнопку повторно.
                            if (event.nativeKeyEvent.repeatCount > 0) return@onKeyEvent true
                            // Запоминаем кнопку, открывающую окно/меню: после закрытия подсветка вернётся на неё.
                            returnAction = when (actions[idx]) {
                                OverlayAction.EPISODES, OverlayAction.CHANNELS, OverlayAction.PROGRAM,
                                OverlayAction.SUBTITLES, OverlayAction.AUDIO, OverlayAction.QUALITY, OverlayAction.SPEED -> actions[idx]
                                else -> null
                            }
                            when (actions[idx]) {
                                OverlayAction.PLAY -> viewModel.togglePlayPause()
                                OverlayAction.PREV -> viewModel.playPreviousEpisode()
                                OverlayAction.NEXT -> viewModel.playNextEpisode()
                                OverlayAction.EPISODES -> modal = PlayerModal.EPISODES
                                OverlayAction.CHANNELS -> modal = PlayerModal.CHANNELS
                                OverlayAction.PROGRAM -> modal = PlayerModal.PROGRAM
                                OverlayAction.LIVE -> viewModel.playLive()
                                OverlayAction.SUBTITLES -> viewModel.openPlaybackMenu(PlaybackMenuTab.SUBTITLES)
                                OverlayAction.AUDIO -> viewModel.openPlaybackMenu(PlaybackMenuTab.AUDIO)
                                OverlayAction.QUALITY -> viewModel.openPlaybackMenu(PlaybackMenuTab.QUALITY)
                                OverlayAction.SPEED -> viewModel.openPlaybackMenu(PlaybackMenuTab.SPEED)
                            }
                            true
                        }
                        else -> false
                    }
                }

                // Управление «на видео».
                // В ПРЯМОМ эфире поведение стрелок задаёт настройка «Стрелки в эфире»
                // (LiveArrowMode, Настройки → Управление пультом); в фильмах, сериалах
                // и архиве стрелки всегда перематывают (см. ниже).
                val liveNow = isChannel && !ready.isCatchup
                val arrowMode = overlaySettings.liveArrowMode
                // Прежняя логика «на видео»: в эфире — режим «Стрелки в эфире», в фильмах — перемотка.
                // Работает для кнопок, у которых назначение «По режиму» (см. «Назначение кнопок»).
                fun legacyVideoKey(e: KeyEvent): Boolean {
                    val firstRepeat = e.nativeKeyEvent.repeatCount == 0 // повторы зажатой клавиши не переключают каналы
                    return when {
                        // UP_DOWN_ZAP: Вверх/Вниз заняты каналами, поэтому OK показывает оверлей и входит в его кнопки.
                        liveNow && arrowMode == LiveArrowMode.UP_DOWN_ZAP && isCenter -> {
                            if (!controlsVisible) touchControls()
                            else { selectedAction = actions.firstOrNull { it == OverlayAction.CHANNELS } ?: actions.first(); touchControls() }
                            true
                        }
                        isCenter -> { touchControls(); viewModel.togglePlayPause(); true }
                        // LEFT_RIGHT_ZAP: Вправо/Влево — следующий/предыдущий канал.
                        liveNow && arrowMode == LiveArrowMode.LEFT_RIGHT_ZAP && (e.key == Key.DirectionRight || e.key == Key.DirectionLeft) -> {
                            if (firstRepeat) {
                                if (e.key == Key.DirectionRight) viewModel.zapToNextChannel() else viewModel.zapToPreviousChannel()
                            }
                            true
                        }
                        // UP_DOWN_ZAP: Вверх/Вниз — каналы, Влево — список каналов, Вправо — программа.
                        liveNow && arrowMode == LiveArrowMode.UP_DOWN_ZAP && (e.key == Key.DirectionUp || e.key == Key.DirectionDown) -> {
                            if (firstRepeat) {
                                if (e.key == Key.DirectionUp) viewModel.zapToNextChannel() else viewModel.zapToPreviousChannel()
                            }
                            true
                        }
                        liveNow && arrowMode == LiveArrowMode.UP_DOWN_ZAP && e.key == Key.DirectionLeft -> { modal = PlayerModal.CHANNELS; true }
                        liveNow && arrowMode == LiveArrowMode.UP_DOWN_ZAP && e.key == Key.DirectionRight -> { modal = PlayerModal.PROGRAM; true }
                        // CLASSIC: Влево/Вправо в эфире ничего не делают (только показывают оверлей).
                        liveNow && arrowMode == LiveArrowMode.CLASSIC && (e.key == Key.DirectionRight || e.key == Key.DirectionLeft) -> { touchControls(); true }
                        // CLASSIC: Вверх в эфире — список каналов (как раньше).
                        liveNow && arrowMode == LiveArrowMode.CLASSIC && e.key == Key.DirectionUp -> { modal = PlayerModal.CHANNELS; true }
                        e.key == Key.DirectionRight -> {
                            touchControls()
                            if (canSeek) { showSeekToast("+10 сек"); seekPulseNonce++; viewModel.seekForward() }
                            true
                        }
                        e.key == Key.DirectionLeft -> {
                            touchControls()
                            if (canSeek) { showSeekToast("-10 сек"); seekPulseNonce++; viewModel.seekBackward() }
                            true
                        }
                        e.key == Key.DirectionDown -> {
                            if (!controlsVisible) touchControls()
                            else { selectedAction = OverlayAction.PLAY; touchControls() }
                            true
                        }
                        e.key == Key.DirectionUp -> {
                            when {
                                !controlsVisible -> touchControls()
                                else -> hideControls()
                            }
                            true
                        }
                        else -> {
                            val digit = digitFromKey(e.key)
                            if (digit != null && isChannel) {
                                zapBuffer = (zapBuffer + digit).takeLast(ZAP_MAX_DIGITS)
                                true
                            } else false
                        }
                    }
                }

                // Выполнение назначенного действия. from — какая кнопка его вызвала.
                fun perform(action: KeyAction, from: RemoteKey) {
                    when (action) {
                        KeyAction.SHOW_PANEL -> {
                            if (!controlsVisible) touchControls()
                            else {
                                // OK в эфире входит в кнопки с «Каналов», остальные кнопки — с «Воспроизведения».
                                selectedAction = if (from == RemoteKey.OK && liveNow) (actions.firstOrNull { it == OverlayAction.CHANNELS } ?: actions.first()) else OverlayAction.PLAY
                                touchControls()
                            }
                        }
                        KeyAction.TOGGLE_PANEL -> if (!controlsVisible) touchControls() else hideControls()
                        KeyAction.HIDE_PANEL -> hideControls()
                        KeyAction.PLAY_PAUSE -> { touchControls(); viewModel.togglePlayPause() }
                        KeyAction.SEEK_FORWARD, KeyAction.SEEK_BACK -> {
                            val fwd = action == KeyAction.SEEK_FORWARD
                            touchControls()
                            if (canSeek) { showSeekToast(if (fwd) "+10 сек" else "-10 сек"); seekPulseNonce++; viewModel.seekBy(if (fwd) 10_000L else -10_000L) }
                        }
                        KeyAction.NEXT_CHANNEL -> if (isChannel) viewModel.zapToNextChannel() else touchControls()
                        KeyAction.PREV_CHANNEL -> if (isChannel) viewModel.zapToPreviousChannel() else touchControls()
                        KeyAction.LAST_CHANNEL -> if (isChannel && viewModel.returnToPreviousChannel()) touchControls()
                        KeyAction.CHANNELS_LIST -> if (isChannel) { returnAction = null; modal = PlayerModal.CHANNELS } else touchControls()
                        KeyAction.CHANNEL_SEARCH -> if (isChannel) { returnAction = null; panelStartSearch = true; panelStartRecent = false; modal = PlayerModal.CHANNELS } else touchControls()
                        KeyAction.RECENT_CHANNELS -> if (isChannel) { returnAction = null; panelStartRecent = true; panelStartSearch = false; modal = PlayerModal.CHANNELS } else touchControls()
                        KeyAction.SPECIAL -> if (isChannel) { showSeekToast(viewModel.toggleCurrentSpecial()) } else touchControls()
                        KeyAction.PROGRAM -> if (isChannel) { returnAction = null; modal = PlayerModal.PROGRAM } else touchControls()
                        KeyAction.RESTART_PROGRAM -> if (liveNow) {
                            restartScope.launch { showSeekToast(viewModel.restartCurrentProgram() ?: "С начала передачи") }
                        } else touchControls()
                        KeyAction.EPISODES -> if (ready.seriesId != null) { returnAction = null; modal = PlayerModal.EPISODES } else touchControls()
                        KeyAction.NEXT_EPISODE -> if (ready.nextEpisodeId != null) viewModel.playNextEpisode() else touchControls()
                        KeyAction.PREV_EPISODE -> if (ready.previousEpisodeId != null) viewModel.playPreviousEpisode() else touchControls()
                        KeyAction.QUICK_MENU -> { returnAction = null; quickFavorite = null; modal = PlayerModal.QUICK }
                        KeyAction.PLAYBACK_MENU -> { returnAction = null; viewModel.togglePlaybackMenu() }
                        KeyAction.AUDIO -> { returnAction = null; viewModel.openPlaybackMenu(PlaybackMenuTab.AUDIO) }
                        KeyAction.SUBTITLES -> { returnAction = null; viewModel.openPlaybackMenu(PlaybackMenuTab.SUBTITLES) }
                        KeyAction.QUALITY -> { returnAction = null; viewModel.openPlaybackMenu(PlaybackMenuTab.QUALITY) }
                        KeyAction.SPEED -> { returnAction = null; viewModel.openPlaybackMenu(PlaybackMenuTab.SPEED) }
                        KeyAction.FAVORITE -> {
                            if (viewModel.canFavoriteCurrent()) restartScope.launch { showSeekToast(viewModel.toggleCurrentFavorite()) }
                            else showSeekToast("Для этого в избранное нельзя")
                        }
                        else -> {} // DEFAULT / NONE — ничего
                    }
                }

                val remote = remoteKeyOf(event.key) ?: return@onKeyEvent legacyVideoKey(event)
                val ctx = if (liveNow) KeyContext.LIVE else KeyContext.VOD
                val bindings = overlaySettings.keyBindings
                val shortAction = bindings.get(remote, ctx, KeyPress.SHORT)
                val longAction = bindings.get(remote, ctx, KeyPress.LONG)
                val rep = event.nativeKeyEvent.repeatCount

                // Долгое назначение есть: короткое выполняем при отпускании (если долгое не успело сработать).
                if (bindings.hasLong(remote, ctx)) {
                    if (rep == 0) {
                        keyHold.pendingShort = event.key
                        keyHold.longFired = false
                        keyHold.pendingRun = { if (shortAction == KeyAction.DEFAULT) legacyVideoKey(event) else perform(shortAction, remote) }
                    } else if (keyHold.pendingShort == event.key && !keyHold.longFired) {
                        keyHold.longFired = true
                        keyHold.pendingShort = null
                        keyHold.pendingRun = null
                        keyHold.swallow = event.key
                        perform(longAction, remote)
                    }
                    return@onKeyEvent true
                }

                // В фильмах «По режиму» для Влево/Вправо = перемотка (при удержании ускоряется).
                val effShort = if (shortAction == KeyAction.DEFAULT && !liveNow && remote == RemoteKey.LEFT) KeyAction.SEEK_BACK
                    else if (shortAction == KeyAction.DEFAULT && !liveNow && remote == RemoteKey.RIGHT) KeyAction.SEEK_FORWARD
                    else shortAction
                when (effShort) {
                    KeyAction.DEFAULT -> legacyVideoKey(event)
                    KeyAction.SEEK_FORWARD, KeyAction.SEEK_BACK -> {
                        val fwd = effShort == KeyAction.SEEK_FORWARD
                        touchControls()
                        if (canSeek) {
                            val t = event.nativeKeyEvent.eventTime
                            if (rep == 0) { keyHold.seekAccumMs = 0L; keyHold.lastSeekAt = 0L }
                            // Удержание: шаг растёт 10 → 30 → 60 → 120 с, не чаще раза в SEEK_REPEAT_MS.
                            if (rep == 0 || t - keyHold.lastSeekAt >= SEEK_REPEAT_MS) {
                                val step = if (rep == 0) 10_000L else seekStepForHold(t - event.nativeKeyEvent.downTime)
                                keyHold.lastSeekAt = t
                                keyHold.seekAccumMs += step
                                seekPulseNonce++
                                viewModel.seekBy(if (fwd) step else -step)
                                showSeekToast(formatSeekToast(fwd, keyHold.seekAccumMs, step))
                            }
                        }
                        true
                    }
                    else -> {
                        // Остальные действия — один раз на нажатие (повторы зажатой клавиши не срабатывают).
                        if (rep == 0) perform(effShort, remote)
                        true
                    }
                }
            }
    ) {
        // PlayerView через TextureView (не SurfaceView) — см.
        // res/layout/player_view_texture.xml, обходит частичное
        // перекрытие Compose-контента на слабых TV-чипах.
        AndroidView(
            factory = { ctx ->
                android.view.LayoutInflater.from(ctx)
                    .inflate(
                        if (com.platinum.ott.core.PlaybackPrefs.videoOutput == com.platinum.ott.core.PlaybackPrefs.VideoOutput.SURFACE)
                            com.platinum.ott.R.layout.player_view_surface else com.platinum.ott.R.layout.player_view_texture,
                        null
                    ) as PlayerView
            },
            update = {
                it.player = viewModel.exoPlayer
                it.keepScreenOn = true
                applySubtitleStyle(it, subtitleStyle)
                // Системный View не должен забирать фокус пульта у корня Compose.
                it.isFocusable = false
                it.isFocusableInTouchMode = false
                it.descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
            },
            modifier = Modifier.fillMaxSize()
        )
        when (val state = uiState) {
            is PlayerUiState.Loading -> Box(Modifier.fillMaxSize().background(Color.Black.copy(0.6f)), Alignment.Center) { Text("Подготовка...", color = ZenithOnSurface) }
            is PlayerUiState.Error -> Box(Modifier.fillMaxSize().background(Color.Black.copy(0.8f)), Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("⚠ ${state.message}", color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(ZenithDimens.paddingM))
                    Row(horizontalArrangement = Arrangement.spacedBy(ZenithDimens.paddingSM)) {
                        Button(onClick = { viewModel.loadMovie(movieId, catchupStartMillis = catchupStartMillis, catchupEndMillis = catchupEndMillis) }, modifier = Modifier.focusRequester(retryFocusRequester)) { Text("Повторить") }
                    }
                }
            }
            is PlayerUiState.Ready -> {
                PlayerController(
                    isVisible = controlsVisible,
                    selected = selectedAction,
                    kind = playerKindOf(movieId, state),
                    isPlaying = isPlaying,
                    currentPositionMs = currentPositionMs,
                    durationMs = viewModel.exoPlayer.duration.coerceAtLeast(0L),
                    title = state.title,
                    hasNextEpisode = state.nextEpisodeId != null,
                    hasPreviousEpisode = state.previousEpisodeId != null,
                    hasAudioChoice = state.audioTracks.isNotEmpty(),
                    hasSubtitleChoice = state.subtitleTracks.isNotEmpty(),
                    liveInfo = liveInfo,
                    isSeekActive = isDpadSeekActive,
                    bufferedPositionMs = if (showBuffered) bufferedPositionMs else 0L,
                    subtitlesEnabled = state.subtitlesEnabled,
                    playbackSpeed = state.playbackSpeed,
                    badges = mediaBadges,
                    modifier = Modifier.fillMaxSize()
                )
                // Тонкая полоска прогресса — видна только пока капсула спрятана
                // (при постоянной капсуле у неё есть собственный прогресс-бар).
                if (!controlsVisible && overlaySettings.showProgressStrip) {
                    PlayerProgressStrip(
                        positionMs = currentPositionMs,
                        durationMs = viewModel.exoPlayer.duration.coerceAtLeast(0L),
                        thickness = overlaySettings.progressStripDp.dp,
                        color = MaterialTheme.colorScheme.primary,
                        bufferedMs = if (showBuffered) bufferedPositionMs else 0L,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
                when (modal) {
                    PlayerModal.EPISODES -> EpisodesModal(
                        seriesTitle = state.title, episodes = episodes, currentId = viewModel.currentId,
                        onPick = { m -> modal = PlayerModal.NONE; selectedAction = null; viewModel.playEpisode(m.id) }
                    )
                    PlayerModal.CHANNELS -> ChannelsSidePanel(
                        onPick = { id -> modal = PlayerModal.NONE; selectedAction = null; viewModel.switchToChannelById(id) },
                        startCategory = if (panelStartRecent) com.platinum.ott.presentation.screens.channels.PANEL_START_RECENT else null,
                        startSearch = panelStartSearch,
                        onOpenEpg = { modal = PlayerModal.NONE; onOpenEpg() }
                    )
                    PlayerModal.PROGRAM -> ProgramModal(
                        channel = programChannel, programs = programs, nowMs = System.currentTimeMillis(),
                        watchingCatchup = state.isCatchup,
                        onWatchLive = { modal = PlayerModal.NONE; viewModel.playLive() },
                        onWatchCatchup = { startMs, endMs -> modal = PlayerModal.NONE; viewModel.playCatchup(startMs, endMs) }
                    )
                    PlayerModal.QUICK -> QuickMenuModal(
                        title = state.title.ifBlank { "Быстрое меню" },
                        items = buildList {
                            if (viewModel.canFavoriteCurrent()) {
                                add(QuickMenuItem(if (quickFavorite == true) "Убрать из избранного" else "В избранное") {
                                    modal = PlayerModal.NONE
                                    restartScope.launch { showSeekToast(viewModel.toggleCurrentFavorite()) }
                                })
                            }
                            if (state.audioTracks.isNotEmpty()) {
                                add(QuickMenuItem("Аудиодорожка", "${state.audioTracks.size}") { modal = PlayerModal.NONE; viewModel.openPlaybackMenu(PlaybackMenuTab.AUDIO) })
                            }
                            add(QuickMenuItem("Субтитры", if (state.subtitleTracks.isEmpty()) "нет дорожек" else if (state.subtitlesEnabled) "включены" else "выключены") {
                                modal = PlayerModal.NONE; viewModel.openPlaybackMenu(PlaybackMenuTab.SUBTITLES)
                            })
                            if (state.variants.size > 1) {
                                add(QuickMenuItem("Качество", resolutionLabel(viewModel.exoPlayer.videoSize)) { modal = PlayerModal.NONE; viewModel.openPlaybackMenu(PlaybackMenuTab.QUALITY) })
                            }
                            add(QuickMenuItem("Все настройки воспроизведения") { modal = PlayerModal.NONE; viewModel.togglePlaybackMenu() })
                        }
                    )
                    PlayerModal.NONE -> {}
                }
                if (state.showPlaybackMenu) {
                    PlaybackMenuOverlay(
                        requestedTab = state.menuTab,
                        isLiveLike = playerKindOf(movieId, state).let { it == PlayerKind.LIVE || it == PlayerKind.CATCHUP },
                        speedAvailable = playerKindOf(movieId, state) != PlayerKind.LIVE,
                        onTabChange = { viewModel.setMenuTab(it) },
                        variants = state.variants,
                        currentVariant = state.currentVariant,
                        currentResolution = resolutionLabel(viewModel.exoPlayer.videoSize),
                        onSelectVariant = { viewModel.selectQuality(it); closeMenuAfterPick() },
                        audioTracks = state.audioTracks,
                        onSelectAudio = { viewModel.selectAudioTrack(it); closeMenuAfterPick() },
                        subtitleTracks = state.subtitleTracks,
                        subtitlesEnabled = state.subtitlesEnabled,
                        onSelectSubtitle = { viewModel.selectSubtitleTrack(it); closeMenuAfterPick() },
                        onDisableSubtitles = { viewModel.disableSubtitles(); closeMenuAfterPick() },
                        onRequestExternalSubtitleFromPhone = { viewModel.dismissPlaybackMenu(); showPhoneInput = true },
                        playbackSpeed = state.playbackSpeed,
                        onSelectSpeed = { viewModel.setPlaybackSpeed(it); closeMenuAfterPick() },
                        onDismiss = { closeMenuAfterPick() },
                        modifier = Modifier.fillMaxSize(),
                        autoSubtitleState = autoSubtitleState,
                        onCreateSubtitles = { viewModel.enableAutoSubtitles(); closeMenuAfterPick() }
                    )
                }
                if (showPhoneInput) {
                    PhoneInputOverlay(
                        mode = LocalProto.INPUT_SUBTITLE,
                        prompt = "Введите на телефоне ссылку на файл субтитров (.srt, .vtt)",
                        onText = { url -> viewModel.loadExternalSubtitle(url); showPhoneInput = false },
                        onDismiss = { showPhoneInput = false },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        // PROMPT_SUBTITLES.md, подзадача 8 — AI-сгенерированные реплики
        // (оркестратор, подзадача 6) рендерятся отдельным текстовым слоем,
        // НЕ через ExoPlayer/SubtitleView: тот показывает только статичную
        // дорожку, известную заранее (встроенную или загруженную целиком
        // через loadExternalSubtitle — в т.ч. найденную OpenSubtitles, см.
        // подзадачу 1) — AI-путь копит реплики прогрессивно, список
        // растёт по ходу просмотра, готового файла для ExoPlayer нет.
        // Пока используется OpenSubtitles (autoSubtitleCues пуст всегда в
        // этом случае — оркестратор туда ничего не пишет), это условие
        // просто не сработает — двойного рендера с родной дорожкой не будет.
        // Сдвиг по времени из настроек: положительный — субтитры позже.
        AutoSubtitleLayer(autoSubtitleCues, viewModel.exoPlayer, baseSp = 24f)

        // Нет поддерживаемой аудиодорожки — объясняем, почему тишина.
        if (audioIssue != null && uiState is PlayerUiState.Ready) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = ZenithDimens.paddingL)
                    .clip(ZenithShapeMedium)
                    .background(ZenithSurface.copy(alpha = 0.9f))
                    .padding(horizontal = ZenithDimens.paddingL, vertical = ZenithDimens.paddingSM)
            ) {
                Text(text = audioIssue ?: "", style = MaterialTheme.typography.bodyMedium, color = ZenithOnSurface)
            }
        }
        // Короткая надпись по центру экрана на DirectionLeft/DirectionRight
        // Motion.kt (PROMPT_DESIGN_SYSTEM.md, подзадача 2) — та же
        // осознанная замена дефолтного FastOutSlowInEasing на единую
        // ZenithEasingStandard, что и в PlayerController.kt/
        // PhonePlayerController.kt.
        AnimatedVisibility(
            visible = seekToast != null,
            enter = fadeIn(animationSpec = tween(ZenithDurationMedium, easing = ZenithEasingStandard)),
            exit = fadeOut(animationSpec = tween(ZenithDurationMedium, easing = ZenithEasingStandard)),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Box(
                modifier = Modifier
                    .clip(ZenithShapeMedium)
                    .background(ZenithSurface.copy(alpha = 0.85f))
                    .padding(horizontal = ZenithDimens.paddingL, vertical = ZenithDimens.paddingSM)
            ) {
                Text(text = seekToast ?: "", style = MaterialTheme.typography.titleMedium, color = ZenithOnSurface)
            }
        }
        // PROMPT_EPG.md, подзадача 6 — набираемый номер канала, тот же
        // паттерн AnimatedVisibility, что и у seekToast выше.
        AnimatedVisibility(
            visible = zapBuffer.isNotEmpty(),
            enter = fadeIn(animationSpec = tween(ZenithDurationMedium, easing = ZenithEasingStandard)),
            exit = fadeOut(animationSpec = tween(ZenithDurationMedium, easing = ZenithEasingStandard)),
            modifier = Modifier.align(Alignment.TopEnd)
        ) {
            Box(
                modifier = Modifier
                    .padding(ZenithDimens.paddingL)
                    .clip(ZenithShapeMedium)
                    .background(ZenithSurface.copy(alpha = 0.85f))
                    .padding(horizontal = ZenithDimens.paddingL, vertical = ZenithDimens.paddingSM)
            ) {
                Text(text = "Канал: $zapBuffer", style = MaterialTheme.typography.titleMedium, color = ZenithOnSurface)
            }
        }
        autoNext?.let { info ->
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(ZenithDimens.paddingL)
                    .width(420.dp)
                    .clip(ZenithShapeMedium)
                    .background(ZenithSurface.copy(alpha = 0.95f))
                    .padding(ZenithDimens.paddingM)
            ) {
                Text("Следующая серия через ${info.secondsLeft} с", style = MaterialTheme.typography.titleMedium, color = ZenithOnSurface)
                Text(info.title, style = MaterialTheme.typography.bodyMedium, color = ZenithOnSurface.copy(alpha = 0.75f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(ZenithDimens.paddingS))
                LinearProgressIndicator(
                    progress = { 1f - (info.secondsLeft - 1) / 5f },
                    modifier = Modifier.fillMaxWidth().height(3.dp)
                )
                Spacer(Modifier.height(ZenithDimens.paddingS))
                Text("OK — смотреть сразу · Назад — отмена", style = MaterialTheme.typography.bodySmall, color = ZenithOnSurface.copy(alpha = 0.6f))
            }
        }
        // Информационная плашка статуса потока (справа сверху, чтобы не пересекаться с баннером переключения слева).
        AnimatedVisibility(
            visible = statusInfo != null,
            enter = fadeIn(animationSpec = tween(ZenithDurationMedium, easing = ZenithEasingStandard)),
            exit = fadeOut(animationSpec = tween(ZenithDurationMedium, easing = ZenithEasingStandard)),
            modifier = Modifier.align(Alignment.TopEnd)
        ) {
            statusInfo?.let { st ->
                val dotColor = when (st.kind) {
                    PlayerStatusKind.ERROR -> MaterialTheme.colorScheme.error
                    PlayerStatusKind.WARN -> androidx.compose.ui.graphics.Color(0xFFFFB74D)
                    PlayerStatusKind.INFO -> MaterialTheme.colorScheme.primary
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(top = ZenithDimens.paddingL, start = ZenithDimens.paddingL, end = ZenithDimens.paddingL)
                        .clip(ZenithShapeMedium)
                        .background(ZenithSurface.copy(alpha = 0.92f))
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(dotColor))
                    Spacer(Modifier.width(10.dp))
                    Text(st.text, style = MaterialTheme.typography.bodyLarge, color = ZenithOnSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        // РЕДИЗАЙН (заппинг) — сам баннер переключения, с логотипом/номером,
        // текущей программой и её прогрессом (по времени ПРОГРАММЫ, не
        // видео), и следующей программой, если EPG для канала есть.
        AnimatedVisibility(
            visible = zapBannerInfo != null,
            enter = fadeIn(animationSpec = tween(ZenithDurationMedium, easing = ZenithEasingStandard)),
            exit = fadeOut(animationSpec = tween(ZenithDurationMedium, easing = ZenithEasingStandard)),
            modifier = Modifier.align(Alignment.TopStart)
        ) {
            zapBannerInfo?.let { info ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(ZenithDimens.paddingL)
                        .width(380.dp)
                        .clip(ZenithShapeMedium)
                        .background(ZenithSurface.copy(alpha = 0.92f))
                        .padding(ZenithDimens.paddingM)
                ) {
                    Box(
                        modifier = Modifier.size(52.dp).clip(ZenithShapeSmall).background(ZenithOnSurface.copy(alpha = 0.08f)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (info.channelLogo != null) {
                            AsyncImage(
                                model = info.channelLogo, contentDescription = null, contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(0.75f)
                            )
                        } else {
                            Text("${info.channelNumber}", style = MaterialTheme.typography.titleMedium, color = ZenithOnSurface)
                        }
                    }
                    Spacer(Modifier.width(ZenithDimens.paddingM))
                    Column(Modifier.weight(1f)) {
                        Text(info.channelName, style = MaterialTheme.typography.titleMedium, color = ZenithOnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (info.currentProgramTitle != null) {
                            Text(info.currentProgramTitle, style = MaterialTheme.typography.bodyMedium, color = ZenithOnSurface.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (info.currentProgramProgress != null) {
                                LinearProgressIndicator(
                                    progress = { info.currentProgramProgress },
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(3.dp)
                                )
                            }
                            if (info.nextProgramTitle != null) {
                                Text(
                                    "Далее: ${info.nextProgramTitle}",
                                    style = MaterialTheme.typography.labelSmall, color = ZenithOnSurface.copy(alpha = 0.5f),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                        } else {
                            Text("Нет данных о программе передач", style = MaterialTheme.typography.labelSmall, color = ZenithOnSurface.copy(alpha = 0.5f))
                        }
                    }
                }
            }
        }
    }
}

// PROMPT_EPG.md, подзадача 6 — до 4 цифр (каналов больше 9999 у типичного
// провайдера не бывает), 1200мс — тот же порядок времени, что обычно
// используют TV-приставки для ввода номера канала на пульте.
private const val ZAP_MAX_DIGITS = 4
private const val ZAP_INPUT_TIMEOUT_MS = 1200L

// И основной цифровой ряд, и NumPad — разные пульты/эмуляторы шлют разные
// коды для "цифра 5", не полагаемся на то, что все пришлют один и тот же.
private fun digitFromKey(key: Key): Int? = when (key) {
    Key.Zero, Key.NumPad0 -> 0
    Key.One, Key.NumPad1 -> 1
    Key.Two, Key.NumPad2 -> 2
    Key.Three, Key.NumPad3 -> 3
    Key.Four, Key.NumPad4 -> 4
    Key.Five, Key.NumPad5 -> 5
    Key.Six, Key.NumPad6 -> 6
    Key.Seven, Key.NumPad7 -> 7
    Key.Eight, Key.NumPad8 -> 8
    Key.Nine, Key.NumPad9 -> 9
    else -> null
}

/** Тип воспроизводимого — по маршруту (ch_…) и состоянию плеера. */
private fun playerKindOf(movieId: String, state: PlayerUiState.Ready): PlayerKind = when {
    movieId.startsWith("ch_") -> if (state.isCatchup) PlayerKind.CATCHUP else PlayerKind.LIVE
    state.seriesId != null -> PlayerKind.SERIES
    else -> PlayerKind.MOVIE
}

/** Состояние текущего нажатия кнопки пульта (короткое/долгое назначение, перемотка при удержании). */
private class KeyHoldState {
    /** Клавиша, чьё короткое действие ждёт отпускания (у неё есть долгое назначение). */
    var pendingShort: Key? = null
    var pendingRun: (() -> Unit)? = null
    var longFired = false
    /** Клавиша, уже сработавшая как «долгая»: её повторы и отпускание не передаются дальше. */
    var swallow: Key? = null
    var lastSeekAt = 0L
    var seekAccumMs = 0L
}

private fun remoteKeyOf(key: Key): RemoteKey? = when (key) {
    Key.DirectionUp -> RemoteKey.UP
    Key.DirectionDown -> RemoteKey.DOWN
    Key.DirectionLeft -> RemoteKey.LEFT
    Key.DirectionRight -> RemoteKey.RIGHT
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> RemoteKey.OK
    else -> null
}

/** Не чаще одного шага перемотки за это время при удержании Влево/Вправо. */
private const val SEEK_REPEAT_MS = 200L

/** Шаг перемотки по времени удержания: 10 с → 30 с (с 1,5 с) → 60 с (с 4 с) → 120 с (с 8 с). */
private fun seekStepForHold(heldMs: Long): Long = when {
    heldMs < 1_500L -> 10_000L
    heldMs < 4_000L -> 30_000L
    heldMs < 8_000L -> 60_000L
    else -> 120_000L
}

/** «+1 мин 10 сек · шаг 30 с»: накопленная перемотка за это нажатие и текущий шаг. */
private fun formatSeekToast(forward: Boolean, accumMs: Long, stepMs: Long): String {
    val total = (accumMs / 1000).toInt()
    val text = if (total < 60) "$total сек" else "${total / 60} мин" + if (total % 60 != 0) " ${total % 60} сек" else ""
    val step = if (stepMs > 10_000L) " · шаг ${stepMs / 1000} с" else ""
    return (if (forward) "+" else "-") + text + step
}
