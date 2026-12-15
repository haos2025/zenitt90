package com.platinum.ott.data.repository

import com.platinum.ott.data.local.dao.ChannelDao
import com.platinum.ott.data.local.dao.ChannelStreamDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Приводит адрес логотипа к виду, который умеет грузить Coil: пустая/пробельная строка → null
 * (раньше "" считалась «логотип есть», рисовался пустой квадрат вместо инициалов, и пустое значение
 * ещё и мешало подставить логотип из другого источника), "//host/x.png" → https, ссылка без схемы
 * и не http(s) → null.
 */
internal fun cleanChannelLogo(raw: String?): String? {
    val v = raw?.trim().orEmpty()
    if (v.isEmpty() || v.equals("null", ignoreCase = true)) return null
    return when {
        v.startsWith("http://", ignoreCase = true) || v.startsWith("https://", ignoreCase = true) -> v
        v.startsWith("//") -> "https:$v"
        else -> null
    }
}

/**
 * Читающая/управляющая сторона Channel/ChannelStream — отдельно от
 * ChannelMatchingRepository (тот только пишет из PlaylistSourceRepository.refresh(),
 * не знает про UI). Тот же принцип разделения, что уже есть в проекте между
 * PlaylistSourceRepository (CRUD источников) и PlaylistRepository (агрегация
 * для остального приложения) — разные ответственности, разные файлы.
 */
data class ChannelUiItem(
    val id: String,
    val canonicalName: String,
    val logo: String?,
    val category: String?,
    val regionHint: String?,
    // Скрыт ли канал сам по себе / скрыта ли его категория (см. HiddenChannelsStore). Видимый канал —
    // тот, у которого не скрыто ни то, ни другое (isVisible).
    val isHidden: Boolean,
    val categoryHidden: Boolean,
    // Есть tvg-id → канал уже надёжно сопоставлен между источниками
    // автоматически, слияние ему не нужно. Нет tvg-id → кандидат на ручное
    // слияние (см. PROMPT_IPTV_FOUNDATION.md, "спрашивать человека, не гадать").
    val isMergeCandidate: Boolean,
    val streamCount: Int,
    // Агрегат по всем ChannelStreamEntity этого канала — "alive", если хотя
    // бы один источник живой (ровно то, что и нужно для воспроизведения
    // при fallback, следующая подзадача); "dead" — все проверенные мертвы;
    // "unknown" — ни разу не проверялись (health-check ещё не добрался,
    // или нет ни одного стрима вообще, см. streamCount == 0).
    val healthStatus: String,
    // PROMPT_EPG.md, подзадача 5 — максимум по всем ChannelStreamEntity
    // этого канала (тот же принцип агрегата, что и healthStatus выше): 0 —
    // ни один источник этого канала архив не заявляет. Максимум, не
    // "любой" — сетка (EpgGridScreen) считает программу доступной для
    // архива по САМОМУ ЩЕДРОМУ источнику канала, конкретный вариант с
    // подходящим catchupDays для программы всё равно отбирает
    // GetPlayableUrlUseCase.executeChannelCatchup() по месту.
    val catchupDaysAvailable: Int,
    // PROMPT_EPG.md, подзадача 6 — ChannelEntity.sortOrder, тот же номер,
    // что и в списке "Каналы" (см. комментарий у поля в ChannelEntity.kt).
    val channelNumber: Int,
    // Метки качества вариантов канала («HD», «FHD», «4K»…), лучшие по умолчанию — первыми; для значка в списке.
    val qualities: List<String> = emptyList(),
    /** Канал закрыт блокировкой (взрослая категория или «Особые», блокировка включена): нигде не показывается. */
    val parentalLocked: Boolean = false
) {
    val isVisible: Boolean get() = !isHidden && !categoryHidden
}

class ChannelRepository(
    private val channelDao: ChannelDao,
    private val channelStreamDao: ChannelStreamDao,
    private val hiddenStore: HiddenChannelsStore,
    // Ручные правки (категория, номер, порядок категорий) — не затираются обновлением источника.
    private val userEdits: ChannelUserEditsStore? = null,
    // Нужен только для кэша списка каналов (см. subscribedRaw): при любом изменении таблицы каналов кэш сбрасывается.
    invalidationTracker: androidx.room.InvalidationTracker? = null
) {
    /** Автоскрытие нерусских каналов и «Особые»; задаётся в SessionGraph. */
    @Volatile var policy: ChannelPolicy? = null

    // Кэш «сырого» списка каналов из базы: переключение каналов (вверх/вниз, по номеру) раньше на КАЖДОЕ нажатие
    // читало всю таблицу — для 11 000 каналов это сотни миллисекунд на слабой приставке. Видимость (скрытые, нерусские,
    // блокировка) по-прежнему считается заново при каждом обращении, кэшируется только чтение таблицы.
    private val cacheVersion = java.util.concurrent.atomic.AtomicLong(0)
    @Volatile private var rawCache: List<com.platinum.ott.data.local.entity.ChannelEntity>? = null
    private val cacheEnabled = invalidationTracker != null

    init {
        // playlist_sources — чтобы включение/выключение источника сразу меняло список каналов.
        invalidationTracker?.addObserver(object : androidx.room.InvalidationTracker.Observer("channels", "playlist_sources") {
            override fun onInvalidated(tables: Set<String>) {
                cacheVersion.incrementAndGet()
                rawCache = null
            }
        })
    }

    private suspend fun subscribedRaw(): List<com.platinum.ott.data.local.entity.ChannelEntity> {
        if (!cacheEnabled) return withoutDisabledSources(channelDao.getSubscribed())
        rawCache?.let { return it }
        val version = cacheVersion.get()
        val fresh = withoutDisabledSources(channelDao.getSubscribed())
        // Если таблица изменилась, пока читали, кэш не сохраняем — следующий вызов прочитает заново.
        if (cacheVersion.get() == version) rawCache = fresh
        return fresh
    }

    /** Убирает каналы, все ссылки которых принадлежат выключенным источникам (канал, который есть и у включённого, остаётся). */
    private suspend fun withoutDisabledSources(list: List<com.platinum.ott.data.local.entity.ChannelEntity>): List<com.platinum.ott.data.local.entity.ChannelEntity> {
        val off = channelStreamDao.unavailableChannelIds()
        if (off.isEmpty()) return list
        val offSet = off.toHashSet()
        return list.filterNot { it.id in offSet }
    }

    // Все каналы, которые не скрыты (ни сами, ни категорией). Подписок на каналы нет, поэтому в базе
    // isSubscribed у всех = 1 — «видимость» целиком определяется HiddenChannelsStore.
    private suspend fun visibleEntities() = subscribedRaw().filter { hiddenStore.isVisible(it.id, it.category) && policy?.isAutoHidden(it.id, it.canonicalName, it.category) != true }

    suspend fun getAll(): List<ChannelUiItem> = withContext(Dispatchers.IO) {
        toUiItems(withoutDisabledSources(channelDao.getAll()).filterNot { hiddenStore.isParentalLockedChannel(it.id, it.category) })
    }

    // PROMPT_EPG.md, подзадача 4 (сетка программ) — только подписанные,
    // не весь каталог: сетка по определению показывает "мои каналы", как
    // и сам список каналов в разделе Настройки (см. комментарий у
    // ChannelsViewModel.load() про сортировку "подписанные — сначала").
    suspend fun getSubscribed(): List<ChannelUiItem> = withContext(Dispatchers.IO) { toUiItems(visibleEntities()) }

    // Общая часть getAll()/getSubscribed() — раньше (до этой подзадачи)
    // была только внутри getAll(), дублировать её ради getSubscribed()
    // означало бы либо копипасту, либо расхождение в будущем.
    private suspend fun toUiItems(channels: List<com.platinum.ott.data.local.entity.ChannelEntity>): List<ChannelUiItem> {
        // ФИКС (аудит): один батч-запрос вместо N — см. комментарий у
        // ChannelStreamDao.getByChannelIds().
        // ФИКС (вылет «Каналы» после добавления плейлиста): SQLite ограничивает число
        // параметров одного запроса (999 на Android ≤ 10 — это и ТВ-приставки). Список
        // из тысячи+ каналов давал `too many SQL variables` и падение приложения,
        // поэтому идентификаторы отправляем пачками по 500.
        // Для списка нужны только название/статус/архив потока — лёгкий запрос вместо полных строк (адреса, заголовки).
        // Ссылки выключенных источников не считаем: ни в числе вариантов, ни в статусе, ни в метках качества.
        val disabledSources = channelStreamDao.disabledSourceIds().toHashSet()
        val streamsByChannel = channels.map { it.id }.chunked(900)
            .flatMap { channelStreamDao.getLiteByChannelIds(it) }
            .let { all -> if (disabledSources.isEmpty()) all else all.filter { it.sourceId !in disabledSources } }
            .groupBy { it.channelId }
        return channels.map { channel ->
            val streams = streamsByChannel[channel.id].orEmpty()
            ChannelUiItem(
                id = channel.id,
                canonicalName = channel.canonicalName,
                logo = cleanChannelLogo(channel.logo),
                category = channel.category,
                regionHint = channel.regionHint,
                isHidden = hiddenStore.isChannelHidden(channel.id) || policy?.isAutoHidden(channel.id, channel.canonicalName, channel.category) == true,
                categoryHidden = hiddenStore.isCategoryHidden(channel.category),
                isMergeCandidate = channel.tvgId == null,
                streamCount = streams.size,
                healthStatus = when {
                    streams.any { it.lastCheckStatus == "alive" } -> "alive"
                    streams.isNotEmpty() && streams.all { it.lastCheckStatus == "dead" } -> "dead"
                    else -> "unknown"
                },
                catchupDaysAvailable = streams.maxOfOrNull { it.catchupDays } ?: 0,
                channelNumber = channel.sortOrder,
                qualities = streams.map { ChannelNameParts.parse(it.rawTitle.orEmpty()) }
                    .sortedBy { it.qualityRank }.mapNotNull { it.qualityLabel }.distinct(),
                parentalLocked = hiddenStore.isParentalLockedChannel(channel.id, channel.category)
            )
        }
    }

    // PROMPT_EPG.md, подзадача 6 — заппинг по номеру, используется
    // PlayerViewModel.zapToChannelNumber(). Оборачивает найденный
    // ChannelEntity через toUiItems(), а не строит ChannelUiItem вручную —
    // чтобы healthStatus/streamCount/catchupDaysAvailable считались тем же
    // кодом, что и везде, не отдельной (и рискующей разойтись) копией.
    suspend fun getSubscribedByNumber(number: Int): ChannelUiItem? = withContext(Dispatchers.IO) {
        visibleEntities().firstOrNull { it.sortOrder == number }?.let { toUiItems(listOf(it)).firstOrNull() }
    }

    // НОВОЕ (заппинг стрелками вверх/вниз во время просмотра): следующий/
    // предыдущий подписанный канал по channelNumber, с закольцовкой (после
    // последнего — снова первый, и наоборот). Тот же принцип, что и у
    // getSubscribedByNumber() выше — переиспользует toUiItems(), не строит
    // ChannelUiItem вручную.
    //
    // filter — ограничение переключения выбранной категорией (см. PlayerViewModel.zap()). Если текущего канала
    // нет в категории (открыт из истории, из шторки другой категории или номером), переключение идёт к ближайшему
    // по номеру каналу этой категории, а не по всем каналам. Логика — в ChannelCategoryFilter.adjacent().
    suspend fun getAdjacentSubscribed(
        currentChannelId: String,
        forward: Boolean,
        filter: (ChannelUiItem) -> Boolean = { true }
    ): ChannelUiItem? = withContext(Dispatchers.IO) {
        // БЫСТРЫЙ ПУТЬ: раньше на КАЖДОЕ переключение строился полный ChannelUiItem для ВСЕХ каналов
        // (запросы потоков пачками + разбор названий всех потоков) — на слабой приставке это сотни
        // миллисекунд. Теперь соседа ищем по «лёгкому» списку (без потоков), а полный элемент
        // строим только для найденного канала.
        val entities = visibleEntities()
        val light = entities.map { toLightItem(it) }.sortedBy { it.channelNumber }
        val found = ChannelCategoryFilter.adjacent(light, currentChannelId, forward, filter) ?: return@withContext null
        entities.firstOrNull { it.id == found.id }?.let { toUiItems(listOf(it)).firstOrNull() } ?: found
    }

    /** Лёгкий список подписанных каналов (без запросов потоков): для расчёта соседа/позиции при переключении. */
    suspend fun getSubscribedLight(): List<ChannelUiItem> = withContext(Dispatchers.IO) {
        visibleEntities().map { toLightItem(it) }
    }

    private fun toLightItem(channel: com.platinum.ott.data.local.entity.ChannelEntity) = ChannelUiItem(
        id = channel.id,
        canonicalName = channel.canonicalName,
        logo = cleanChannelLogo(channel.logo),
        category = channel.category,
        regionHint = channel.regionHint,
        isHidden = false,
        categoryHidden = false,
        isMergeCandidate = channel.tvgId == null,
        streamCount = 0,
        healthStatus = "unknown",
        catchupDaysAvailable = 0,
        channelNumber = channel.sortOrder,
        qualities = emptyList(),
        parentalLocked = false
    )

    suspend fun getById(channelId: String): ChannelUiItem? = withContext(Dispatchers.IO) {
        channelDao.getById(channelId)?.takeUnless { hiddenStore.isParentalLockedChannel(it.id, it.category) }
            ?.let { toUiItems(listOf(it)).firstOrNull() }
    }

    /** Закрыт ли канал блокировкой 18+/«Особых» (для плеера: заблокированный канал не воспроизводится). */
    suspend fun isParentalLocked(channelId: String): Boolean = withContext(Dispatchers.IO) {
        channelDao.getById(channelId)?.let { hiddenStore.isParentalLockedChannel(it.id, it.category) } == true
    }

    suspend fun getSubscribedCount(): Int = withContext(Dispatchers.IO) { visibleEntities().size }

    /** Скрыть/показать один канал (запоминается и синхронизируется между устройствами). */
    fun setHidden(channelId: String, hidden: Boolean) = hiddenStore.setChannelHidden(channelId, hidden)

    /** Скрыть/показать всю категорию — в том числе каналы, которые появятся в ней позже. */
    fun setCategoryHidden(category: String?, hidden: Boolean) = hiddenStore.setCategoryHidden(category, hidden)

    fun hiddenCategoryNames(): List<String> = hiddenStore.hiddenCategoryNames()

    suspend fun rename(channelId: String, name: String, regionHint: String?) = withContext(Dispatchers.IO) {
        channelDao.rename(channelId, name, regionHint)
    }

    /**
     * Канал без живых стримов (все источники, что его отдавали, удалены/
     * перестали его показывать) — не то же самое, что "неживой стрим"
     * (lastCheckStatus == "dead", тот остаётся, просто не выбирается при
     * воспроизведении, следующая подзадача). Здесь именно 0 записей
     * ChannelStreamEntity вообще, оставлять такую пустую запись Channel в
     * списке смысла нет.
     */
    suspend fun delete(channelId: String) = withContext(Dispatchers.IO) {
        channelStreamDao.deleteByChannelId(channelId)
        channelDao.deleteById(channelId)
        userEdits?.forget(channelId)
    }

    // ---------- Ручное перемещение и категории (редактор канала) ----------

    /**
     * Переставляет канал внутри списка [viewIds] (в том порядке, в каком его видит пользователь) на место [newIndex].
     * Номера не выдумываются заново: берутся номера самих этих каналов (по возрастанию) и раздаются в новом порядке,
     * поэтому каналы вне списка и их номера не затрагиваются. Если у каналов повторяются номера — слоты
     * делаются строго возрастающими, иначе порядок внутри одинаковых номеров нельзя было бы задать.
     */
    suspend fun reorder(viewIds: List<String>, channelId: String, newIndex: Int) = withContext(Dispatchers.IO) {
        val byId = channelDao.getAll().associateBy { it.id }
        val present = viewIds.filter { it in byId }
        val from = present.indexOf(channelId)
        if (from < 0) return@withContext
        val to = newIndex.coerceIn(0, present.lastIndex)
        if (from == to) return@withContext
        val slots = present.map { byId.getValue(it).sortOrder }.sorted().toMutableList()
        for (i in 1 until slots.size) if (slots[i] <= slots[i - 1]) slots[i] = slots[i - 1] + 1
        val newOrder = present.toMutableList().also { it.add(to, it.removeAt(from)) }
        val changed = ArrayList<String>()
        newOrder.forEachIndexed { i, id ->
            if (byId.getValue(id).sortOrder != slots[i]) {
                channelDao.setSortOrder(id, slots[i])
                changed.add(id)
            }
        }
        userEdits?.lockOrder(changed)
    }

    /** Задать номер канала. Если номер занят другим каналом — они меняются номерами. */
    suspend fun setNumber(channelId: String, number: Int) = withContext(Dispatchers.IO) {
        if (number < 1) return@withContext
        val all = channelDao.getAll()
        val me = all.firstOrNull { it.id == channelId } ?: return@withContext
        if (me.sortOrder == number) return@withContext
        val other = all.firstOrNull { it.id != channelId && it.sortOrder == number }
        channelDao.setSortOrder(channelId, number)
        val locked = arrayListOf(channelId)
        if (other != null) {
            channelDao.setSortOrder(other.id, me.sortOrder)
            locked.add(other.id)
        }
        userEdits?.lockOrder(locked)
    }

    /** Перенести канал в другую категорию (null — «Без категории»). Обновление источника это не отменит. */
    suspend fun moveToCategory(channelId: String, category: String?) = withContext(Dispatchers.IO) {
        channelDao.setCategory(listOf(channelId), normalizeCategory(category))
        userEdits?.lockCategory(listOf(channelId))
    }

    /**
     * Переименовать категорию у всех её каналов. Если новое имя уже есть — категории сольются. Скрытость и место
     * в своём порядке категорий переезжают на новое имя.
     */
    suspend fun renameCategory(oldName: String, newName: String) = withContext(Dispatchers.IO) {
        val target = newName.trim()
        if (target.isEmpty() || target == oldName) return@withContext
        val ids = channelDao.getAll()
            .filter { (it.category?.trim()?.ifBlank { null } ?: HiddenChannelsStore.NO_CATEGORY) == oldName }
            .map { it.id }
        ids.chunked(500).forEach { channelDao.setCategory(it, normalizeCategory(target)) }
        userEdits?.lockCategory(ids)
        userEdits?.renameInCategoryOrder(oldName, target)
        val oldKey = if (oldName == HiddenChannelsStore.NO_CATEGORY) null else oldName
        val newKey = if (target == HiddenChannelsStore.NO_CATEGORY) null else target
        if (hiddenStore.isCategoryHidden(oldKey)) {
            hiddenStore.setCategoryHidden(newKey, true)
            hiddenStore.setCategoryHidden(oldKey, false)
        }
    }

    private fun normalizeCategory(name: String?): String? =
        name?.trim()?.ifBlank { null }?.takeIf { it != HiddenChannelsStore.NO_CATEGORY }

    /** Свой порядок категорий (имена); пустой — порядок по умолчанию (по числу каналов). */
    fun categoryOrder(): List<String> = userEdits?.categoryOrder().orEmpty()

    fun setCategoryOrder(order: List<String>) { userEdits?.setCategoryOrder(order) }

    /**
     * Слияние вручную подтверждённое пользователем (см. UI слияния) — не
     * автоматическая эвристика. targetChannelId остаётся (сохраняет свои
     * canonicalName/isSubscribed/regionHint как есть), sourceChannelId
     * теряет все свои ChannelStreamEntity (переносятся на target) и
     * удаляется целиком. Если у обоих каналов был стрим от одного и того
     * же источника — после переноса у target оказывались два разных id,
     * указывающих на тот же (sourceId, физический стрим). Раньше это было
     * отмечено как известное ограничение ("сама не исчезнет") — теперь
     * дочищаем сразу: группируем по (sourceId, streamUrl), из каждой
     * группы дублей оставляем один (с наивысшим приоритетом), остальные
     * удаляем.
     */
    suspend fun merge(sourceChannelId: String, targetChannelId: String) = withContext(Dispatchers.IO) {
        if (sourceChannelId == targetChannelId) return@withContext
        channelStreamDao.reassignChannel(sourceChannelId, targetChannelId)
        channelDao.deleteById(sourceChannelId)

        val duplicateIds = channelStreamDao.getByChannelId(targetChannelId)
            .groupBy { it.sourceId to it.streamUrl }
            .values
            .filter { it.size > 1 }
            .flatMap { group -> group.sortedBy { it.priority }.drop(1).map { it.id } }
        duplicateIds.chunked(500).forEach { channelStreamDao.deleteByIds(it) }
    }
}
