package com.platinum.ott.data.repository

import android.content.Context
import com.platinum.ott.core.AuthPreferences
import com.platinum.ott.data.local.dao.PlaylistMovieDao
import com.platinum.ott.data.local.dao.PlaylistSourceDao
import com.platinum.ott.data.local.entity.EpgProgramEntity
import com.platinum.ott.data.local.entity.PlaylistMovieEntity
import com.platinum.ott.data.local.entity.PlaylistSourceEntity
import com.platinum.ott.data.playlist.EntryClassifier
import com.platinum.ott.data.playlist.EntryKind
import com.platinum.ott.data.playlist.EpgFallbackSources
import com.platinum.ott.data.playlist.EpgNameMatcher
import com.platinum.ott.data.playlist.M3uPlaylistParser
import com.platinum.ott.data.playlist.ParsedEntry
import com.platinum.ott.data.playlist.XmltvSaxParser
import com.platinum.ott.data.playlist.XtreamEpgClient
import com.platinum.ott.data.playlist.XtreamLiveStreamInfo
import com.platinum.ott.data.playlist.XtreamVodClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

// Тот же час, что и у единственного источника раньше (PlaylistRepository,
// REFRESH_TTL_MS) — плейлисты бывают большие, не гонять на каждый вход.
private const val SOURCE_REFRESH_TTL_MS = 60 * 60 * 1000L

/**
 * Состояние загрузки телепрограммы для экрана «Настройки → Телепрограмма (EPG)».
 * [lines] — журнал текущего или последнего обновления; [ok] = null, пока ни разу не запускалось.
 */
data class EpgStatus(
    val running: Boolean = false,
    val lines: List<String> = emptyList(),
    val startedAt: Long = 0L,
    val finishedAt: Long = 0L,
    val ok: Boolean? = null,
    val programs: Int = 0,
    val channelsWithEpg: Int = 0,
    val totalChannels: Int = 0
)

/** Отчёт, который при каждой новой строке публикует журнал целиком (для живого показа на экране). */
private class LiveReport(private val onChange: (List<String>) -> Unit) : ArrayList<String>() {
    override fun add(element: String): Boolean {
        val r = super.add(element)
        onChange(ArrayList(this))
        return r
    }
}

/** Итог разведения источника: сколько записей стало каналами, сколько — фильмами/сериалами. */
data class SourceSplit(val channels: Int, val vod: Int)

/** Группа (group-title) M3U-источника: счётчики по текущему разведению и текущее переопределение ("live"/"vod"/null). */
data class GroupStat(val name: String, val channels: Int, val vod: Int, val override: String?)

/**
 * До этой задачи (PROMPT_SOURCES_SCREEN.md) источник был один, его конфиг
 * целиком лежал в AuthPreferences (encrypted SharedPreferences), а фетч и
 * кэширование делал сам PlaylistRepository. Теперь это разделено:
 * PlaylistSourceRepository — CRUD источников (M3U/Xtream) + фетч контента
 * КОНКРЕТНОГО источника в playlist_movies; PlaylistRepository (соседний
 * файл) — только агрегация уже закэшированного контента всех включённых
 * источников для остального приложения.
 *
 * ВАЖНО про id (см. также комментарий у поля legacyIds в PlaylistSourceEntity):
 * M3uPlaylistParser/XtreamVodClient генерируют id БЕЗ привязки к источнику
 * ("m3u_0", "xt_123"...) — при нескольких источниках это коллизия. Для
 * НОВЫХ источников (добавленных через addM3uUrlSource/addM3uFileSource/
 * addXtreamSource) refresh() добавляет префикс sourceId и к id, и к
 * seriesId. Для мигрированного источника (legacyIds = true) префикс НЕ
 * добавляется — у текущих пользователей favorites/watch_history уже
 * ссылаются на старые id напрямую.
 */
class PlaylistSourceRepository(
    private val appContext: Context,
    private val authPreferences: AuthPreferences,
    private val sourceDao: PlaylistSourceDao,
    private val movieDao: PlaylistMovieDao,
    private val client: OkHttpClient,
    private val channelMatchingRepository: ChannelMatchingRepository,
    private val epgProgramRepository: EpgProgramRepository
) {
    // Локальные снапшоты M3U-файлов, добавленных через "Локальный файл"
    // (ACTION_OPEN_DOCUMENT). Решение сессии: копируем содержимое один раз
    // при импорте сюда, не держим persistable URI-permission на исходный
    // content:// и не перечитываем его при каждом refresh() — так снапшот
    // не зависит от того, жив ли ещё исходный файл/провайдер/флешка.
    private val snapshotDir: File by lazy {
        File(appContext.filesDir, "playlist_sources").apply { mkdirs() }
    }

    suspend fun getAll(): List<PlaylistSourceEntity> = withContext(Dispatchers.IO) { sourceDao.getAll() }

    // Итог последнего разведения каждого источника (для экрана результата после добавления).
    private val lastSplits = java.util.concurrent.ConcurrentHashMap<String, SourceSplit>()

    fun lastSplit(sourceId: String): SourceSplit? = lastSplits[sourceId]

    private fun m3uBodyFile(source: PlaylistSourceEntity): File {
        val url = source.url
        return if (url != null && url.startsWith("file://")) File(url.removePrefix("file://")) else bodySnapshotFile(source.id)
    }

    /**
     * Группы M3U-источника с числом записей-каналов и записей-фильмов по текущему разведению
     * (для экрана «Разделено неверно?»). Записи без group-title не показываются — переопределять нечего.
     */
    suspend fun getGroupStats(sourceId: String): List<GroupStat> = withContext(Dispatchers.IO) {
        val source = sourceDao.getById(sourceId) ?: return@withContext emptyList()
        if (source.type != "m3u") return@withContext emptyList()
        val file = m3uBodyFile(source)
        if (!file.exists()) return@withContext emptyList()
        val parsed = M3uPlaylistParser.parseEntries(file)
        val overrides = EntryClassifier.parseOverrides(source.groupOverrides)
        val kinds = EntryClassifier.classifyAll(parsed, source.contentKind, overrides)
        val counts = LinkedHashMap<String, IntArray>()
        parsed.forEachIndexed { i, e ->
            val g = e.rawGroup ?: return@forEachIndexed
            val a = counts.getOrPut(g) { IntArray(2) }
            if (kinds[i] == EntryKind.CHANNEL) a[0]++ else a[1]++
        }
        counts.map { (name, a) ->
            GroupStat(name, a[0], a[1], overrides[name] ?: overrides.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value)
        }.sortedBy { it.name.lowercase() }
    }

    suspend fun getContentCount(sourceId: String): Int = withContext(Dispatchers.IO) {
        movieDao.getCountBySource(sourceId)
    }

    /**
     * Разовая миграция: если PlaylistSource ещё ни одного нет, а
     * AuthPreferences уже настроен (старая схема, единственный источник) —
     * переносим его как первую запись, не теряя то, что уже подключено у
     * текущих пользователей. AuthPreferences НЕ очищается — syncToken/
     * lastSyncTimestamp там остаются нужны сами по себе (device id для
     * /sync, см. AuthPreferences.getOrCreateSyncToken()); type/host/username/
     * password/m3uUrl становятся историческими и дальше нигде не читаются,
     * но оставлены как есть — реального вреда от неиспользуемых полей нет,
     * а очистка потребовала бы отдельно доказывать, что миграция везде
     * прошла успешно.
     *
     * Идемпотентна (ранний выход по sourceDao.getCount() > 0), поэтому
     * безопасно вызывать при каждом initAuth()/reinitWithAuth().
     */
    suspend fun migrateLegacySourceIfNeeded() = withContext(Dispatchers.IO) {
        if (sourceDao.getCount() > 0) return@withContext
        val type = authPreferences.type ?: return@withContext
        val entity = when (type) {
            "m3u" -> {
                val url = authPreferences.m3uUrl ?: return@withContext
                PlaylistSourceEntity(id = UUID.randomUUID().toString(), type = "m3u", label = "Мой плейлист", url = url, priority = 0, legacyIds = true)
            }
            "xtream" -> {
                val host = authPreferences.host; val user = authPreferences.username; val pass = authPreferences.password
                if (host == null || user == null || pass == null) return@withContext
                PlaylistSourceEntity(id = UUID.randomUUID().toString(), type = "xtream", label = "Мой плейлист", host = host, username = user, password = pass, priority = 0, legacyIds = true)
            }
            else -> return@withContext
        }
        sourceDao.upsert(entity)
        // Уже закэшированные строки playlist_movies (от единственного
        // старого источника) физически принадлежат этому мигрированному
        // источнику — проставляем sourceId задним числом, ничего не
        // перекачивая заново, чтобы карточка источника в UI сразу
        // показывала реальное количество контента, а не 0 до первого
        // refresh() по TTL.
        movieDao.assignSourceIdWhereNull(entity.id)
    }

    /**
     * Та же проверка, что раньше делал AuthRepositoryImpl.validateAndSaveM3U()
     * для единственного источника — HTTP-успех + "#EXTINF" в теле (иначе это
     * не M3U). Здесь только проверка, ничего не сохраняет — вызывается ДО
     * addM3uUrlSource() из UI экрана добавления, чтобы плохой адрес не
     * попадал в список источников молча (обнаружился бы только на первом
     * фоновом refresh()).
     */
    suspend fun validateM3uUrl(url: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure(Exception("HTTP ${resp.code}"))
                val body = resp.body?.string() ?: ""
                if (!body.contains("#EXTINF")) return@withContext Result.failure(Exception("Не M3U-плейлист"))
            }
            Result.success(Unit)
        } catch (e: Exception) { Result.failure(e) }
    }

    /** Та же проверка, что раньше делал AuthRepositoryImpl.validateAndSaveXtream(). */
    suspend fun validateXtream(host: String, username: String, password: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val url = "${host.trimEnd('/')}/player_api.php?username=$username&password=$password"
            val req = Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure(Exception("HTTP ${resp.code}"))
            }
            Result.success(Unit)
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun addM3uUrlSource(label: String, url: String, isLiveChannels: Boolean = false, mode: String? = null): PlaylistSourceEntity = withContext(Dispatchers.IO) {
        val entity = PlaylistSourceEntity(
            id = UUID.randomUUID().toString(), type = "m3u", label = label, url = url, priority = nextPriority(),
            contentKind = mode ?: if (isLiveChannels) EntryClassifier.MODE_LIVE else EntryClassifier.MODE_AUTO
        )
        sourceDao.upsert(entity)
        entity
    }

    /** Итог подключения открытых источников: сколько добавлено, сколько уже было, сколько загрузилось и каналов всего. */
    data class OpenSourcesResult(val added: Int, val alreadyPresent: Int, val loaded: Int, val failed: Int, val channels: Int, val missing: List<String> = emptyList())

    /**
     * Подключает открытые русскоязычные источники (см. [com.platinum.ott.data.playlist.OpenSources]) как обычные
     * источники «только каналы» и сразу загружает. Уже подключённые (по ссылке) пропускаются. Работа идёт в фоне
     * репозитория — уход с экрана её не прерывает; [onProgress] получает текст хода загрузки.
     */
    suspend fun addOpenRussianSources(onProgress: (String) -> Unit = {}): OpenSourcesResult =
        backgroundScope.async { doAddOpenRussianSources(onProgress) }.await()

    private suspend fun doAddOpenRussianSources(onProgress: (String) -> Unit): OpenSourcesResult {
        val existing = sourceDao.getAll().mapNotNull { it.url }.map { com.platinum.ott.data.playlist.OpenSources.normalize(it) }.toSet()
        val added = ArrayList<PlaylistSourceEntity>()
        var present = 0
        for (entry in com.platinum.ott.data.playlist.OpenSources.RUSSIAN_SPEAKING) {
            if (com.platinum.ott.data.playlist.OpenSources.normalize(entry.url) in existing) { present++; continue }
            added.add(addM3uUrlSource(entry.label, entry.url, isLiveChannels = true))
        }
        var loaded = 0
        var failed = 0
        var channels = 0
        added.forEachIndexed { i, source ->
            onProgress("Загружаю «${source.label}» (${i + 1} из ${added.size})…")
            refresh(source.id, forceRefresh = true)
            val status = sourceDao.getById(source.id)?.lastRefreshStatus
            val count = runCatching { channelMatchingRepository.countStreamsBySource(source.id) }.getOrDefault(0)
            if (status == "ok" && count > 0) { loaded++; channels += count } else {
                failed++
                com.platinum.ott.core.AppLog.w("sources", "Открытый источник «${source.label}» не загрузился: ${status ?: "нет ответа"}")
            }
        }
        com.platinum.ott.core.AppLog.i("sources", "Открытые источники: добавлено ${added.size}, уже было $present, загружено $loaded, ошибок $failed, каналов $channels")
        // Обязательные каналы (Россия 1, Рен ТВ): если их ещё нет в списке — ищем во всех известных открытых списках.
        onProgress("Ищу обязательные каналы (Россия 1, Рен ТВ)…")
        val missing = runCatching { ensureMustHaveChannels(force = true) }.getOrDefault(com.platinum.ott.data.playlist.OpenSources.MUST_HAVE)
        if (missing.isNotEmpty()) com.platinum.ott.core.AppLog.w("sources", "Обязательные каналы не найдены ни в одном открытом списке: ${missing.joinToString()}")
        return OpenSourcesResult(added.size, present, loaded, failed, channels, missing)
    }

    private val mustHavePrefs by lazy { appContext.getSharedPreferences("zenith_musthave", android.content.Context.MODE_PRIVATE) }

    /**
     * Обязательные каналы (Россия 1, Рен ТВ). Если их нет в списке (или раньше уже собирался отдельный источник —
     * тогда он обновляется), ищет их во ВСЕХ известных открытых списках ([com.platinum.ott.data.playlist.MustHaveFinder.CANDIDATE_LISTS]),
     * собирает найденные потоки в небольшой источник «Открытые: обязательные каналы» и подключает/обновляет его.
     * Ничего не удаляет и не скрывает. Возвращает названия, которые так и не нашлись. Без [force] — не чаще раза в 12 часов.
     */
    suspend fun ensureMustHaveChannels(force: Boolean = false): List<String> = withContext(Dispatchers.IO) {
        val finder = com.platinum.ott.data.playlist.MustHaveFinder
        val existingKeys = channelMatchingRepository.allChannels().map { finder.key(it.canonicalName) }.toSet()
        val ownSource = sourceDao.getAll().firstOrNull { it.label == com.platinum.ott.data.playlist.OpenSources.MUST_HAVE_LABEL }
        val missing = finder.TARGETS.filter { t -> t.keys.none { it in existingKeys } }
        // Все на месте и отдельного источника нет — делать нечего. Источник есть — раз в сутки обновляем его ссылки.
        if (missing.isEmpty() && ownSource == null) return@withContext emptyList()
        val last = mustHavePrefs.getLong("last", 0L)
        val interval = if (missing.isEmpty()) 24L * 3_600_000L else 12L * 3_600_000L
        if (!force && System.currentTimeMillis() - last < interval) return@withContext missing.map { it.title }
        val wanted = if (ownSource != null) finder.TARGETS else missing
        val left = wanted.associate { it.title to finder.PER_CHANNEL_LIMIT }.toMutableMap()
        val hits = ArrayList<com.platinum.ott.data.playlist.MustHaveFinder.Hit>()
        for (url in finder.CANDIDATE_LISTS) {
            if (left.values.all { it <= 0 }) break
            val raw: String? = try {
                client.newCall(Request.Builder().url(url).build()).execute().use { resp -> if (resp.isSuccessful) resp.body?.string() else null }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                com.platinum.ott.core.AppLog.w("sources", "Обязательные каналы: список не открылся (${e.javaClass.simpleName})")
                null
            }
            val body = raw ?: continue
            // Для каналов, которых не ждём, лимит нулевой — они пропускаются.
            val limit = finder.TARGETS.associate { it.title to (left[it.title] ?: 0) }.toMutableMap()
            val found = finder.scan(body, limit)
            hits += found
            limit.forEach { (k, v) -> if (k in left) left[k] = v }
        }
        mustHavePrefs.edit().putLong("last", System.currentTimeMillis()).apply()
        val foundTitles = hits.map { it.target.title }.toSet()
        val stillMissing = missing.map { it.title }.filter { it !in foundTitles }
        if (hits.isEmpty()) return@withContext stillMissing
        val content = finder.buildM3u(hits)
        if (ownSource != null) {
            reimportFile(ownSource.id, content)
        } else {
            val src = addM3uFileSource(com.platinum.ott.data.playlist.OpenSources.MUST_HAVE_LABEL, content, isLiveChannels = true)
            refresh(src.id, forceRefresh = true)
        }
        com.platinum.ott.core.AppLog.i("sources", "Обязательные каналы: найдено потоков ${hits.size} (${foundTitles.joinToString()})")
        stillMissing
    }

    /** См. заголовок класса — снапшот копируется один раз при добавлении. */
    suspend fun addM3uFileSource(label: String, fileContent: String, isLiveChannels: Boolean = false, mode: String? = null): PlaylistSourceEntity = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val snapshotFile = File(snapshotDir, "$id.m3u")
        snapshotFile.writeText(fileContent)
        val entity = PlaylistSourceEntity(
            id = id, type = "m3u", label = label, url = "file://${snapshotFile.absolutePath}", priority = nextPriority(),
            contentKind = mode ?: if (isLiveChannels) EntryClassifier.MODE_LIVE else EntryClassifier.MODE_AUTO
        )
        sourceDao.upsert(entity)
        entity
    }

    /** Повторный импорт того же файлового источника — перезаписывает снапшот и обновляет каталог. */
    suspend fun reimportFile(sourceId: String, fileContent: String) = withContext(Dispatchers.IO) {
        val source = sourceDao.getById(sourceId) ?: return@withContext
        val path = source.url?.removePrefix("file://") ?: return@withContext
        File(path).writeText(fileContent)
        refresh(sourceId)
    }

    suspend fun addXtreamSource(label: String, host: String, username: String, password: String): PlaylistSourceEntity = withContext(Dispatchers.IO) {
        val entity = PlaylistSourceEntity(id = UUID.randomUUID().toString(), type = "xtream", label = label, host = host, username = username, password = password, priority = nextPriority())
        sourceDao.upsert(entity)
        entity
    }

    suspend fun updateLabel(sourceId: String, label: String) = withContext(Dispatchers.IO) {
        val source = sourceDao.getById(sourceId) ?: return@withContext
        sourceDao.upsert(source.copy(label = label))
    }

    suspend fun setEnabled(sourceId: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        sourceDao.setEnabled(sourceId, enabled)
        // Каналы выключенного источника исчезают из списка (и возвращаются при включении): готовый список пересобираем.
        ChannelListCache.invalidate()
    }

    // Приоритет — кнопками вверх/вниз, не drag-and-drop (см. обоснование в
    // PROMPT_SOURCES_SCREEN.md — на TV пультом перетаскивать ненадёжно),
    // поэтому реализация — перестановка значения priority с соседом по
    // списку, а не пересчёт всех строк сразу.
    suspend fun moveUp(sourceId: String) = withContext(Dispatchers.IO) { swapWithNeighbor(sourceId, up = true) }
    suspend fun moveDown(sourceId: String) = withContext(Dispatchers.IO) { swapWithNeighbor(sourceId, up = false) }

    private suspend fun swapWithNeighbor(sourceId: String, up: Boolean) {
        val ordered = sourceDao.getAll()
        val index = ordered.indexOfFirst { it.id == sourceId }
        if (index == -1) return
        val neighborIndex = if (up) index - 1 else index + 1
        if (neighborIndex < 0 || neighborIndex >= ordered.size) return
        val current = ordered[index]; val neighbor = ordered[neighborIndex]
        sourceDao.setPriority(current.id, neighbor.priority)
        sourceDao.setPriority(neighbor.id, current.priority)
    }

    private suspend fun nextPriority(): Int = (sourceDao.getMaxPriority() ?: -1) + 1

    suspend fun delete(sourceId: String) = withContext(Dispatchers.IO) {
        val source = sourceDao.getById(sourceId) ?: return@withContext
        movieDao.deleteBySource(sourceId)
        source.url?.let { url -> if (url.startsWith("file://")) runCatching { File(url.removePrefix("file://")).delete() } }
        runCatching { deleteBodySnapshots(sourceId) }
        // Каналы источника уходят вместе с ним; неподписанные сироты чистятся, подписанные остаются.
        runCatching { channelMatchingRepository.clearSourceAndCleanOrphans(sourceId) }
        sourceDao.deleteById(sourceId)
    }

    // ФИКС (аудит): раньше — sourceDao.getEnabled().forEach { refresh(...) },
    // строго по очереди. Источники независимы (каждый пишет только в свои
    // строки по sourceId), поэтому при нескольких источниках это была
    // самостоятельная причина "IPTV долго обновляется" — M3U/Xtream VOD/
    // live/EPG одного источника ждали своей очереди, пока полностью не
    // закончит предыдущий. Параллелим через async/awaitAll.
    suspend fun refreshAll() = withContext(Dispatchers.IO) {
        coroutineScope {
            sourceDao.getEnabled().map { source -> async { refresh(source.id, forceRefresh = false) } }.awaitAll()
        }
        // После обновления источников — тихо проверяем обязательные каналы (Россия 1, Рен ТВ).
        try { ensureMustHaveChannels() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
    }

    // Фоновая работа репозитория: EPG и «тихое» обновление источников, у которых уже есть кэш.
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Один XMLTV за раз — два параллельных разбора больших файлов съедают память ТВ-приставки.
    private val epgMutex = Mutex()
    private val inFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun launchEpg(block: suspend () -> Unit) {
        backgroundScope.launch {
            epgMutex.withLock {
                try { block() } catch (_: Exception) { /* EPG — дополнение, не ломает каталог */ }
                // Логотипы — после XMLTV: его <icon> важнее, подбор по базе — для оставшихся без логотипа.
                try { fillMissingLogos() } catch (_: Exception) { }
            }
        }
    }

    private val logoResolver by lazy { ChannelLogoResolver(appContext, client) }
    private val logoFillMutex = Mutex()

    /**
     * Каналам без логотипа (в плейлисте нет tvg-logo, в XMLTV нет <icon>) подбирает его по названию
     * из базы iptv-org. Уже заданные логотипы не трогает. Возвращает, сколько подобрано.
     */
    private suspend fun fillMissingLogos(report: MutableList<String>? = null): Int {
        if (!logoFillMutex.tryLock()) return 0
        try {
            val missing = channelMatchingRepository.allChannels().filter { it.logo.isNullOrBlank() }
            if (missing.isEmpty()) return 0
            val index = logoResolver.index()
            if (index == null) {
                report?.add("Логотипы: база iptv-org недоступна, без логотипа ${missing.size} каналов")
                return 0
            }
            var added = 0
            for (ch in missing) {
                val url = logoResolver.find(index, ch.canonicalName) ?: continue
                if (channelMatchingRepository.setLogoIfEmpty(ch.id, url)) added++
            }
            report?.add("Логотипы: подобрано $added из ${missing.size} каналов без логотипа")
            return added
        } finally {
            logoFillMutex.unlock()
        }
    }

    /** Фоновый подбор логотипов (при открытии списка каналов); безопасно вызывать часто. */
    fun startLogoFill() {
        backgroundScope.launch {
            try { fillMissingLogos() } catch (_: Exception) { }
        }
    }

    /** Есть ли у источника уже сохранённые данные (тогда главную можно не задерживать обновлением). */
    suspend fun hasCachedData(sourceId: String): Boolean = withContext(Dispatchers.IO) {
        val source = sourceDao.getById(sourceId) ?: return@withContext false
        (movieDao.getLatestCacheTimeForSource(sourceId) ?: 0L) > 0L ||
            (source.lastRefreshStatus == "ok" && (source.lastRefreshedAt ?: 0L) > 0L)
    }

    /** Обновить источник в фоне (по TTL), не дожидаясь; повторный запуск того же источника игнорируется. */
    fun refreshInBackground(sourceId: String) {
        if (!inFlight.add(sourceId)) return
        backgroundScope.launch {
            try { refresh(sourceId, forceRefresh = false) } finally { inFlight.remove(sourceId) }
        }
    }

    /** Текущий шаг загрузки источника («Скачиваю плейлист: 3,2 МБ», «Сохраняю каналы: 1200» …) — для экрана добавления. */
    private val _refreshProgress = MutableStateFlow<String?>(null)
    val refreshProgress: StateFlow<String?> get() = _refreshProgress.asStateFlow()

    private fun mb(bytes: Long): String = String.format(java.util.Locale.US, "%.1f МБ", bytes / 1048576.0)

    /** Скачивание плейлиста с показом хода (объём скачанного). */
    private fun downloadTextWithProgress(url: String): String {
        val req = Request.Builder().url(url).build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body ?: return ""
            val total = body.contentLength()
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var read = 0L
            var lastTick = 0L
            _refreshProgress.value = "Подключаюсь к серверу…"
            body.byteStream().use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    read += n
                    val now = System.currentTimeMillis()
                    if (now - lastTick > 250) {
                        lastTick = now
                        _refreshProgress.value = "Скачиваю плейлист: " + mb(read) + if (total > 0) " из " + mb(total) else ""
                    }
                }
            }
            return out.toString("UTF-8")
        }
    }

    suspend fun refresh(sourceId: String, forceRefresh: Boolean = true): Unit = withContext(Dispatchers.IO) {
        val source = sourceDao.getById(sourceId) ?: return@withContext
        if (!forceRefresh) {
            // Свежесть: по строкам каталога ИЛИ по времени последнего УСПЕШНОГО обновления.
            // У источника живых каналов строк в playlist_movies нет вовсе — раньше он считался
            // «протухшим» всегда и перекачивался при каждом открытии главной.
            val lastCache = movieDao.getLatestCacheTimeForSource(sourceId) ?: 0L
            val lastOk = if (source.lastRefreshStatus == "ok") (source.lastRefreshedAt ?: 0L) else 0L
            if (System.currentTimeMillis() - maxOf(lastCache, lastOk) <= SOURCE_REFRESH_TTL_MS) return@withContext
        }
        try {
            when (source.type) {
                "m3u" -> {
                    val url = source.url ?: return@withContext
                    if (url.startsWith("file://")) {
                        // Локальный файл разбирается потоково, без чтения целиком в память.
                        processM3uFile(source, sourceId, File(url.removePrefix("file://")))
                    } else {
                        val body = downloadTextWithProgress(url)
                        // Тело плейлиста по ссылке сохраняем рядом со снапшотами файловых источников —
                        // чтобы пересчитать разведение (переопределение группы) без повторной загрузки.
                        if (body.isNotBlank()) {
                            runCatching { writeBodySnapshot(sourceId, body) }
                        }
                        processM3uBody(source, sourceId, body)
                    }
                }
                "xtream" -> {
                    val host = source.host; val user = source.username; val pass = source.password
                    if (host == null || user == null || pass == null) return@withContext
                    _refreshProgress.value = "Загружаю каталог фильмов и сериалов…"
                    val vodItems = XtreamVodClient.fetch(client, host, user, pass)
                    _refreshProgress.value = "Сохраняю фильмы и сериалы: ${vodItems.size}"
                    storeVodEntries(source, sourceId, vodItems)

                    // Живой эфир — отдельный эндпоинт Xtream, не зависит от
                    // contentKind (то поле имеет смысл только для M3U — Xtream
                    // сам структурно разделяет VOD/live). fetchLiveStreams()
                    // сама ловит исключение "у панели вообще нет раздела live"
                    // и возвращает emptyList(), так что уже успешный VOD-фетч
                    // выше этим не роняется.
                    _refreshProgress.value = "Загружаю список каналов…"
                    val liveStreams = XtreamVodClient.fetchLiveStreams(client, host, user, pass)
                    _refreshProgress.value = "Сохраняю каналы: ${liveStreams.size}"
                    val storedStreams = channelMatchingRepository.matchAndStore(sourceId, liveStreams.map { it.toRawChannelCandidate() })
                    // Как и у M3U: каналы, у которых не осталось ни одного потока, убираем (иначе копятся вместе с их программой).
                    if (storedStreams.isNotEmpty()) channelMatchingRepository.cleanOrphans()
                    lastSplits[sourceId] = SourceSplit(liveStreams.size, vodItems.size)

                    // ФИКС (аудит): xmltv.php есть не у каждой Xtream-панели —
                    // если он не дал ни одной программы, используем per-channel
                    // fallback (get_short_epg), который раньше был реализован,
                    // но никогда не вызывался.
                    launchEpg {
                        val xmltvOk = refreshEpgFromXmltv(XtreamEpgClient.buildXmltvUrl(host, user, pass))
                        if (!xmltvOk) {
                            refreshEpgFromShortEpgFallback(host, user, pass, storedStreams)
                            refreshEpgFromFallbackSources()
                        }
                    }
                }
                else -> {}
            }
            sourceDao.updateRefreshResult(sourceId, System.currentTimeMillis(), "ok")
        } catch (e: Exception) {
            sourceDao.updateRefreshResult(sourceId, System.currentTimeMillis(), e.message ?: "Ошибка обновления")
        } finally {
            _refreshProgress.value = null
        }
    }

    /** «Управление кэшем»: удаляет сохранённые тела плейлистов по ссылке (`<id>.m3u`); файловые снапшоты НЕ трогает. */
    suspend fun clearBodyCache() = withContext(Dispatchers.IO) {
        sourceDao.getAll().filter { it.type == "m3u" && it.url?.startsWith("file://") != true }
            .forEach { runCatching { deleteBodySnapshots(it.id) } }
    }

    // Тело плейлиста по ссылке хранится сжатым (.m3u.gz): текст плейлистов сжимается в 8–10 раз, а читается потоково.
    // Старые несжатые файлы (.m3u) читаются как раньше и сжимаются фоном (compressLegacyBodies).
    private fun bodySnapshotFile(sourceId: String): File {
        val gz = File(snapshotDir, "$sourceId.m3u.gz")
        return if (gz.exists()) gz else File(snapshotDir, "$sourceId.m3u")
    }

    private fun writeBodySnapshot(sourceId: String, body: String) {
        val gz = File(snapshotDir, "$sourceId.m3u.gz")
        val tmp = File(snapshotDir, "$sourceId.m3u.gz.tmp")
        java.util.zip.GZIPOutputStream(tmp.outputStream().buffered(64 * 1024)).bufferedWriter().use { it.write(body) }
        if (gz.exists()) gz.delete()
        if (tmp.renameTo(gz)) File(snapshotDir, "$sourceId.m3u").delete() else tmp.delete()
    }

    private fun deleteBodySnapshots(sourceId: String) {
        File(snapshotDir, "$sourceId.m3u.gz").delete()
        File(snapshotDir, "$sourceId.m3u").delete()
        File(snapshotDir, "$sourceId.m3u.gz.tmp").delete()
    }

    /**
     * Сжимает прежние несжатые тела плейлистов по ссылке и удаляет файлы-сироты (источника уже нет). Файлы локальных
     * источников (url = file://…) пользователя не трогаются. Возвращает, сколько байт освобождено.
     */
    suspend fun compressLegacyBodies(): Long = withContext(Dispatchers.IO) {
        var saved = 0L
        snapshotDir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".m3u") }.forEach { f ->
            val id = f.name.removeSuffix(".m3u")
            val src = sourceDao.getById(id)
            if (src == null) { saved += f.length(); f.delete(); return@forEach }
            if (src.url?.startsWith("file://") == true) return@forEach
            val gz = File(snapshotDir, "$id.m3u.gz")
            val tmp = File(snapshotDir, "$id.m3u.gz.tmp")
            runCatching {
                f.inputStream().buffered(64 * 1024).use { i ->
                    java.util.zip.GZIPOutputStream(tmp.outputStream().buffered(64 * 1024)).use { o -> i.copyTo(o) }
                }
                if (tmp.length() > 0L && tmp.renameTo(gz)) { saved += f.length() - gz.length(); f.delete() } else tmp.delete()
            }.onFailure { runCatching { tmp.delete() } }
        }
        saved
    }

    /**
     * Разбирает тело M3U, разводит записи на каналы и фильмы/сериалы (EntryClassifier) и
     * записывает обе стороны. Если разбор дал записи, обе стороны ЗАМЕНЯЮТСЯ — в том числе
     * пустой (иначе после смены классификации старые фильмы/каналы остались бы).
     * Пустой разбор (сетевой сбой, битый файл) ничего не стирает.
     */
    private suspend fun processM3uBody(source: PlaylistSourceEntity, sourceId: String, body: String) {
        _refreshProgress.value = "Разбираю плейлист…"
        processM3uParsed(source, sourceId, M3uPlaylistParser.parseEntries(body), M3uPlaylistParser.parseEpgUrl(body))
    }

    /** То же для файла на диске (снапшот или локальный файл): разбор построчно, файл целиком в память не читается. */
    private suspend fun processM3uFile(source: PlaylistSourceEntity, sourceId: String, file: File) {
        _refreshProgress.value = "Разбираю плейлист…"
        processM3uParsed(source, sourceId, M3uPlaylistParser.parseEntries(file), M3uPlaylistParser.parseEpgUrl(file))
    }

    private suspend fun processM3uParsed(source: PlaylistSourceEntity, sourceId: String, parsed: List<ParsedEntry>, epgUrl: String?) {
        // PROMPT_EPG.md, подзадача 2: url-tvg из шапки; null пишется явно (см. историю в git).
        sourceDao.updateEpgUrl(sourceId, epgUrl)
        val ownEpgUrls = (M3uPlaylistParser.parseEpgUrls(epgUrl) + customEpgUrlList()).distinct()

        val kinds = EntryClassifier.classifyAll(parsed, source.contentKind, EntryClassifier.parseOverrides(source.groupOverrides))
        val channelEntries = ArrayList<ParsedEntry>()
        val vodEntries = ArrayList<ParsedEntry>()
        parsed.forEachIndexed { i, e -> if (kinds[i] == EntryKind.CHANNEL) channelEntries.add(e) else vodEntries.add(e) }

        if (parsed.isNotEmpty()) lastSplits[sourceId] = SourceSplit(channelEntries.size, vodEntries.size)

        if (parsed.isNotEmpty()) {
            _refreshProgress.value = "Записей: ${parsed.size}. Сохраняю каналы: ${channelEntries.size}, фильмы и сериалы: ${vodEntries.size}"
            if (channelEntries.isNotEmpty()) {
                // Живой эфир уходит в Channel/ChannelStream, не в playlist_movies.
                channelMatchingRepository.matchAndStore(
                    sourceId,
                    channelEntries.map { it.entity.toRawChannelCandidate().copy(language = it.language) },
                    trustAll = com.platinum.ott.data.playlist.OpenSources.isTrusted(source.url) ||
                        source.label == com.platinum.ott.data.playlist.OpenSources.MUST_HAVE_LABEL
                )
                channelMatchingRepository.cleanOrphans()
            } else {
                channelMatchingRepository.clearSourceAndCleanOrphans(sourceId)
            }
            storeVodEntries(source, sourceId, vodEntries.map { it.entity }, replaceEvenIfEmpty = true)
        }

        if (channelEntries.isNotEmpty()) {
            // EPG — ПОСЛЕ сохранения каналов (сопоставление по названию идёт по уже созданным каналам),
            // фоном: каталог не ждёт скачивания/разбора XMLTV.
            launchEpg {
                val handled = mutableSetOf<String>()
                var epgOk = false
                ownEpgUrls.forEach { if (refreshEpgFromXmltv(it, null, handled)) epgOk = true }
                if (!epgOk) refreshEpgFromFallbackSources(null, handled)
            }
        } else {
            launchEpg { ownEpgUrls.forEach { refreshEpgFromXmltv(it) } }
        }
    }

    /**
     * Пересчитать разведение M3U-источника после смены переопределений групп/режима.
     * Берёт сохранённое тело (файловый снапшот или `<id>.m3u`) — без загрузки из сети;
     * если тела нет, делает обычное обновление.
     */
    suspend fun reclassify(sourceId: String) = withContext(Dispatchers.IO) {
        val source = sourceDao.getById(sourceId) ?: return@withContext
        if (source.type != "m3u") return@withContext
        val file = m3uBodyFile(source)
        if (!file.exists()) { refresh(sourceId, forceRefresh = true); return@withContext }
        try {
            processM3uFile(source, sourceId, file)
            sourceDao.updateRefreshResult(sourceId, System.currentTimeMillis(), "ok")
        } catch (e: Exception) {
            sourceDao.updateRefreshResult(sourceId, System.currentTimeMillis(), e.message ?: "Ошибка пересчёта")
        }
    }

    /** Сохранить переопределения групп ("group-title" → "live"/"vod") и пересчитать; пустая карта = сброс. */
    suspend fun setGroupOverrides(sourceId: String, overrides: Map<String, String>) = withContext(Dispatchers.IO) {
        sourceDao.updateGroupOverrides(sourceId, EntryClassifier.overridesToJson(overrides))
        reclassify(sourceId)
    }

    /** Режим разведения M3U: "auto" | "live" | "vod" — и пересчёт. */
    suspend fun setContentKind(sourceId: String, kind: String) = withContext(Dispatchers.IO) {
        sourceDao.updateContentKind(sourceId, kind)
        reclassify(sourceId)
    }

    private suspend fun storeVodEntries(source: PlaylistSourceEntity, sourceId: String, rawEntries: List<PlaylistMovieEntity>, replaceEvenIfEmpty: Boolean = false) {
        val scoped = rawEntries.map { entry ->
            if (source.legacyIds) {
                entry.copy(sourceId = sourceId)
            } else {
                entry.copy(
                    id = "${sourceId}_${entry.id}",
                    sourceId = sourceId,
                    seriesId = entry.seriesId?.let { "${sourceId}_$it" }
                )
            }
        }
        // Не чистим таблицу, пока не убедились что новые данные реально
        // пришли — иначе временный сетевой сбой посреди refresh() стёр бы
        // уже рабочий кэш этого источника и заменил его пустотой (тот же
        // принцип, что был в предыдущей версии PlaylistRepository).
        if (scoped.isNotEmpty() || replaceEvenIfEmpty) {
            movieDao.deleteBySource(sourceId)
            if (scoped.isNotEmpty()) movieDao.upsertAll(scoped)
        }
    }

    private fun PlaylistMovieEntity.toRawChannelCandidate() = RawChannelCandidate(
        tvgId = tvgId, name = title, logo = poster, category = genre,
        streamUrl = streamUrl, userAgent = userAgent, referrer = referrer,
        catchupDays = catchupDays ?: 0, catchupTemplate = catchupTemplate,
        channelNumber = channelNumber
    )

    private fun XtreamLiveStreamInfo.toRawChannelCandidate() = RawChannelCandidate(
        tvgId = tvgId, name = name, logo = logo, category = categoryName, streamUrl = streamUrl,
        externalStreamId = streamId.toString(), catchupDays = catchupDays, channelNumber = channelNumber
    )

    /**
     * PROMPT_EPG.md, подзадача 3 — общая точка для обоих источников XMLTV
     * (M3U url-tvg и Xtream xmltv.php): скачивает и потоково (SAX,
     * XmltvSaxParser) разбирает файл, оставляя только слоты внутри
     * скользящего окна (−2ч/+48ч, то же окно, что и в
     * EpgProgramRepository.cleanupOutsideWindow() — прошлый край должен
     * совпадать, иначе только что записанные, но уже "устаревшие" по
     * меркам этой функции программы тут же подчистит EpgCleanupWorker),
     * группирует по каналу (channel="X" → тот же "ch_tvg_X", что и
     * ChannelMatchingRepository.resolveChannelId() для tvg-id) и заменяет
     * расписание каждого затронутого канала.
     *
     * Отдельный try/catch, НЕ пробрасывается наверх в refresh(): EPG —
     * дополнение к основному контенту источника, а не равноправная часть
     * его успеха/провала — недоступный/битый XMLTV не должен помечать
     * успешно обновившийся VOD/live-каталог как "Ошибка обновления" в
     * карточке источника (тот же принцип, что и в fetchLiveStreams()/
     * fetchSeriesEpisodes() в XtreamVodClient — частичный сбой изолирован).
     *
     * ДОПУЩЕНИЕ (честно, не проверено на реальном файле в десятки МБ на
     * слабом устройстве): SAX-обработчик не копит вне окна, но сам поток
     * от OkHttp читается за один проход целиком — если реальный XMLTV
     * окажется на порядок больше "десятков МБ" из PROMPT_EPG.md, стоит
     * перепроверить отдельно, здесь это не тестировалось.
     */
    private suspend fun refreshEpgFromXmltv(
        url: String,
        report: MutableList<String>? = null,
        handled: MutableSet<String> = mutableSetOf()
    ): Boolean {
        val shortUrl = url.substringAfter("://").substringBefore('?').take(60)
        report?.add("Загружаю: $shortUrl …")
        return try {
            val now = System.currentTimeMillis()
            // Прошлое = глубина архива каналов (до 3 суток), иначе 2 часа; см. EpgWindow.
            // Окно задано в «правильном» времени, а в файле времена «как у провайдера»: исходное окно сдвигаем обратно.
            val shift = epgShiftMillis()
            val windowStart = now - epgProgramRepository.pastWindowMillis() - shift
            val windowEnd = now + EpgWindow.FUTURE_MS - shift
            // Отдельный клиент: XMLTV — файл на десятки МБ, общий API-таймаут (15/30 с) его обрывал.
            // User-Agent «как у браузера» — часть серверов EPG отдаёт 403 библиотечным клиентам.
            val req = Request.Builder().url(url)
                .header("User-Agent", EPG_USER_AGENT)
                .build()
            val xmltvNames = mutableMapOf<String, MutableList<String>>()
            val xmltvIcons = HashMap<String, String>()
            // Потоковый фильтр: в память попадают только программы каналов НАШИХ плейлистов
            // (по tvg-id или по названию из <channel>, которые в XMLTV идут раньше <programme>).
            // Раньше копились все программы всех каналов файла на 48 часов — на ТВ-приставке это
            // сотни тысяч объектов и OutOfMemoryError.
            val ourTvg = HashSet<String>()
            val ourNameKeys = HashSet<String>()
            for (c in channelMatchingRepository.epgChannels()) {
                c.tvgId?.let { ourTvg += it.lowercase().trim() }
                ourNameKeys += EpgNameMatcher.keys(c.canonicalName)
            }
            val accept = { xid: String ->
                xid.lowercase().trim() in ourTvg ||
                    (xmltvNames[xid].orEmpty() + xid.substringBeforeLast('.')).any { n ->
                        EpgNameMatcher.keys(n).any { it in ourNameKeys }
                    }
            }
            var httpCode = 0
            val parseStats = com.platinum.ott.data.playlist.XmltvParseStats()
            val programs = epgClient.newCall(req).execute().use { resp ->
                httpCode = resp.code
                if (!resp.isSuccessful) return@use emptyList()
                resp.body?.byteStream()?.use { raw ->
                    // XMLTV часто отдают как .xml.gz БЕЗ заголовка Content-Encoding — OkHttp
                    // такой файл сам не распакует, поэтому смотрим на магические байты gzip.
                    val buffered = java.io.BufferedInputStream(raw, 8192)
                    buffered.mark(2)
                    val b0 = buffered.read(); val b1 = buffered.read()
                    buffered.reset()
                    val stream: java.io.InputStream = when {
                        b0 == 0x1f && b1 == 0x8b -> java.util.zip.GZIPInputStream(buffered, 8192)
                        // .zip (например, teleguide.info): берём первый файл архива.
                        b0 == 0x50 && b1 == 0x4b -> java.util.zip.ZipInputStream(buffered).also { z ->
                            var e = z.nextEntry
                            while (e != null && e.isDirectory) e = z.nextEntry
                        }
                        else -> buffered
                    }
                    XmltvSaxParser.parse(
                        stream, windowStart, windowEnd, accept = accept,
                        onChannelName = { id, name -> xmltvNames.getOrPut(id) { mutableListOf() }.add(name) },
                        onChannelIcon = { id, src -> xmltvIcons.putIfAbsent(id, src) },
                        stats = parseStats
                    )
                } ?: emptyList()
            }
            if (programs.isEmpty()) {
                val why = when {
                    httpCode !in 200..299 -> epgHttpText(httpCode)
                    parseStats.programmesSeen == 0 -> "файл получен, но передач в нём нет (пустой файл или не XMLTV)"
                    parseStats.latestEndMillis == 0L ->
                        "в файле ${parseStats.programmesSeen} передач, но ни один из наших каналов в нём не найден (не совпали tvg-id и названия)"
                    parseStats.latestEndMillis + shift < now ->
                        "файл устарел: передачи наших каналов заканчиваются " + java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.getDefault()).format(java.util.Date(parseStats.latestEndMillis + shift)) + " (провайдер давно не обновлял файл)"
                    else -> "в файле нет передач нужного периода (сейчас … +${EpgWindow.futureHours} ч)"
                }
                report?.add("$shortUrl: $why")
                return false
            }
            parseStats.error?.let { report?.add("$shortUrl: файл оборван (${epgErrorText(it)}) — использована прочитанная часть, программа может быть неполной") }
            val byXmltv = programs.groupBy { it.channelId }
            val byLower = HashMap<String, String>()
            for (xid in byXmltv.keys) byLower.putIfAbsent(xid.lowercase().trim(), xid)
            val nameIndex = HashMap<String, String>()
            for (xid in byXmltv.keys) {
                for (n in (xmltvNames[xid].orEmpty() + xid.substringBeforeLast('.'))) {
                    for (k in EpgNameMatcher.keys(n)) nameIndex.putIfAbsent(k, xid)
                }
            }
            var byId = 0; var byName = 0; var logosAdded = 0
            val catchupByChannel = epgProgramRepository.catchupDaysByChannel()
            for (ch in channelMatchingRepository.epgChannels()) {
                // 1) по tvg-id без учёта регистра; 2) по названию (только если по id не нашлось).
                var xid = ch.tvgId?.let { byLower[it.lowercase().trim()] }
                var viaName = false
                if (xid == null) {
                    if (ch.id in handled) continue
                    xid = EpgNameMatcher.keys(ch.canonicalName).firstNotNullOfOrNull { nameIndex[it] }
                    viaName = xid != null
                }
                val allForChannel = byXmltv[xid ?: continue] ?: continue
                // Прошлое — по глубине архива именно этого канала (нет архива — 2 ч), а не по самому глубокому архиву в базе.
                val minEnd = now - EpgWindow.pastMillis(catchupByChannel[ch.id] ?: 0)
                val list = allForChannel.filter { it.endTimeMillis + shift >= minEnd }.ifEmpty { allForChannel }
                // Нет логотипа в плейлисте — берём <icon> из XMLTV.
                if (ch.logo.isNullOrBlank()) {
                    xmltvIcons[xid]?.let { if (channelMatchingRepository.setLogoIfEmpty(ch.id, it)) logosAdded++ }
                }
                epgProgramRepository.replaceProgramsForChannel(
                    ch.id,
                    list.map { p ->
                        EpgProgramEntity(
                            id = "${ch.id}:${p.startTimeMillis}", channelId = ch.id, title = EpgWindow.clampTitle(p.title),
                            description = EpgWindow.clampDescription(p.description), category = EpgWindow.clampCategory(p.category),
                            startTimeMillis = p.startTimeMillis + shift, endTimeMillis = p.endTimeMillis + shift
                        )
                    }
                )
                handled += ch.id
                if (viaName) byName++ else byId++
            }
            report?.add("$shortUrl: программ ${programs.size}, каналов в файле ${byXmltv.size}; сопоставлено по id $byId, по названию $byName" + if (logosAdded > 0) "; логотипов добавлено $logosAdded" else "")
            true
        } catch (e: OutOfMemoryError) {
            // Error, не Exception: раньше такой сбой ронял приложение или молча обрывал загрузку.
            report?.add("$shortUrl: не хватило памяти при разборе файла")
            false
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Отмена задачи не «ошибка источника»: раньше она проглатывалась и попадала в журнал как сбой.
            throw e
        } catch (e: Exception) {
            // Источник без EPG/с битым XMLTV не должен мешать основному контенту обновиться.
            report?.add("$shortUrl: ${epgErrorText(e)}")
            false
        }
    }

    private fun epgHttpText(code: Int): String = when (code) {
        401, 403 -> "доступ запрещён (HTTP $code)"
        404 -> "файл не найден (HTTP 404)"
        429 -> "слишком частые запросы (HTTP 429) — повторите позже"
        in 500..599 -> "сервер не работает (HTTP $code)"
        else -> "HTTP $code"
    }

    /** Понятная причина сбоя загрузки/разбора вместо имени класса исключения. */
    private fun epgErrorText(e: Throwable): String = when (e) {
        is java.net.SocketTimeoutException -> "сервер не ответил вовремя (таймаут)"
        is java.net.UnknownHostException -> "адрес не найден (нет сети или DNS)"
        is javax.net.ssl.SSLException -> "ошибка защищённого соединения"
        is java.net.ConnectException -> "не удалось подключиться к серверу"
        is java.io.EOFException, is java.util.zip.ZipException -> "файл повреждён или скачан не полностью"
        is org.xml.sax.SAXException -> "файл программы повреждён (${e.message?.take(60)})"
        is java.io.IOException -> "обрыв загрузки (${e.message?.take(60) ?: e.javaClass.simpleName})"
        else -> "ошибка ${e.javaClass.simpleName}: ${e.message?.take(80)}"
    }

    /** Запасные источники: по очереди, пока один из них не даст программу. */
    private suspend fun refreshEpgFromFallbackSources(
        report: MutableList<String>? = null, handled: MutableSet<String> = mutableSetOf(),
        tried: MutableSet<String> = mutableSetOf(), totalChannels: Int = Int.MAX_VALUE
    ) {
        // Сначала быстро и параллельно проверяем, какие адреса вообще отвечают (мёртвый не задерживает остальные),
        // затем разбираем живые по приоритету, пока остаются каналы без программы.
        val candidates = EpgFallbackSources.URLS.filter { it !in tried }
        val alive = probeEpgUrls(candidates, report)
        for (url in alive) {
            if (handled.size >= totalChannels) return
            if (!tried.add(url)) continue
            refreshEpgFromXmltv(url, report, handled)
        }
    }

    /**
     * Параллельная проверка адресов: запрос уходит ко всем сразу, ждём только заголовки ответа
     * (короткие таймауты), тело не читаем. Возвращает отвечающие адреса в исходном порядке приоритета.
     * Причина каждого отказа попадает в отчёт («нет сети / DNS», «таймаут», «HTTP 403» …).
     */
    private suspend fun probeEpgUrls(urls: List<String>, report: MutableList<String>?): List<String> = coroutineScope {
        if (urls.isEmpty()) return@coroutineScope emptyList()
        report?.add("Проверяю доступность источников (${urls.size})…")
        val results = urls.map { url ->
            async<Pair<String, String?>>(Dispatchers.IO) {
                val short = url.substringAfter("://").substringBefore('?').take(60)
                try {
                    val req = Request.Builder().url(url)
                        .header("User-Agent", EPG_USER_AGENT)
                        .header("Accept-Encoding", "identity")
                        .build()
                    epgProbeClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) url to null
                        else url to "$short: ${epgHttpText(resp.code)}"
                    }
                } catch (e: java.net.SocketTimeoutException) {
                    url to "$short: не отвечает (таймаут)"
                } catch (e: java.net.UnknownHostException) {
                    url to "$short: адрес не найден (DNS)"
                } catch (e: javax.net.ssl.SSLException) {
                    url to "$short: ошибка защищённого соединения"
                } catch (e: Exception) {
                    url to "$short: ${e.javaClass.simpleName}"
                }
            }
        }.awaitAll()
        results.mapNotNull { (_, err) -> err }.forEach { report?.add(it) }
        results.filter { it.second == null }.map { it.first }
    }

    private val epgPrefs by lazy { appContext.getSharedPreferences("epg_state", Context.MODE_PRIVATE) }

    /** Собственные адреса XMLTV пользователя (через пробел/запятую) — для плейлистов без url-tvg и как дополнение. */
    fun getCustomEpgUrls(): String = epgPrefs.getString("custom_epg_urls", "").orEmpty()
    fun setCustomEpgUrls(value: String) { epgPrefs.edit().putString("custom_epg_urls", value.trim()).apply() }

    /** Ручной сдвиг времени программы (часы, −12…+12): частая причина «программа не та» — часовой пояс провайдера. */
    fun getEpgShiftHours(): Int = epgPrefs.getInt("epg_shift_hours", 0).coerceIn(-12, 12)
    fun setEpgShiftHours(hours: Int) { epgPrefs.edit().putInt("epg_shift_hours", hours.coerceIn(-12, 12)).apply() }
    /** Окно хранения программы (см. EpgWindow): вперёд — часы, назад — предел суток. Лишнее стирается сразу. */
    fun setEpgFutureHours(hours: Int) { EpgWindow.setFutureHours(appContext, hours); trimEpgInBackground() }
    fun setEpgPastDays(days: Int) { EpgWindow.setPastDaysCap(appContext, days); trimEpgInBackground() }
    private fun trimEpgInBackground() {
        backgroundScope.launch { runCatching { epgProgramRepository.cleanupOutsideWindow() } }
    }

    private fun epgShiftMillis(): Long = TimeUnit.HOURS.toMillis(getEpgShiftHours().toLong())
    private fun customEpgUrlList(): List<String> = M3uPlaylistParser.parseEpgUrls(getCustomEpgUrls())

    // ---------- Ручное/фоновое обновление программы с видимым ходом (экран «Телепрограмма (EPG)») ----------

    private val _epgStatus by lazy {
        val saved = epgPrefs.getString("last_report", null)
        MutableStateFlow(
            EpgStatus(
                lines = saved?.split('\n')?.filter { it.isNotBlank() }.orEmpty(),
                finishedAt = epgPrefs.getLong("last_report_at", 0L),
                ok = if (epgPrefs.contains("last_report_ok")) epgPrefs.getBoolean("last_report_ok", false) else null,
                programs = epgPrefs.getInt("last_programs", 0),
                channelsWithEpg = epgPrefs.getInt("last_channels_with_epg", 0),
                totalChannels = epgPrefs.getInt("last_total_channels", 0)
            )
        )
    }
    val epgStatus: StateFlow<EpgStatus> get() = _epgStatus.asStateFlow()
    private val epgRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Запустить обновление программы в фоне (не блокирует; повторный запуск во время работы игнорируется). */
    fun startEpgRefresh() {
        if (!epgRunning.compareAndSet(false, true)) return
        backgroundScope.launch {
            try { runTrackedEpgRefresh() } finally { epgRunning.set(false) }
        }
    }

    /**
     * То же обновление, но с ожиданием и записью итога в статус экрана «Телепрограмма (EPG)». Для фоновой задачи:
     * раньше она обновляла программу молча, и в настройках оставалась «ошибка» от давней неудачной попытки,
     * хотя у каналов программа уже была. Если обновление уже идёт, просто выходит.
     */
    suspend fun refreshEpgTracked() {
        if (!epgRunning.compareAndSet(false, true)) return
        try { runTrackedEpgRefresh() } finally { epgRunning.set(false) }
    }

    /** Освежает счётчики («каналов с программой», «программ в базе») по факту базы, не трогая итог последнего обновления. */
    suspend fun refreshEpgStats() {
        if (epgRunning.get()) return
        val (programs, channelsWithEpg) = runCatching { epgProgramRepository.stats() }.getOrNull() ?: return
        val total = runCatching { channelMatchingRepository.epgChannels().size }.getOrDefault(_epgStatus.value.totalChannels)
        val cur = _epgStatus.value
        if (cur.running) return
        _epgStatus.value = if (cur.ok == null && channelsWithEpg > 0) {
            // Программу загрузила фоновая задача ещё до появления статуса — «Ещё не запускалось» было бы неверно.
            cur.copy(ok = true, finishedAt = epgPrefs.getLong("last_ok", 0L), programs = programs, channelsWithEpg = channelsWithEpg, totalChannels = total)
        } else cur.copy(programs = programs, channelsWithEpg = channelsWithEpg, totalChannels = total)
    }

    private suspend fun runTrackedEpgRefresh() {
        val started = System.currentTimeMillis()
        _epgStatus.value = EpgStatus(running = true, lines = listOf("Обновление программы начато…"), startedAt = started)
        val report = LiveReport { lines -> _epgStatus.value = _epgStatus.value.copy(lines = lines) }
        val ok = try {
            refreshEpgOnly(report)
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Прервали (например, фоновая задача остановлена системой): статус не должен навсегда остаться «Идёт загрузка…».
            _epgStatus.value = _epgStatus.value.copy(running = false, ok = false, finishedAt = System.currentTimeMillis(),
                lines = ArrayList(report) + "Обновление прервано")
            throw e
        } catch (e: Exception) {
            report.add("Ошибка: ${e.message}")
            false
        }
        val (programs, channelsWithEpg) = runCatching { epgProgramRepository.stats() }.getOrDefault(0 to 0)
        val total = runCatching { channelMatchingRepository.epgChannels().size }.getOrDefault(0)
        val finished = System.currentTimeMillis()
        report.add(
            (if (ok) "Готово" else "Программу получить не удалось") +
                ": программ в базе $programs, каналов с программой $channelsWithEpg из $total, " +
                "заняло ${(finished - started) / 1000} с"
        )
        epgPrefs.edit()
            .putString("last_report", report.joinToString("\n"))
            .putLong("last_report_at", finished).putBoolean("last_report_ok", ok)
            .putInt("last_programs", programs).putInt("last_channels_with_epg", channelsWithEpg).putInt("last_total_channels", total)
            .apply()
        _epgStatus.value = EpgStatus(
            running = false, lines = ArrayList(report), startedAt = started, finishedAt = finished,
            ok = ok, programs = programs, channelsWithEpg = channelsWithEpg, totalChannels = total
        )
    }
    private val EPG_USER_AGENT = "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"

    // Быстрая проверка адресов: ждём только заголовки, не больше ~10 с на источник.
    private val epgProbeClient by lazy {
        client.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .build()
    }

    private val epgClient by lazy {
        client.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(4, TimeUnit.MINUTES)
            // iptvx.one обрывает HTTP/2 (PROTOCOL_ERROR) — для файлов программы используем HTTP/1.1.
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .build()
    }

    /**
     * Обновляет ТОЛЬКО программу передач (без перезагрузки каталогов): url-tvg плейлистов,
     * xmltv.php Xtream; если ни один источник не дал программу — запасные (EpgFallbackSources).
     * report — построчный отчёт для показа пользователю (что скачано и сколько каналов сопоставлено).
     */
    suspend fun refreshEpgOnly(report: MutableList<String>? = null) = withContext(Dispatchers.IO) {
        var anyOk = false
        val handled = mutableSetOf<String>()
        val tried = mutableSetOf<String>()
        val sources = sourceDao.getEnabled()
        if (sources.isEmpty()) report?.add("Нет включённых источников")
        for (source in sources) {
            when (source.type) {
                "m3u" -> {
                    val urls = M3uPlaylistParser.parseEpgUrls(source.epgUrl)
                    if (urls.isEmpty()) report?.add("«${source.label}»: в плейлисте нет адреса программы (url-tvg)")
                    urls.forEach { if (tried.add(it) && refreshEpgFromXmltv(it, report, handled)) anyOk = true }
                }
                "xtream" -> {
                    val host = source.host; val user = source.username; val pass = source.password
                    if (host != null && user != null && pass != null) {
                        val xu = XtreamEpgClient.buildXmltvUrl(host, user, pass)
                        if (tried.add(xu) && refreshEpgFromXmltv(xu, report, handled)) anyOk = true
                    }
                }
            }
        }
        for (u in customEpgUrlList()) {
            if (tried.add(u) && refreshEpgFromXmltv(u, report, handled)) anyOk = true
        }
        val total = runCatching { channelMatchingRepository.epgChannels().size }.getOrDefault(Int.MAX_VALUE)
        if (handled.size < total) {
            report?.add(
                if (anyOk) "Программа есть не у всех каналов (${handled.size} из $total) — дополняю запасными источниками"
                else "Свои источники программы не дали — пробую запасные"
            )
            val before = handled.size
            refreshEpgFromFallbackSources(report, handled, tried, total)
            if (handled.size > before) anyOk = true
        }
        if (anyOk) epgPrefs.edit().putLong("last_ok", System.currentTimeMillis()).apply()
        try { fillMissingLogos(report) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
        anyOk
    }

    /** Фоновый запуск при открытии каналов: не чаще раза в maxAgeMs. */
    suspend fun refreshEpgIfStale(maxAgeMs: Long) {
        if (System.currentTimeMillis() - epgPrefs.getLong("last_ok", 0L) < maxAgeMs) return
        startEpgRefresh()
    }

    /**
     * ФИКС (аудит): раньше это был единственный способ получить EPG для
     * Xtream, и его молчаливый провал (панель без xmltv.php — это НЕ
     * редкость, отдельный опциональный эндпоинт сверх основной Xtream
     * Codes API) означал, что канал остаётся без расписания насовсем,
     * хотя get_short_epg/get_epg (XtreamEpgClient) для него уже был
     * реализован — просто нигде не вызывался. Здесь — по каждому каналу
     * с известным externalStreamId, чанками по 4 параллельно (тот же
     * принцип, что в ChannelHealthChecker, не бьём панель одним махом
     * и не ждём все каналы строго по очереди).
     */
    private suspend fun refreshEpgFromShortEpgFallback(
        host: String, user: String, pass: String, streams: List<com.platinum.ott.data.local.entity.ChannelStreamEntity>
    ) {
        // Лишним каналам (нерусские, 18+, мода и т. п.) программу не запрашиваем — каждый канал здесь отдельный запрос.
        val allowed = channelMatchingRepository.epgChannels().map { it.id }.toHashSet()
        streams.filter { it.externalStreamId != null && it.channelId in allowed }
            .chunked(4)
            .forEach { chunk ->
                coroutineScope {
                    chunk.map { stream ->
                        async(Dispatchers.IO) {
                            try {
                                val programs = XtreamEpgClient.getShortEpg(client, host, user, pass, stream.externalStreamId!!)
                                epgProgramRepository.upsertFromXtream(stream.channelId, programs, epgShiftMillis())
                            } catch (_: Exception) {
                                // Один недоступный канал не должен останавливать fallback для остальных.
                            }
                        }
                    }.awaitAll()
                }
            }
    }

    /**
     * PROMPT_EPG.md, подзадача 2 — единая точка входа для будущих
     * подзадач (5: сетка программ), чтобы им не приходилось знать разницу
     * между "URL уже лежит в поле" (M3U) и "URL строится на месте"
     * (Xtream) — тот же принцип инкапсуляции, что и у streamUrl в
     * XtreamVodClient (вызывающий код не собирает ссылки на потоки вручную).
     */
    fun epgSourceUrl(source: PlaylistSourceEntity): String? = when (source.type) {
        "m3u" -> source.epgUrl
        "xtream" -> {
            val host = source.host; val user = source.username; val pass = source.password
            if (host != null && user != null && pass != null) XtreamEpgClient.buildXmltvUrl(host, user, pass) else null
        }
        else -> null
    }
}
