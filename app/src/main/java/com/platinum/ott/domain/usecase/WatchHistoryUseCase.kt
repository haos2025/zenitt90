package com.platinum.ott.domain.usecase

import com.platinum.ott.data.local.dao.WatchHistoryDao
import com.platinum.ott.data.local.entity.WatchHistoryEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class WatchHistoryUseCase(private val dao: WatchHistoryDao) {
    fun getRecent(limit: Int = 50): Flow<List<WatchHistoryEntity>> = dao.getRecent(limit)

    // WatchHistoryUseCase.getRecent() отдаёт плоский список, по одной строке
    // на каждую просмотренную серию — если посмотреть подряд 5 серий одного
    // сериала, в списке было 5 строк. dao.getRecent() уже сортирует по
    // watchedAt DESC, поэтому для схлопывания достаточно взять первую
    // встретившуюся запись на каждый seriesId (она же самая свежая) и
    // пропустить остальные из той же группы; записи без seriesId (обычные
    // фильмы, и старые записи до миграции — там seriesId = null) идут как
    // раньше, по одной.
    //
    // Раньше это жило только внутри HistoryViewModel — вынесено сюда, чтобы
    // HomeViewModel (ряд "Продолжить просмотр", PROMPT_HOME_FEED_REDESIGN.md)
    // переиспользовал готовый результат напрямую, не изобретая вторую копию
    // того же алгоритма (см. HistoryViewModel.kt — теперь тоже вызывает это).
    // ФИКС (аудит): раньше дедуп применялся ПОСЛЕ dao.getRecent(limit) —
    // если посмотреть подряд, скажем, 40 серий одного сериала, эти 40
    // сырых строк почти целиком занимали лимит в 50, и после схлопывания
    // в "Продолжить просмотр"/"История" оставалось 2-3 позиции вместо 50,
    // а старые фильмы физически не попадали в выборку. Теперь берём сырых
    // записей с запасом (в RAW_POOL_MULTIPLIER раз больше) ДО дедупликации,
    // и уже потом обрезаем до реального limit.
    fun getRecentDeduped(limit: Int = 50): Flow<List<WatchHistoryEntity>> = getRecent(limit * RAW_POOL_MULTIPLIER).map { dedupBySeries(it, limit) }

    /**
     * То же, но каналы отсеиваются уже в SQL — до лимита. Раньше главная брала 30 записей вместе с каналами и
     * только потом вычёркивала их: у кого в истории много переключений каналов, ряд «Продолжить» оставался почти пустым.
     */
    fun getRecentDedupedNoChannels(limit: Int = 50): Flow<List<WatchHistoryEntity>> =
        dao.getRecentNoChannels(limit * RAW_POOL_MULTIPLIER).map { dedupBySeries(it, limit) }

    private fun dedupBySeries(entries: List<WatchHistoryEntity>, limit: Int): List<WatchHistoryEntity> {
        val seenSeries = HashSet<String>()
        return entries.filter { entry ->
            val seriesId = entry.seriesId
            seriesId == null || seenSeries.add(seriesId)
        }.take(limit)
    }

    private companion object {
        const val RAW_POOL_MULTIPLIER = 5
    }

    suspend fun getByContentId(contentId: String) = dao.getByContentId(contentId)
    // Кусками по 500: у SQLite на старых Android лимит ~999 значений в одном IN (...), у больших сериалов запрос падал.
    suspend fun getByContentIds(contentIds: List<String>) = contentIds.chunked(500).flatMap { dao.getByContentIds(it) }
    suspend fun saveProgress(contentId: String, title: String, poster: String?, positionMs: Long, durationMs: Long, seriesId: String? = null) {
        val completed = durationMs > 0 && positionMs.toFloat() / durationMs > 0.95f
        dao.upsert(WatchHistoryEntity(contentId, title, poster, positionMs, durationMs, completed = completed, seriesId = seriesId))
    }
    suspend fun delete(contentId: String) = dao.deleteByContentId(contentId)
    suspend fun clearAll() = dao.clearAll()
}
