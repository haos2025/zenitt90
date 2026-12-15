package com.platinum.ott.data.repository

import com.platinum.ott.data.local.dao.ChannelDao
import com.platinum.ott.data.local.dao.ChannelStreamDao
import com.platinum.ott.data.local.entity.ChannelEntity
import com.platinum.ott.data.local.entity.ChannelStreamEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Единая сырая форма канала независимо от протокола-источника (M3U-запись
 * с tvg-id или Xtream XtreamLiveStreamInfo с epg_channel_id) — сам
 * ChannelMatchingRepository не знает и не должен знать, откуда пришли эти
 * данные, только как их свести в Channel/ChannelStream.
 */
data class RawChannelCandidate(
    val tvgId: String?,
    val name: String,
    val logo: String?,
    val category: String?,
    val streamUrl: String,
    val userAgent: String? = null,
    val referrer: String? = null,
    // PROMPT_EPG.md, подзадача 2 — числовой Xtream stream_id ЭТОГО
    // источника, если кандидат пришёл из XtreamVodClient.fetchLiveStreams()
    // (см. ChannelStreamEntity.externalStreamId). Всегда null для M3U —
    // там его физически нет, EPG для таких каналов только через XMLTV.
    val externalStreamId: String? = null,
    // PROMPT_EPG.md, подзадача 5 — см. ChannelStreamEntity.catchupDays/
    // catchupTemplate, ровно тот же смысл, просто на кандидате ДО того,
    // как он станет ChannelStreamEntity.
    val catchupDays: Int = 0,
    val catchupTemplate: String? = null,
    // PROMPT_EPG.md, подзадача 6 — см. ChannelEntity.sortOrder (тот же
    // номер, до превращения кандидата в канал).
    val channelNumber: Int? = null,
    // tvg-language из плейлиста («Russian», «English;Russian») — признак русскоязычного канала, если источник его даёт.
    val language: String? = null
)

/**
 * PROMPT_IPTV_FOUNDATION.md, подзадача "Сопоставление каналов между
 * источниками" — продуктовое решение: НЕ по тексту названия (риск
 * склеить разные часовые пояса/регионы), а по tvg-id, если он есть и
 * совпал с уже существующим каналом. Если tvg-id нет или не совпал ни с
 * чем — новый Channel с isSubscribed = false, слияние с существующим
 * каналом — только вручную через UI (следующая подзадача), никогда не
 * автоматической эвристикой по имени.
 */
class ChannelMatchingRepository(
    private val channelDao: ChannelDao,
    private val channelStreamDao: ChannelStreamDao,
    // Каналы с ручной сменой категории/номера обновление источника не перезаписывает (см. ChannelUserEditsStore).
    private val userEdits: ChannelUserEditsStore? = null,
    // Перенос избранного и истории при склейке дублей (старый id канала → id объединённого канала).
    private val favoritesDao: com.platinum.ott.data.local.dao.FavoritesDao? = null,
    private val watchHistoryDao: com.platinum.ott.data.local.dao.WatchHistoryDao? = null,
    // Категории 18+ скрываются сами при первом появлении (пользователь может показать — тогда не трогаем).
    private val hiddenStore: HiddenChannelsStore? = null
) {
    /** Проставить логотип из XMLTV, если у канала его нет. true — логотип записан. */
    suspend fun setLogoIfEmpty(channelId: String, rawLogo: String): Boolean {
        val clean = cleanChannelLogo(rawLogo) ?: return false
        return channelDao.setLogoIfEmpty(channelId, clean) > 0
    }

    /** Все каналы (для сопоставления EPG по названию). */
    suspend fun allChannels(): List<com.platinum.ott.data.local.entity.ChannelEntity> = channelDao.getAll()

    /** Автоскрытие нерусских и пропуск EPG; задаётся в SessionGraph. */
    @Volatile var policy: ChannelPolicy? = null

    /** Каналы, для которых нужно грузить программу: без скрытых, нерусских и «безпрограммных» (см. ChannelPolicy.skipEpg). */
    suspend fun epgChannels(): List<com.platinum.ott.data.local.entity.ChannelEntity> {
        // Каналы выключенных источников программу не получают (их не видно в списке).
        val off = channelStreamDao.unavailableChannelIds().toHashSet()
        val all = channelDao.getAll().let { l -> if (off.isEmpty()) l else l.filterNot { it.id in off } }
        val p = policy ?: return all
        return all.filterNot { p.skipEpg(it.id, it.canonicalName, it.category) }
    }

    /**
     * Обрабатывает полный список каналов ОДНОГО источника за один refresh().
     * Тот же принцип "не чистим кэш, пока не убедились", что и в
     * PlaylistSourceRepository.refresh() для playlist_movies — пустой
     * список ничего не удаляет (транзиентная ошибка сети/парсинга не
     * должна стирать уже накопленные каналы этого источника).
     */
    // ФИКС (аудит): теперь возвращает только что записанные ChannelStreamEntity
    // (channelId + externalStreamId) — PlaylistSourceRepository.refresh()
    // использует это для fallback-EPG (get_short_epg по каждому каналу),
    // когда у панели нет xmltv.php. Раньше matchAndStore() ничего не
    // возвращал, и единственный уже готовый способ узнать channelId по
    // Xtream stream_id пришлось бы писать заново отдельным запросом.
    /**
     * Убирает все потоки каналов источника (когда после пересчёта разведения у источника
     * не осталось записей-каналов) и чистит неподписанные каналы-сироты. Вызывать только
     * после УСПЕШНОГО разбора плейлиста с записями — не при сетевом сбое.
     */
    suspend fun clearSourceAndCleanOrphans(sourceId: String) = withContext(Dispatchers.IO) {
        channelStreamDao.deleteBySourceId(sourceId)
        channelDao.deleteOrphans()
    }

    /** Сколько потоков-каналов принесёт источник (для фильтра «каналы / каталог» в списке источников). */
    suspend fun countStreamsBySource(sourceId: String): Int = withContext(Dispatchers.IO) { channelStreamDao.countBySourceId(sourceId) }

    /** Только чистка сирот (после обычной замены потоков источника). */
    suspend fun cleanOrphans() = withContext(Dispatchers.IO) { channelDao.deleteOrphans() }

    /** Подписок на каналы больше нет: все каналы показываются (см. ChannelDao.subscribeAll). */
    suspend fun subscribeAll() = withContext(Dispatchers.IO) { channelDao.subscribeAll() }

    /**
     * Сохраняет каналы источника. Варианты ОДНОГО канала склеиваются в один канал с несколькими
     * потоками: «Россия 1», «Россия 1 HD», «Россия 1 FHD», «Россия 1 HD orig» → канал «Россия 1»
     * (качество — по названию потока, переключение при сбое — готовым механизмом плеера).
     * Региональные версии («+0 (Элиста)») и сдвиги («+2») — отдельные каналы. Если есть tvg-id —
     * склейка по нему (как раньше). [mergeDuplicates] = false возвращает прежнее поведение «одно имя — один канал».
     *
     * Уже существующие каналы сохраняют свой id (избранное, скрытие, ручные правки не теряются);
     * если раньше дубли были отдельными каналами, их избранное/история переносятся на объединённый.
     */
    suspend fun matchAndStore(
        sourceId: String,
        candidates: List<RawChannelCandidate>,
        mergeDuplicates: Boolean = true,
        // Источник «доверенный» (русскоязычный): все его каналы автоскрытие нерусских не трогает (см. OpenSources).
        trustAll: Boolean = false
    ): List<ChannelStreamEntity> {
        if (candidates.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            // Health-check данные (lastCheckedAt/lastCheckStatus) и ручной
            // priority конкретного стрима нужно перенести на новые записи —
            // иначе каждый refresh() обнулял бы результат health-check
            // (следующая подзадача этой темы) обратно в "unknown".
            val previousStreams = channelStreamDao.getBySourceId(sourceId).associateBy { it.id }
            val infos = candidates.map { ChannelNameParts.parse(it.name) }

            // Написание категорий провайдера («кино», «спорт») — чтобы автокатегории не дублировали их регистром.
            val knownCategories = HashMap<String, String>()
            for (c in candidates) c.category?.trim()?.takeIf { it.isNotEmpty() }?.let { knownCategories.putIfAbsent(it.lowercase(), it) }

            // Группы вариантов одного канала (порядок — как в плейлисте).
            val groups = LinkedHashMap<String, MutableList<Int>>()
            candidates.forEachIndexed { i, c ->
                val key = when {
                    c.tvgId != null -> "t:${c.tvgId}"
                    mergeDuplicates -> "n:${infos[i].mergeKey}"
                    else -> "s:${slug(c.name)}"
                }
                groups.getOrPut(key) { ArrayList() }.add(i)
            }

            val existingById = channelDao.getAll().associateBy { it.id }
            var maxOrder = channelDao.getMaxSortOrder() ?: 0
            val channelsOut = ArrayList<ChannelEntity>(groups.size)
            val newStreams = ArrayList<ChannelStreamEntity>(candidates.size)
            val remap = LinkedHashMap<String, String>()
            val usedChannelIds = HashSet<String>()
            // Новые каналы, которые сразу скрыты автоскрытием (нерусские), получают номера ПОСЛЕ остальных:
            // иначе у нужных каналов были бы «дырявые» номера вроде 4521 и 7003 среди тысяч скрытых.
            val deferredNumbering = ArrayList<Int>()
            // Русскоязычные каналы (из доверенного источника или с tvg-language «Russian») — не скрываются как «чужие».
            val trustedIds = ArrayList<String>()

            for ((key, indices) in groups) {
                // Лучший по умолчанию вариант — первым (HD, затем FHD, …; при равенстве — как в плейлисте).
                val members = indices.sortedBy { infos[it].qualityRank }
                val lead = members.first()
                val leadInfo = infos[lead]
                val leadCandidate = candidates[lead]

                var channelId: String
                if (key.startsWith("t:")) {
                    channelId = "ch_tvg_${leadCandidate.tvgId}"
                } else {
                    val legacyIds = indices.map { "ch_unmatched_${sourceId}_${slug(candidates[it].name)}" }
                    val computed = if (key.startsWith("n:")) "ch_unmatched_${sourceId}_${slug(leadInfo.baseName.replace("+", " plus "))}"
                        else legacyIds.first()
                    channelId = (legacyIds + computed).firstOrNull { it in existingById && it !in usedChannelIds } ?: computed
                    // Остальные прежние «каналы-дубли» этого же канала сливаем в основной.
                    for (old in legacyIds) if (old != channelId && old in existingById) remap[old] = channelId
                }
                // Страховка: два разных ключа не должны дать один id (разные написания → один slug).
                if (!usedChannelIds.add(channelId)) {
                    channelId = channelId + "_" + Integer.toHexString(key.hashCode())
                    usedChannelIds.add(channelId)
                }

                val isTrusted = trustAll || members.any { ChannelClassifier.isRussianLanguageTag(candidates[it].language) }
                if (isTrusted) trustedIds.add(channelId)

                val categories = members.map { candidates[it].category }
                val computedCategory = ChannelCategorizer.categoryFor(categories, leadInfo, knownCategories)
                val logo = members.firstNotNullOfOrNull { cleanChannelLogo(candidates[it].logo) }
                val number = members.firstNotNullOfOrNull { candidates[it].channelNumber }
                val displayName = leadInfo.baseName

                val existing = existingById[channelId]
                if (existing == null) {
                    val finalCategory = computedCategory ?: leadCandidate.category
                    val deferNumber = number == null && !isTrusted && policy?.isAutoHidden(channelId, displayName, finalCategory) == true
                    if (deferNumber) deferredNumbering.add(channelsOut.size) else maxOrder += 1
                    channelsOut.add(
                        ChannelEntity(
                            id = channelId,
                            canonicalName = displayName,
                            tvgId = leadCandidate.tvgId,
                            logo = logo,
                            category = computedCategory ?: leadCandidate.category,
                            isSubscribed = true,
                            // PROMPT_EPG.md, подзадача 6 — явный tvg-chno/num, если источник его дал; иначе
                            // следующий свободный номер. Присваивается ОДИН РАЗ при первом появлении канала.
                            sortOrder = number ?: (if (deferNumber) 0 else maxOrder)
                        )
                    )
                } else {
                    // Имя обновляем, только если его не меняли вручную: оно совпадает с названием одного из вариантов.
                    val untouched = members.any { candidates[it].name == existing.canonicalName } || existing.canonicalName == displayName
                    channelsOut.add(
                        existing.copy(
                            canonicalName = if (untouched) displayName else existing.canonicalName,
                            logo = logo ?: cleanChannelLogo(existing.logo),
                            category = if (userEdits?.isCategoryLocked(channelId) == true) existing.category
                                else computedCategory ?: leadCandidate.category ?: existing.category,
                            // Источник авторитетен для ЯВНОГО номера; молчание не откатывает уже присвоенный.
                            sortOrder = if (userEdits?.isOrderLocked(channelId) == true) existing.sortOrder
                                else number ?: existing.sortOrder
                        )
                    )
                }

                // Потоки: первый (лучший) — с прежним id «cs_<источник>_<канал>», остальные — с суффиксом.
                val seenUrls = HashSet<String>()
                val usedStreamIds = HashSet<String>()
                for (idx in members) {
                    val c = candidates[idx]
                    if (!seenUrls.add(c.streamUrl)) continue
                    var streamId = if (usedStreamIds.isEmpty()) "cs_${sourceId}_$channelId" else "cs_${sourceId}_${channelId}_${slug(c.name)}"
                    var n = 2
                    while (!usedStreamIds.add(streamId)) { streamId = "cs_${sourceId}_${channelId}_${slug(c.name)}_${n++}" }
                    val previous = previousStreams[streamId]
                    newStreams.add(
                        ChannelStreamEntity(
                            id = streamId,
                            channelId = channelId,
                            sourceId = sourceId,
                            streamUrl = c.streamUrl,
                            rawTitle = c.name,
                            userAgent = c.userAgent,
                            referrer = c.referrer,
                            lastCheckedAt = previous?.lastCheckedAt,
                            lastCheckStatus = previous?.lastCheckStatus ?: "unknown",
                            consecutiveFailures = previous?.consecutiveFailures ?: 0,
                            priority = previous?.priority ?: 0,
                            // Не falls back на previous, в отличие от health-check-полей выше: candidate — это
                            // ВСЕГДА свежий ответ панели ЭТОГО refresh().
                            externalStreamId = c.externalStreamId,
                            catchupDays = c.catchupDays,
                            catchupTemplate = c.catchupTemplate
                        )
                    )
                }
            }

            if (trustedIds.isNotEmpty()) policy?.trusted?.addAll(trustedIds)

            for (i in deferredNumbering) {
                maxOrder += 1
                channelsOut[i] = channelsOut[i].copy(sortOrder = maxOrder)
            }

            hiddenStore?.let { store ->
                val adultMarkers = listOf("взросл", "adult", "xxx", "18+", "эрот", "erotic")
                channelsOut.mapNotNull { it.category }.distinct()
                    .filter { cat -> adultMarkers.any { cat.lowercase().contains(it) } }
                    .forEach { cat -> if (!store.hasCategoryDecision(cat)) store.setCategoryHidden(cat, true) }
            }

            // Пачками, одной транзакцией на пачку: тысячи каналов по одному — минуты на слабой приставке.
            channelsOut.chunked(400).forEach { channelDao.upsertAll(it) }
            channelStreamDao.deleteBySourceId(sourceId)
            newStreams.chunked(400).forEach { channelStreamDao.upsertAll(it) }

            // Прежний канал мог оказаться основным у другой группы — такой не трогаем.
            remap.keys.removeAll(usedChannelIds)
            if (remap.isNotEmpty()) migrateMergedChannels(remap)
            newStreams
        }
    }

    /** Избранное и история прежних каналов-дублей переезжают на объединённый канал; пустые дубли удаляются. */
    private suspend fun migrateMergedChannels(remap: Map<String, String>) {
        val favorites = favoritesDao
        val history = watchHistoryDao
        for ((old, target) in remap) {
            try {
                if (favorites != null) {
                    val fav = favorites.getFavoriteByContentId(old)
                    if (fav != null) {
                        if (favorites.getFavoriteByContentId(target) == null) {
                            favorites.insertFavorite(fav.copy(id = 0, contentId = target, updatedAt = System.currentTimeMillis()))
                        }
                        favorites.deleteByContentId(old)
                    }
                }
                if (history != null) {
                    val h = history.getByContentId(old)
                    if (h != null) {
                        if (history.getByContentId(target) == null) history.upsert(h.copy(contentId = target))
                        history.deleteByContentId(old)
                    }
                }
                if (channelStreamDao.getByChannelId(old).isEmpty()) channelDao.deleteById(old)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Перенос — забота о данных пользователя, но не повод ронять импорт каналов.
            }
        }
    }

    private fun slug(name: String): String =
        name.trim().lowercase()
            .replace(Regex("[^a-zа-яё0-9]+"), "_")
            .trim('_')
            .ifBlank { "unnamed" }
}
