package com.platinum.ott.presentation.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.platinum.ott.core.AuthPreferences
import android.content.Context
import com.platinum.ott.core.InterfacePreferences
import com.platinum.ott.core.NetworkPreferences
import com.platinum.ott.core.NotificationPreferences
import com.platinum.ott.core.QualityPreferences
import com.platinum.ott.core.SubtitlePreferences
import com.platinum.ott.core.nextAfter
import dagger.hilt.android.qualifiers.ApplicationContext
import com.platinum.ott.core.PlayerOverlaySettings
import com.platinum.ott.core.SessionGraph
import com.platinum.ott.core.di.ThemeManager
import com.platinum.ott.domain.usecase.OtaUpdateUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface SettingsUiState { object Idle : SettingsUiState; object Loading : SettingsUiState; data class Success(val result: OtaUpdateUseCase.OtaResult) : SettingsUiState; data class Error(val message: String) : SettingsUiState }

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val sessionGraph: SessionGraph,
    private val themeManager: ThemeManager,
    // authPreferences не завязан на логин/реавторизацию (см. PreferencesModule.kt,
    // тот же аргумент, что уже был в SyncPairingViewModel) — берём его напрямую
    // Hilt-синглтоном, а не через sessionGraph, только чтобы прочитать
    // lastSyncTimestamp для статуса строки "Синхронизация" (см. ниже).
    private val authPreferences: AuthPreferences,
    private val interfacePreferences: InterfacePreferences,
    private val networkPreferences: NetworkPreferences,
    private val notificationPreferences: NotificationPreferences,
    @ApplicationContext context: Context
) : ViewModel() {
    // Настройки воспроизведения/сети/уведомлений раньше создавали
    // QualityPreferences(context) и т.п. прямо внутри composable — отдельно на ТВ и на
    // телефоне. Теперь одно место (план 09, раздел 5): оба экрана читают эти потоки.
    private val qualityPrefs = QualityPreferences(context)
    private val subtitlePrefs = SubtitlePreferences(context)

    val qualityOptions = listOf("Авто", "1080p", "720p", "480p")
    private val _quality = MutableStateFlow(qualityPrefs.getSelectedQuality() ?: "Авто")
    val quality: StateFlow<String> = _quality
    fun cycleQuality() {
        val next = qualityOptions.nextAfter(_quality.value)
        if (next == "Авто") qualityPrefs.clearSelectedQuality() else qualityPrefs.setSelectedQuality(next)
        _quality.value = next
    }

    // Выравнивание громкости каналов: Выкл / Мягкое / Сильное (применяется при следующем запуске/переключении канала).
    private val appContext = context
    private val _volumeLevel = MutableStateFlow(com.platinum.ott.core.AudioLeveler.mode(context))
    val volumeLevel: StateFlow<Int> = _volumeLevel
    fun cycleVolumeLevel() {
        val next = (_volumeLevel.value + 1) % com.platinum.ott.core.AudioLeveler.modeTitles.size
        com.platinum.ott.core.AudioLeveler.setMode(appContext, next)
        _volumeLevel.value = next
    }

    // Список каналов: где встаёт список при входе в категорию (с начала / на последний просмотренный).
    private val _categoryEntry = MutableStateFlow(com.platinum.ott.core.CategoryEntry.mode(context))
    val categoryEntry: StateFlow<Int> = _categoryEntry
    fun setCategoryEntry(mode: Int) {
        com.platinum.ott.core.CategoryEntry.setMode(appContext, mode)
        _categoryEntry.value = mode
    }

    private val _subsByDefault = MutableStateFlow(subtitlePrefs.getShowByDefault())
    val subsByDefault: StateFlow<Boolean> = _subsByDefault
    fun setSubsByDefault(enabled: Boolean) { subtitlePrefs.setShowByDefault(enabled); _subsByDefault.value = enabled }
    // Российские прокси для каналов, закрытых по гео (core/proxy). По умолчанию выключено.
    private val proxyPool = com.platinum.ott.core.proxy.ProxyPool.get(context)
    val proxyState: StateFlow<com.platinum.ott.core.proxy.ProxyPool.State> = proxyPool.state
    private val _proxyAllowHttp = MutableStateFlow(proxyPool.allowPlainHttp)
    val proxyAllowHttp: StateFlow<Boolean> = _proxyAllowHttp
    /** false — публичные прокси включать рано: сначала показать предупреждение и вызвать [acceptProxyRisk]. */
    fun setProxyEnabled(enabled: Boolean): Boolean = proxyPool.setEnabled(enabled)
    fun acceptProxyRisk() { proxyPool.acceptRisk() }
    /** Возвращает текст ошибки разбора или null, если свой прокси сохранён. */
    fun setOwnProxy(text: String): String? = proxyPool.setOwnProxy(text)
    fun clearOwnProxy() { proxyPool.clearOwnProxy() }
    fun setProxyAllowHttp(enabled: Boolean) { proxyPool.setAllowPlainHttp(enabled); _proxyAllowHttp.value = enabled }
    fun refreshProxies() { viewModelScope.launch { proxyPool.refresh() } }
    fun clearProxies() { proxyPool.clear() }

    private val _subsAutoGenerate = MutableStateFlow(subtitlePrefs.getAutoGenerate())
    val subsAutoGenerate: StateFlow<Boolean> = _subsAutoGenerate
    fun setSubsAutoGenerate(enabled: Boolean) { subtitlePrefs.setAutoGenerate(enabled); _subsAutoGenerate.value = enabled }
    /** Выкл → Готовые → Готовые + авто → Выкл (для пульта ТВ: одна строка, перебор по OK). */
    fun cycleSubsMode() {
        when {
            !_subsByDefault.value -> setSubsByDefault(true)
            !_subsAutoGenerate.value -> setSubsAutoGenerate(true)
            else -> { setSubsAutoGenerate(false); setSubsByDefault(false) }
        }
    }

    private val _newEpisodes = MutableStateFlow(notificationPreferences.isNewEpisodesEnabled())
    val newEpisodes: StateFlow<Boolean> = _newEpisodes
    fun setNewEpisodes(enabled: Boolean) { notificationPreferences.setNewEpisodesEnabled(enabled); _newEpisodes.value = enabled }

    private val timeoutOptions = listOf(10, 15, 20, 30)
    private val _timeoutSeconds = MutableStateFlow(networkPreferences.getTimeoutSeconds())
    val timeoutSeconds: StateFlow<Int> = _timeoutSeconds
    fun cycleTimeout() {
        val next = timeoutOptions.nextAfter(_timeoutSeconds.value)
        networkPreferences.setTimeoutSeconds(next)
        _timeoutSeconds.value = next
        applyNetworkTimeoutChange()
    }

    private val mobileQualityOptions = listOf("480p", "720p", "1080p", "Без ограничений")
    private val _maxMobileQuality = MutableStateFlow(qualityPrefs.getMaxQualityOnMobile())
    val maxMobileQuality: StateFlow<String> = _maxMobileQuality
    fun cycleMaxMobileQuality() {
        val next = mobileQualityOptions.nextAfter(_maxMobileQuality.value)
        qualityPrefs.setMaxQualityOnMobile(next)
        _maxMobileQuality.value = next
    }

    private val _uiState = MutableStateFlow<SettingsUiState>(SettingsUiState.Idle)
    val uiState: StateFlow<SettingsUiState> = _uiState

    fun runOtaUpdate() { viewModelScope.launch { _uiState.value = SettingsUiState.Loading; sessionGraph.otaUpdateUseCase.execute().onSuccess { _uiState.value = SettingsUiState.Success(it) }.onFailure { _uiState.value = SettingsUiState.Error(it.message ?: "Ошибка") } } }
    // logout()/isConnected() удалены вместе с кнопкой "Сменить аккаунт" и
    // секцией "Аккаунт" (см. SettingsScreen.kt) — задача "Источники"
    // (PROMPT_SOURCES_SCREEN.md) заменила единственный источник на список
    // PlaylistSource, понятия "залогинен/не залогинен" на один аккаунт
    // больше нет. sessionGraph.checkAuthUseCase/loginM3UUseCase/
    // loginXtreamUseCase/logoutUseCase и весь AuthRepository — удалены
    // отдельным аудитом позже (PROMPT_REVISION.md), после подтверждения,
    // что ничего в проекте их больше не вызывает.

    // Раньше здесь был временный двойной вызов ServiceLocator.reinitWithAuth()
    // + sessionGraph.reinitWithAuth() — тот же мост, что и в SetupViewModel.
    // ServiceLocator.kt удалён, оставлен только sessionGraph.reinitWithAuth().
    fun applyNetworkTimeoutChange() { sessionGraph.reinitWithAuth() }

    val darkThemeFlow: StateFlow<Boolean> = themeManager.darkThemeFlow

    fun setDarkTheme(enabled: Boolean) { themeManager.setDarkTheme(enabled) }

    // Оверлей плеера (TV и телефон): тот же источник — InterfacePreferences.
    // --- Внешний вид (план 11) ---
    val appearance: StateFlow<com.platinum.ott.ui.theme.AppearanceSettings> = interfacePreferences.appearance
    fun cycleSizeStep() {
        val next = (appearance.value.sizeStep + 1) % com.platinum.ott.ui.theme.SIZE_STEP_TITLES.size
        interfacePreferences.setSizeStep(next)
    }
    fun setSizeStep(step: Int) = interfacePreferences.setSizeStep(step)
    fun setAccent(accent: com.platinum.ott.ui.theme.AccentColor) = interfacePreferences.setAccent(accent)
    fun cycleAccent() {
        val all = com.platinum.ott.ui.theme.AccentColor.entries
        setAccent(all[(all.indexOf(appearance.value.accent) + 1) % all.size])
    }
    fun setFocusStyle(style: com.platinum.ott.ui.theme.FocusStyle) = interfacePreferences.setFocusStyle(style)
    fun setImageScale(mode: com.platinum.ott.ui.theme.ImageScaleMode) = interfacePreferences.setImageScale(mode)
    fun cycleImageScale() {
        val all = com.platinum.ott.ui.theme.ImageScaleMode.entries
        interfacePreferences.setImageScale(all[(all.indexOf(appearance.value.imageScale) + 1) % all.size])
    }
    fun setCardStyle(section: com.platinum.ott.ui.theme.CardSection, style: com.platinum.ott.ui.theme.CardStyle) = interfacePreferences.setCardStyle(section, style)
    fun setTvLayout(layout: com.platinum.ott.ui.theme.TvLayout) = interfacePreferences.setTvLayout(layout)
    fun cycleCardStyle(section: com.platinum.ott.ui.theme.CardSection, isTv: Boolean = true) {
        val all = com.platinum.ott.ui.theme.CardStyle.entries
        val cur = appearance.value.styleOf(section, isTv)
        interfacePreferences.setCardStyle(section, all[(all.indexOf(cur) + 1) % all.size])
    }
    fun cycleTvLayout() {
        val all = com.platinum.ott.ui.theme.TvLayout.entries
        interfacePreferences.setTvLayout(all[(all.indexOf(appearance.value.tvLayout) + 1) % all.size])
    }
    fun resetAppearance() = interfacePreferences.resetAppearance()

    private val _playerOverlay = MutableStateFlow(interfacePreferences.playerOverlaySettings())
    val playerOverlay: StateFlow<PlayerOverlaySettings> = _playerOverlay

    fun setControlsHideDelayMs(ms: Int) { interfacePreferences.controlsHideDelayMs = ms; refreshOverlay() }
    fun setShowProgressStrip(enabled: Boolean) { interfacePreferences.showProgressStrip = enabled; refreshOverlay() }
    fun setProgressStripDp(dp: Int) { interfacePreferences.progressStripDp = dp; refreshOverlay() }
    fun setKeepControlsWhenPaused(enabled: Boolean) { interfacePreferences.keepControlsWhenPaused = enabled; refreshOverlay() }
    fun setShowBuffered(enabled: Boolean) { interfacePreferences.showBuffered = enabled; refreshOverlay() }
    fun setLiveArrowMode(mode: com.platinum.ott.core.LiveArrowMode) { interfacePreferences.liveArrowMode = mode; refreshOverlay() }
    fun setBackClosesAll(enabled: Boolean) { interfacePreferences.backClosesAll = enabled; refreshOverlay() }
    fun setAutoPlayNext(enabled: Boolean) { interfacePreferences.autoPlayNextEpisode = enabled; refreshOverlay() }
    fun setRemoteKeyBinding(key: com.platinum.ott.core.RemoteKey, ctx: com.platinum.ott.core.KeyContext, press: com.platinum.ott.core.KeyPress, action: com.platinum.ott.core.KeyAction) {
        interfacePreferences.setRemoteKeyBinding(key, ctx, press, action); refreshOverlay()
    }
    fun resetRemoteKeyBindings() { interfacePreferences.resetRemoteKeyBindings(); refreshOverlay() }
    private fun refreshOverlay() { _playerOverlay.value = interfacePreferences.playerOverlaySettings() }

    // Боковая панель «Каналы» в плеере ТВ: сторона и прозрачность (раньше прозрачность была кнопкой в самой панели).
    // Режим вывода видео и общий User-Agent (core/PlaybackPrefs). Смена вывода видна со следующего открытия плеера.
    private val _videoOutput = MutableStateFlow(com.platinum.ott.core.PlaybackPrefs.videoOutput)
    val videoOutput: StateFlow<com.platinum.ott.core.PlaybackPrefs.VideoOutput> = _videoOutput
    fun cycleVideoOutput() {
        val all = com.platinum.ott.core.PlaybackPrefs.VideoOutput.entries
        val next = all[(all.indexOf(_videoOutput.value) + 1) % all.size]
        com.platinum.ott.core.PlaybackPrefs.videoOutput = next
        _videoOutput.value = next
    }
    private val _liveDelay = MutableStateFlow(com.platinum.ott.core.PlaybackPrefs.liveDelaySec)
    val liveDelay: StateFlow<Int> = _liveDelay
    fun cycleLiveDelay() {
        val all = com.platinum.ott.core.PlaybackPrefs.liveDelayOptions
        val next = all[(all.indexOf(_liveDelay.value) + 1) % all.size]
        com.platinum.ott.core.PlaybackPrefs.liveDelaySec = next
        _liveDelay.value = next
    }
    private val _stallRestart = MutableStateFlow(com.platinum.ott.core.PlaybackPrefs.stallRestartSec)
    val stallRestart: StateFlow<Int> = _stallRestart
    fun cycleStallRestart() {
        val all = com.platinum.ott.core.PlaybackPrefs.stallRestartOptions
        val next = all[(all.indexOf(_stallRestart.value) + 1) % all.size]
        com.platinum.ott.core.PlaybackPrefs.stallRestartSec = next
        _stallRestart.value = next
    }
    private val _userAgentMode = MutableStateFlow(com.platinum.ott.core.PlaybackPrefs.userAgentMode)
    val userAgentMode: StateFlow<com.platinum.ott.core.PlaybackPrefs.UserAgentMode> = _userAgentMode
    fun cycleUserAgent() {
        val all = com.platinum.ott.core.PlaybackPrefs.UserAgentMode.entries
        val next = all[(all.indexOf(_userAgentMode.value) + 1) % all.size]
        com.platinum.ott.core.PlaybackPrefs.userAgentMode = next
        _userAgentMode.value = next
    }

    val progressStyleTitles = listOf(
        "Как сейчас: сплошная, круглый бегунок",
        "Градиент, круглый бегунок",
        "Градиент, бегунок-капсула",
        "Градиент, бегунок с ореолом",
        "Градиент, свечение на краю"
    )
    private val _progressStyle = MutableStateFlow(interfacePreferences.progressStyle)
    val progressStyle: StateFlow<Int> = _progressStyle
    fun cycleProgressStyle() {
        val next = (_progressStyle.value + 1) % progressStyleTitles.size
        interfacePreferences.progressStyle = next
        _progressStyle.value = next
    }

    val animationModeTitles = listOf("Выключены", "Лёгкие", "Обычные")
    private val _animationMode = MutableStateFlow(interfacePreferences.animationMode)
    val animationMode: StateFlow<Int> = _animationMode
    fun cycleAnimationMode() {
        val next = (_animationMode.value + 1) % animationModeTitles.size
        interfacePreferences.animationMode = next
        _animationMode.value = next
    }

    private val _playerMenuPill = MutableStateFlow(interfacePreferences.playerMenuPill)
    val playerMenuPill: StateFlow<Boolean> = _playerMenuPill
    fun togglePlayerMenuPill() {
        val v = !_playerMenuPill.value
        interfacePreferences.playerMenuPill = v
        _playerMenuPill.value = v
    }

    private val _channelsPanelLeft = MutableStateFlow(interfacePreferences.channelsPanelLeft)
    val channelsPanelLeft: StateFlow<Boolean> = _channelsPanelLeft
    fun setChannelsPanelLeft(left: Boolean) { interfacePreferences.channelsPanelLeft = left; _channelsPanelLeft.value = left }

    private val _channelsPanelLeftAction = MutableStateFlow(interfacePreferences.channelsPanelLeftAction)
    val channelsPanelLeftAction: StateFlow<com.platinum.ott.core.PanelKeyAction> = _channelsPanelLeftAction
    fun cycleChannelsPanelLeft() {
        val all = com.platinum.ott.core.PanelKeyAction.entries
        val next = all[(all.indexOf(_channelsPanelLeftAction.value) + 1) % all.size]
        interfacePreferences.channelsPanelLeftAction = next
        _channelsPanelLeftAction.value = next
    }

    private val _channelsPanelRight = MutableStateFlow(interfacePreferences.channelsPanelRightAction)
    val channelsPanelRight: StateFlow<com.platinum.ott.core.PanelKeyAction> = _channelsPanelRight
    fun cycleChannelsPanelRight() {
        val all = com.platinum.ott.core.PanelKeyAction.entries
        val next = all[(all.indexOf(_channelsPanelRight.value) + 1) % all.size]
        interfacePreferences.channelsPanelRightAction = next
        _channelsPanelRight.value = next
    }

    val catsCollapseTitles = listOf("Авто", "Плавно", "Мгновенно")
    private val _catsCollapseMode = MutableStateFlow(interfacePreferences.catsCollapseMode)
    val catsCollapseMode: StateFlow<Int> = _catsCollapseMode
    fun cycleCatsCollapseMode() {
        val next = (_catsCollapseMode.value + 1) % catsCollapseTitles.size
        interfacePreferences.catsCollapseMode = next
        _catsCollapseMode.value = next
    }

    val channelsPanelAlphaSteps = listOf(0.3f, 0.5f, 0.7f, 0.85f, 1f)
    private val _channelsPanelAlpha = MutableStateFlow(interfacePreferences.channelsPanelAlpha)
    val channelsPanelAlpha: StateFlow<Float> = _channelsPanelAlpha
    fun cycleChannelsPanelAlpha() {
        val cur = _channelsPanelAlpha.value
        val next = channelsPanelAlphaSteps.firstOrNull { it > cur + 0.01f } ?: channelsPanelAlphaSteps.first()
        interfacePreferences.channelsPanelAlpha = next
        _channelsPanelAlpha.value = next
    }

    // PROMPT_SETTINGS_UPGRADE.md п.5 — секции "Источники"/"Синхронизация"
    // стали навигационными строками со статусом вместо голого заголовка.
    // Источников уже может быть 0/1/много (PlaylistSource, не бинарный
    // AuthPreferences) — считаем реально сохранённые записи, не читаем
    // ничего из удалённого AuthRepository.
    private val _sourcesCount = MutableStateFlow(0)
    val sourcesCount: StateFlow<Int> = _sourcesCount

    // PROMPT_IPTV_FOUNDATION.md — тот же принцип, что и sourcesCount выше:
    // реально сохранённые записи (здесь — ПОДПИСАННЫЕ каналы, не все
    // импортированные, см. ChannelRepository.getSubscribedCount()), не
    // прогноз/кэш.
    private val _channelsCount = MutableStateFlow(0)
    val channelsCount: StateFlow<Int> = _channelsCount

    // lastSyncTimestamp пишется в SyncRepositoryImpl при каждом успешном
    // sync() (тот же источник данных, что уже читает SyncPairingViewModel
    // для своей строки "Последняя синхронизация: ...") — здесь просто
    // всплывает то же значение на экран Настроек, отдельного стейта в
    // SyncRepositoryImpl под это заводить не нужно.
    private val _lastSyncedAtMs = MutableStateFlow(authPreferences.lastSyncTimestamp)
    val lastSyncedAtMs: StateFlow<Long> = _lastSyncedAtMs

    init { refreshStatusRows() }

    // Экран Настроек — отдельный composable() в NavHost, а не сохранённая
    // вкладка с restoreState, поэтому при возврате с "Источники"/
    // "Синхронизация" он пересоздаётся заново и это вызывается снова —
    // см. LaunchedEffect(Unit) в SettingsScreen.kt/PhoneSettingsScreen.kt.
    fun refreshStatusRows() {
        viewModelScope.launch {
            _sourcesCount.value = sessionGraph.playlistSourceRepository.getAll().size
            _channelsCount.value = sessionGraph.channelRepository.getSubscribedCount()
            _lastSyncedAtMs.value = authPreferences.lastSyncTimestamp
        }
    }
}
