package com.platinum.ott.presentation.screens.channels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.platinum.ott.core.SessionGraph
import com.platinum.ott.data.repository.ChannelHealthChecker
import com.platinum.ott.data.repository.ChannelRepository
import com.platinum.ott.data.repository.ChannelUiItem
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface ChannelsUiState {
    data object Loading : ChannelsUiState
    data class Success(val channels: List<ChannelUiItem>) : ChannelsUiState
}

@HiltViewModel
class ChannelsViewModel @Inject constructor(
    private val sessionGraph: SessionGraph,
    private val interfacePreferences: com.platinum.ott.core.InterfacePreferences
) : ViewModel() {
    /** Форма карточек каналов на ТВ — настройка живёт в «Меню каналов» (бывший «Внешний вид → Карточки: Каналы»). */
    fun setChannelCardStyle(style: com.platinum.ott.ui.theme.CardStyle) =
        interfacePreferences.setCardStyle(com.platinum.ott.ui.theme.CardSection.CHANNELS, style)

    private val repository: ChannelRepository get() = sessionGraph.channelRepository
    /** Блокировка каналов 18+ и «Особых» (переключатель в меню каналов). */
    val parental get() = sessionGraph.parentalControl
    private val healthChecker: ChannelHealthChecker get() = sessionGraph.channelHealthChecker

    private val _uiState = MutableStateFlow<ChannelsUiState>(ChannelsUiState.Loading)
    val uiState: StateFlow<ChannelsUiState> = _uiState.asStateFlow()

    // Отдельно от uiState — тот же приём, что и refreshingIds в
    // SourcesViewModel.kt: чтобы карточка/кнопка "Проверить" могла
    // показать спиннер, не перестраивая весь список на время проверки.
    private val _isChecking = MutableStateFlow(false)
    val isChecking: StateFlow<Boolean> = _isChecking.asStateFlow()

    // Названия скрытых категорий — для списка «Скрытые категории» в режиме «Править».
    private val _hiddenCategories = MutableStateFlow<List<String>>(emptyList())
    val hiddenCategories: StateFlow<List<String>> = _hiddenCategories.asStateFlow()

    // Свой порядок категорий (имена); пустой — по умолчанию, по числу каналов.
    private val _categoryOrder = MutableStateFlow<List<String>>(emptyList())
    val categoryOrder: StateFlow<List<String>> = _categoryOrder.asStateFlow()

    private val _epgBusy = MutableStateFlow(false)
    val epgBusy: kotlinx.coroutines.flow.StateFlow<Boolean> = _epgBusy
    // Увеличивается после обновления программы — экраны перечитывают «сейчас в эфире».
    private val _epgVersion = MutableStateFlow(0)
    val epgVersion: kotlinx.coroutines.flow.StateFlow<Int> = _epgVersion

    init {
        // Список каналов уже собирался в этом запуске приложения — показываем его сразу (панель в плеере
        // каждый раз создаёт ViewModel заново, и полный разбор каналов с потоками занимает заметное время),
        // а свежие данные подтягиваются следом и тихо заменяют показанные.
        cache?.let { snap ->
            _hiddenCategories.value = snap.hidden
            _categoryOrder.value = snap.order
            _uiState.value = ChannelsUiState.Success(snap.channels)
        }
        load()
        // «Занято» и обновление «сейчас в эфире» следуют общему состоянию загрузки программы.
        viewModelScope.launch {
            var was = false
            sessionGraph.playlistSourceRepository.epgStatus.collect { s ->
                _epgBusy.value = s.running
                if (was && !s.running) _epgVersion.value++
                was = s.running
            }
        }
        // Каналам без логотипа подбираем его по названию (база iptv-org), в фоне.
        sessionGraph.playlistSourceRepository.startLogoFill()
        // Программа не обновлялась больше 6 часов (или никогда) — тихо обновляем в фоне.
        viewModelScope.launch {
            try {
                sessionGraph.playlistSourceRepository.refreshEpgIfStale(6 * 3_600_000L)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
        }
    }

    /**
     * Ручное обновление программы: запускается в фоне (продолжается, даже если уйти с экрана), ход и отчёт —
     * на экране «Настройки → Телепрограмма (EPG)». Здесь только короткое сообщение.
     */
    fun refreshEpg(onResult: (String) -> Unit) {
        if (_epgBusy.value) return
        sessionGraph.playlistSourceRepository.startEpgRefresh()
        onResult("Загрузка программы запущена. Ход и отчёт — Настройки → Телепрограмма (EPG)")
    }

    private var loadJob: kotlinx.coroutines.Job? = null
    private var reloadRequested = false

    fun load() {
        // Экран и init просили загрузку одновременно — раньше разбирался весь список дважды подряд.
        // Теперь повторный запрос во время загрузки лишь помечается и выполняется один раз после неё.
        if (loadJob?.isActive == true) { reloadRequested = true; return }
        loadJob = viewModelScope.launch {
            do {
                reloadRequested = false
                loadOnce()
            } while (reloadRequested)
        }
    }

    private suspend fun loadOnce() {
        run {
            // Подписанные — сначала, внутри группы — по алфавиту; так
            // пользователь сразу видит свой рабочий список каналов, а
            // разбор кандидатов на подписку/слияние — ниже него.
            // Ошибка чтения БД не должна ронять приложение — показываем пустой список.
            val channels = try {
                repository.getAll().sortedBy { it.canonicalName.lowercase() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("ChannelsViewModel", "load failed", e)
                emptyList()
            }
            val hidden = repository.hiddenCategoryNames()
            val order = repository.categoryOrder()
            _hiddenCategories.value = hidden
            _categoryOrder.value = order
            _uiState.value = ChannelsUiState.Success(channels)
            cache = Snapshot(channels, hidden, order)
        }
    }

    private class Snapshot(val channels: List<ChannelUiItem>, val hidden: List<String>, val order: List<String>)

    private companion object {
        @Volatile private var cache: Snapshot? = null
    }

    /** «Сейчас в эфире» для строки списка (телефон): название передачи и доля прошедшего (0..1). */
    suspend fun nowPlaying(channelId: String): Pair<String, Float>? = try {
        val now = System.currentTimeMillis()
        sessionGraph.epgProgramRepository.getCurrentForChannel(channelId, now)?.let { p ->
            val total = (p.endTimeMillis - p.startTimeMillis).coerceAtLeast(1L)
            p.title to ((now - p.startTimeMillis).toFloat() / total).coerceIn(0f, 1f)
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Сейчас/далее для панели выбранного канала (ТВ). */
    data class NowNext(
        val title: String, val progress: Float, val startMs: Long, val endMs: Long,
        val description: String?, val nextTitle: String?
    )

    suspend fun nowNext(channelId: String): NowNext? = try {
        val now = System.currentTimeMillis()
        val repo = sessionGraph.epgProgramRepository
        repo.getCurrentForChannel(channelId, now)?.let { p ->
            val total = (p.endTimeMillis - p.startTimeMillis).coerceAtLeast(1L)
            val next = repo.getForChannelInRange(channelId, p.endTimeMillis, p.endTimeMillis + 6 * 3_600_000L)
                .filter { it.startTimeMillis >= p.endTimeMillis }.minByOrNull { it.startTimeMillis }
            NowNext(p.title, ((now - p.startTimeMillis).toFloat() / total).coerceIn(0f, 1f), p.startTimeMillis, p.endTimeMillis, p.description, next?.title)
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Короткая сводка «сейчас в эфире» для строки списка: название, доля прошедшего и время конца. */
    data class NowShort(val title: String, val progress: Float, val endMs: Long, val startMs: Long = 0L)

    // Кэш «сейчас в эфире»: плитки при прокрутке/перестановке то появляются, то исчезают из композиции,
    // и каждая раз за разом ходила в базу. Запись живёт 30 с и сбрасывается при обновлении программы.
    private class NowCacheEntry(val atMs: Long, val value: NowShort?, val epgVer: Int)
    private val nowCache = java.util.concurrent.ConcurrentHashMap<String, NowCacheEntry>()

    suspend fun nowShort(channelId: String): NowShort? = try {
        val now = System.currentTimeMillis()
        val ver = _epgVersion.value
        val hit = nowCache[channelId]
        if (hit != null && hit.epgVer == ver && now - hit.atMs < 30_000L && (hit.value == null || hit.value.endMs > now)) {
            hit.value?.let { v ->
                val total = (v.endMs - v.startMs).coerceAtLeast(1L)
                v.copy(progress = ((now - v.startMs).toFloat() / total).coerceIn(0f, 1f))
            }
        } else {
            val fresh = sessionGraph.epgProgramRepository.getCurrentForChannel(channelId, now)?.let { p ->
                val total = (p.endTimeMillis - p.startTimeMillis).coerceAtLeast(1L)
                NowShort(p.title, ((now - p.startTimeMillis).toFloat() / total).coerceIn(0f, 1f), p.endTimeMillis, p.startTimeMillis)
            }
            nowCache[channelId] = NowCacheEntry(now, fresh, ver)
            fresh
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Строка расписания для правой панели. */
    data class Slot(val startMs: Long, val endMs: Long, val title: String)

    /** Ближайшие передачи после текущей (для списка «далее» в панели канала). */
    suspend fun upcoming(channelId: String, limit: Int = 5): List<Slot> = try {
        val now = System.currentTimeMillis()
        sessionGraph.epgProgramRepository.getForChannelInRange(channelId, now, now + 12 * 3_600_000L)
            .filter { it.startTimeMillis > now }
            .sortedBy { it.startTimeMillis }
            .take(limit)
            .map { Slot(it.startTimeMillis, it.endTimeMillis, it.title) }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    /** Скрыть/показать канал. */
    fun setHidden(channelId: String, hidden: Boolean) {
        viewModelScope.launch { repository.setHidden(channelId, hidden); load() }
    }

    /** Скрыть/показать категорию целиком (новые каналы в ней тоже скрыты). */
    fun setCategoryHidden(category: String?, hidden: Boolean) {
        viewModelScope.launch { repository.setCategoryHidden(category, hidden); load() }
    }

    fun rename(channelId: String, name: String, regionHint: String?) {
        if (name.isBlank()) return
        viewModelScope.launch { repository.rename(channelId, name.trim(), regionHint?.trim()?.ifBlank { null }); load() }
    }

    /** Переставить канал внутри видимого списка [viewIds] на место [newIndex] (0 — первый). */
    fun reorder(viewIds: List<String>, channelId: String, newIndex: Int) {
        viewModelScope.launch { repository.reorder(viewIds, channelId, newIndex); load() }
    }

    fun setNumber(channelId: String, number: Int) {
        viewModelScope.launch { repository.setNumber(channelId, number); load() }
    }

    /** Перенести канал в другую категорию; null — «Без категории». */
    fun moveToCategory(channelId: String, category: String?) {
        viewModelScope.launch { repository.moveToCategory(channelId, category); load() }
    }

    fun renameCategory(oldName: String, newName: String) {
        viewModelScope.launch { repository.renameCategory(oldName, newName); load() }
    }

    /** Сдвинуть категорию в списке [displayed] (в том порядке, как она показана): на шаг, в начало, в конец. */
    fun moveCategory(displayed: List<String>, name: String, to: Int) {
        val from = displayed.indexOf(name)
        if (from < 0) return
        val list = displayed.toMutableList()
        list.add(to.coerceIn(0, list.lastIndex), list.removeAt(from))
        repository.setCategoryOrder(list)
        _categoryOrder.value = list
    }

    fun delete(channelId: String) {
        viewModelScope.launch { repository.delete(channelId); load() }
    }

    fun merge(sourceChannelId: String, targetChannelId: String) {
        viewModelScope.launch { repository.merge(sourceChannelId, targetChannelId); load() }
    }

    /**
     * "Проверить сейчас" на весь список — уважает бэкофф ChannelHealthChecker
     * (isDue()), то есть заведомо не перепроверит стрим, который недавно
     * уже проверялся и был жив — это НЕ принудительная проверка каждого
     * стрима без исключения, только сброс ожидания "по расписанию раз в
     * 30 минут" (ChannelHealthCheckWorker) на "прямо сейчас, раз попросили".
     */
    fun checkAll() {
        if (_isChecking.value) return
        viewModelScope.launch {
            _isChecking.value = true
            try {
                healthChecker.checkSubscribedChannels()
                load()
            } finally {
                _isChecking.value = false
            }
        }
    }

    /** Точечная проверка одного канала — из его строки/меню в списке. */
    fun checkOne(channelId: String) {
        if (_isChecking.value) return
        viewModelScope.launch {
            _isChecking.value = true
            try {
                healthChecker.checkChannel(channelId)
                load()
            } finally {
                _isChecking.value = false
            }
        }
    }
}
