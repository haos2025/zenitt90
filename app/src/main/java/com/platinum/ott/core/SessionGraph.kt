package com.platinum.ott.core

import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.platinum.ott.core.js.ScriptProvider
import com.platinum.ott.core.plugin.PluginApi
import com.platinum.ott.core.plugin.PluginManager
import com.platinum.ott.core.plugin.PluginRepository
import com.platinum.ott.core.subtitles.SileroVadSegmenter
import com.platinum.ott.core.subtitles.StreamAudioExtractor
import com.platinum.ott.core.subtitles.SubtitleCueCache
import com.platinum.ott.core.subtitles.SubtitleOrchestrator
import com.platinum.ott.data.local.ZenithDatabase
import com.platinum.ott.data.remote.RetrofitFactory
import com.platinum.ott.data.remote.tmdb.TmdbApiService
import com.platinum.ott.data.remote.tmdb.TmdbInterceptor
import com.platinum.ott.data.repository.*
import com.platinum.ott.domain.repository.*
import com.platinum.ott.domain.usecase.*
import com.platinum.ott.sync.LocalSyncRepository
import com.platinum.ott.sync.SyncRepository
import com.platinum.ott.sync.SyncRepositoryImpl
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import javax.inject.Inject
import javax.inject.Singleton

/** Через сколько после создания сессии начинать фоновую сборку списка каналов (не мешает первому экрану). */
private const val CHANNELS_WARMUP_DELAY_MS = 5_000L

/**
 * Переезд ServiceLocator → Hilt завершён (см. NEXT_STEPS.md / REFACTOR_PROMPT.md,
 * задача закрыта). database/preferences сюда больше НЕ создаются сами — их
 * даёт Hilt (DatabaseModule/PreferencesModule), потому что они не зависят от
 * логина и не участвуют в reinitWithAuth(). Всё остальное ниже — дословно то,
 * что раньше делал ServiceLocator.initAuth()/reinitWithAuth(), без изменений
 * поведения.
 *
 * ServiceLocator.kt удалён из проекта. Этот класс — единственный граф
 * зависимостей, инжектится через Hilt во всех ViewModel'ях/ZenithApplication.
 */
@Singleton
class SessionGraph @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val database: ZenithDatabase,
    private val authPreferences: AuthPreferences,
    private val networkPreferences: NetworkPreferences,
    private val notificationPreferences: NotificationPreferences
) {
    lateinit var movieRepository: MovieRepository; private set
    lateinit var playlistRepository: PlaylistRepository; private set
    // Задача "Источники" (PROMPT_SOURCES_SCREEN.md) — CRUD источников,
    // отдельно от playlistRepository, который теперь только агрегирует.
    // Будет использован SourcesViewModel в подзадаче 4/5.
    lateinit var playlistSourceRepository: PlaylistSourceRepository; private set
    // IPTV-фундамент (PROMPT_IPTV_FOUNDATION.md) — дедуп/сопоставление
    // каналов между источниками по tvg-id, используется изнутри
    // playlistSourceRepository.refresh() и будет нужен напрямую следующим
    // подзадачам (UI слияния каналов, health-check).
    lateinit var channelMatchingRepository: ChannelMatchingRepository; private set
    // Скрытые каналы и категории (заменили подписки на каналы) — см. HiddenChannelsStore.
    lateinit var hiddenChannelsStore: HiddenChannelsStore; private set
    // Настройки показа плейлистов на главной (экран «Мой плейлист → Настройки на главной»).
    lateinit var homeSourceStore: HomeSourceStore; private set
    lateinit var webCatalogStore: com.platinum.ott.data.repository.WebCatalogStore; private set
    // Все каталоги «Веб-архива» (главный и дополнительные): провайдеры Zenith / Archive.org / JSON-лента.
    lateinit var catalogHub: com.platinum.ott.data.catalog.CatalogHub; private set
    lateinit var channelPolicy: ChannelPolicy; private set
    lateinit var parentalControl: ParentalControl; private set
    // Ручные правки каналов (категория, номер, порядок категорий), которые обновление источника не затирает.
    lateinit var channelUserEditsStore: ChannelUserEditsStore; private set
    // Читающая/управляющая сторона того же слоя (список каналов для UI,
    // подписка/переименование/слияние) — см. заголовок ChannelRepository.kt.
    lateinit var channelRepository: ChannelRepository; private set
    // Health-check подписанных каналов (PROMPT_IPTV_FOUNDATION.md) —
    // используется и ChannelHealthCheckWorker (по расписанию), и
    // ChannelsViewModel ("Проверить сейчас").
    lateinit var channelHealthChecker: ChannelHealthChecker; private set
    // PROMPT_EPG.md, подзадача 1 — хранение/чтение программ передач, не
    // зависит от auth ровно как и channelMatchingRepository/channelRepository/
    // channelHealthChecker выше (нужен только database.epgProgramDao()),
    // используется EpgCleanupWorker и парсерами следующих подзадач.
    lateinit var epgProgramRepository: EpgProgramRepository; private set
    lateinit var tmdbApi: TmdbApiService; private set
    lateinit var tmdbRepository: TmdbRepository; private set
    // Лента подборок (как плагин SURS для Lampa) — на том же TMDB-клиенте, что и tmdbApi.
    lateinit var feedPreferences: com.platinum.ott.feed.FeedPreferences; private set
    lateinit var feedRepository: com.platinum.ott.feed.FeedRepository; private set
    lateinit var syncRepository: SyncRepository; private set
    // Отдельный канал, независимый от syncRepository выше (PROMPT_LOCAL_SYNC_V1.md) —
    // см. обоснование в LocalSyncDtos.kt/LocalSyncRepository.kt.
    lateinit var localSyncRepository: LocalSyncRepository; private set
    lateinit var getCatalogUseCase: GetCatalogUseCase; private set
    lateinit var getPlaylistCatalogUseCase: GetPlaylistCatalogUseCase; private set
    lateinit var getMovieByIdUseCase: GetMovieByIdUseCase; private set
    lateinit var getPlayableUrlUseCase: GetPlayableUrlUseCase; private set
    lateinit var searchMoviesUseCase: SearchMoviesUseCase; private set
    lateinit var cacheManagementUseCase: CacheManagementUseCase; private set
    lateinit var otaUpdateUseCase: OtaUpdateUseCase; private set
    lateinit var favoritesUseCase: FavoritesUseCase; private set
    lateinit var watchHistoryUseCase: WatchHistoryUseCase; private set
    lateinit var syncUseCase: SyncUseCase; private set
    lateinit var seriesTrackerUseCase: SeriesTrackerUseCase; private set
    lateinit var pluginManager: PluginManager; private set
    lateinit var pluginRepository: PluginRepository; private set
    // PROMPT_SUBTITLES.md, подзадача 1 — лёгкая проверка OpenSubtitles для
    // VOD, использует тот же api/ZenithApiService, что и остальной backend-
    // трафик (ключ провайдера остаётся на backend, см. OpenSubtitlesRepository.kt).
    lateinit var openSubtitlesRepository: OpenSubtitlesRepository; private set
    lateinit var searchOpenSubtitlesUseCase: SearchOpenSubtitlesUseCase; private set
    // PROMPT_SUBTITLES.md, подзадача 6 — зависит от api (см. initAuth()),
    // поэтому lateinit, не lazy, как audioExtractor/vadSegmenter/
    // vadSegmenter ниже (те не зависят от auth вообще).
    lateinit var cloudSttRepository: CloudSttRepository; private set
    lateinit var subtitleOrchestrator: SubtitleOrchestrator; private set

    val scriptProvider: ScriptProvider by lazy { ScriptProvider(appContext) }
    val pluginApi: PluginApi by lazy { PluginApi(appContext) }
    // PROMPT_SUBTITLES.md, подзадача 2 — не зависит от auth/логина, как и
    // scriptProvider/pluginApi выше, живёт независимо от reinitWithAuth().
    @get:UnstableApi
    val audioExtractor: StreamAudioExtractor by lazy { StreamAudioExtractor(appContext) }
    // PROMPT_SUBTITLES.md, подзадача 4 — тот же принцип, что и
    // audioExtractor выше: не зависит от auth, живёт на весь процесс.
    val vadSegmenter: SileroVadSegmenter by lazy { SileroVadSegmenter(appContext) }

    // Тот же смысл, что и appScope в ServiceLocator: единственный на
    // приложение scope для fire-and-forget задачи загрузки плагинов при
    // (пере)инициализации графа.
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        initAuth()
        // Прогрев списка каналов: через несколько секунд после старта собираем его в фоне (разбор названий потоков
        // и сортировка — самая долгая часть открытия «Каналов»), чтобы к первому открытию экран показал его сразу.
        // Не мешает первому экрану: отдельный фоновый поток, с задержкой; пустой результат не запоминается.
        appScope.launch {
            kotlinx.coroutines.delay(CHANNELS_WARMUP_DELAY_MS)
            runCatching { com.platinum.ott.data.repository.ChannelListCache.load(channelRepository, maxAgeMs = Long.MAX_VALUE, storeEmpty = false) }
        }
    }

    fun initAuth() {
        val timeoutSeconds = networkPreferences.getTimeoutSeconds().toLong()
        // Настройки веб-архива: адрес сервера каталога подменяется на лету (только запросы каталога).
        webCatalogStore = com.platinum.ott.data.repository.WebCatalogStore(appContext)
        val okHttpClient = RetrofitFactory.createOkHttpClient(authPreferences, com.platinum.ott.data.remote.WebCatalogUrlInterceptor(webCatalogStore), timeoutSeconds = timeoutSeconds)
        val api = RetrofitFactory.createApi(okHttpClient)
        catalogHub = com.platinum.ott.data.catalog.CatalogHub(webCatalogStore, api, okHttpClient)
        channelUserEditsStore = ChannelUserEditsStore(appContext)
        hiddenChannelsStore = HiddenChannelsStore(appContext)
        homeSourceStore = HomeSourceStore(appContext)
        parentalControl = ParentalControl(appContext)
        hiddenChannelsStore.parental = parentalControl
        channelMatchingRepository = ChannelMatchingRepository(database.channelDao(), database.channelStreamDao(), channelUserEditsStore, database.favoritesDao(), database.watchHistoryDao(), hiddenChannelsStore)
        channelRepository = ChannelRepository(database.channelDao(), database.channelStreamDao(), hiddenChannelsStore, channelUserEditsStore, database.invalidationTracker)
        channelPolicy = ChannelPolicy(appContext, hiddenChannelsStore)
        channelRepository.policy = channelPolicy
        channelMatchingRepository.policy = channelPolicy
        channelHealthChecker = ChannelHealthChecker(database.channelDao(), database.channelStreamDao(), hiddenChannelsStore, com.platinum.ott.core.proxy.ProxyPool.get(appContext))
        channelHealthChecker.policy = channelPolicy
        epgProgramRepository = EpgProgramRepository(database.epgProgramDao())
        playlistSourceRepository = PlaylistSourceRepository(appContext, authPreferences, database.playlistSourceDao(), database.playlistMovieDao(), okHttpClient, channelMatchingRepository, epgProgramRepository)
        // Синхронно (runBlocking) и до создания playlistRepository — иначе
        // самый первый getCatalog() после обновления приложения (например,
        // из HomeViewModel сразу при старте) мог бы прочитать пустой список
        // включённых источников и на мгновение показать пустую ленту, пока
        // fire-and-forget миграция ещё не успела отработать. Сам запрос —
        // это одна дешёвая проверка COUNT(*) (не сетевой вызов), поэтому
        // блокировка потока здесь пренебрежимо короткая.
        runBlocking(Dispatchers.IO) {
            playlistSourceRepository.migrateLegacySourceIfNeeded()
        }
        // Подписок на каналы больше нет — показываем все (раньше часть каналов была «отписана»). Это запись в базу:
        // если в этот момент фоновая задача (импорт телепрограммы, проверка ссылок) держит базу на запись, главный
        // поток под runBlocking простаивал бы до «приложение не отвечает». Операция идемпотентна — делаем её фоном.
        appScope.launch { runCatching { channelMatchingRepository.subscribeAll() } }
        playlistRepository = PlaylistRepository(database.playlistSourceDao(), database.playlistMovieDao(), playlistSourceRepository)
        movieRepository = MovieRepositoryImpl(api, database.movieDao(), playlistRepository, webCatalogStore, catalogHub)
        val tmdbClient = RetrofitFactory.createOkHttpClient(authPreferences, TmdbInterceptor(), timeoutSeconds = timeoutSeconds)
        tmdbApi = RetrofitFactory.createTmdbApi(tmdbClient)
        tmdbRepository = TmdbRepositoryImpl(tmdbApi, database.metadataDao())
        feedPreferences = com.platinum.ott.feed.FeedPreferences(appContext)
        feedRepository = com.platinum.ott.feed.FeedRepository(RetrofitFactory.createFeedApi(tmdbClient), feedPreferences, appContext)
        syncRepository = SyncRepositoryImpl(
            appContext, api, database.favoritesDao(), database.watchHistoryDao(), database.syncTombstoneDao(),
            authPreferences, com.platinum.ott.sync.SyncReportStore(appContext)
        )
        getCatalogUseCase = GetCatalogUseCase(movieRepository)
        getPlaylistCatalogUseCase = GetPlaylistCatalogUseCase(playlistRepository)
        getMovieByIdUseCase = GetMovieByIdUseCase(movieRepository)
        pluginManager = PluginManager(appContext, database.pluginDao(), pluginApi)
        pluginRepository = PluginRepository(database.pluginDao(), pluginManager, pluginApi)
        // После pluginManager/pluginRepository — LocalSyncRepository зависит
        // от обоих (перестановка плагинов при applyPayload()).
        localSyncRepository = LocalSyncRepository(
            appContext, database.favoritesDao(), database.watchHistoryDao(), database.playlistSourceDao(),
            playlistSourceRepository, database.pluginDao(), pluginManager, pluginRepository,
            networkPreferences, notificationPreferences, hiddenChannelsStore,
            database.syncTombstoneDao(), authPreferences
        )
        appScope.launch { pluginManager.loadAllEnabled() }
        getPlayableUrlUseCase = GetPlayableUrlUseCase(scriptProvider, api, playlistRepository, pluginManager, getMovieByIdUseCase, database.channelDao(), database.channelStreamDao(), database.playlistSourceDao(), catalogHub)
        searchMoviesUseCase = SearchMoviesUseCase(movieRepository)
        cacheManagementUseCase = CacheManagementUseCase(appContext, database.movieDao(), database.playlistMovieDao(), database.metadataDao())
        otaUpdateUseCase = OtaUpdateUseCase(scriptProvider, api)
        favoritesUseCase = FavoritesUseCase(database.favoritesDao())
        watchHistoryUseCase = WatchHistoryUseCase(database.watchHistoryDao())
        syncUseCase = SyncUseCase(syncRepository)
        seriesTrackerUseCase = SeriesTrackerUseCase(database.seriesScheduleDao(), tmdbRepository)
        openSubtitlesRepository = OpenSubtitlesRepository(api)
        searchOpenSubtitlesUseCase = SearchOpenSubtitlesUseCase(openSubtitlesRepository)
        cloudSttRepository = CloudSttRepository(api)
        subtitleOrchestrator = SubtitleOrchestrator(
            audioExtractor = audioExtractor,
            vadSegmenter = vadSegmenter,
            openSubtitlesUseCase = searchOpenSubtitlesUseCase,
            cloudSttRepository = cloudSttRepository,
            cueCache = SubtitleCueCache(java.io.File(appContext.filesDir, "subtitle_cues")),
            sourceProfiles = com.platinum.ott.core.subtitles.SourceProfileStore(appContext),
        )
    }

    fun reinitWithAuth() {
        if (::pluginManager.isInitialized) pluginManager.destroy()
        // Локальный HTTP-сервер (если открыт экран локальной синхронизации
        // в момент реинициализации графа) не должен пережить свой
        // LocalSyncRepository — иначе порт остаётся занят "осиротевшим"
        // NanoHTTPD-инстансом.
        if (::localSyncRepository.isInitialized) localSyncRepository.stopNearby()
        initAuth()
    }
}
