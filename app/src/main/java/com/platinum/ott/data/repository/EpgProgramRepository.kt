package com.platinum.ott.data.repository

import com.platinum.ott.data.local.dao.EpgProgramDao
import com.platinum.ott.data.local.entity.EpgProgramEntity
import com.platinum.ott.data.playlist.XtreamEpgProgram
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * PROMPT_EPG.md, подзадача 1 — тонкая обёртка над EpgProgramDao, тот же
 * принцип, что и ChannelRepository/ChannelMatchingRepository рядом:
 * репозиторий сам не парсит XMLTV/Xtream (это подзадачи 2-3, будут
 * записывать сюда через replaceProgramsForChannel()) — здесь только
 * хранение/чтение уже готовых программ и фоновая чистка окна.
 */
class EpgProgramRepository(
    private val epgProgramDao: EpgProgramDao
) {
    suspend fun getForChannelInRange(channelId: String, fromMillis: Long, toMillis: Long): List<EpgProgramEntity> =
        withContext(Dispatchers.IO) { epgProgramDao.getForChannelInRange(channelId, fromMillis, toMillis) }

    suspend fun searchByTitle(query: String, nowMillis: Long = System.currentTimeMillis(), limit: Int = 50): List<EpgProgramEntity> =
        withContext(Dispatchers.IO) { epgProgramDao.searchByTitle(query, nowMillis, limit) }

    /** (всего программ в базе, число каналов, у которых есть программа от «сейчас» и дальше). */
    suspend fun stats(nowMillis: Long = System.currentTimeMillis()): Pair<Int, Int> =
        withContext(Dispatchers.IO) { epgProgramDao.countAll() to epgProgramDao.countChannelsWithFuture(nowMillis) }

    suspend fun getCurrentForChannel(channelId: String, nowMillis: Long = System.currentTimeMillis()): EpgProgramEntity? =
        withContext(Dispatchers.IO) { epgProgramDao.getCurrentForChannel(channelId, nowMillis) }

    suspend fun replaceProgramsForChannel(channelId: String, programs: List<EpgProgramEntity>) =
        withContext(Dispatchers.IO) { epgProgramDao.replaceForChannel(channelId, programs) }

    // PROMPT_EPG.md, подзадача 2 — точка входа для XtreamEpgClient
    // (get_short_epg/get_epg): в отличие от replaceProgramsForChannel(),
    // НЕ удаляет остальные программы канала перед записью — short_epg
    // отдаёт только ближайшие N программ, а не расписание целиком, полная
    // замена стёрла бы уже накопленные из XMLTV (подзадача 3) слоты вне
    // этого маленького окна. Маппинг DTO→Entity — здесь, а не в вызывающем
    // коде: составной id ("channelId:startTimeMillis") — деталь схемы
    // EpgProgramEntity, вызывающему коду (PlaylistSourceRepository) знать
    // о ней незачем.
    suspend fun upsertFromXtream(channelId: String, programs: List<XtreamEpgProgram>, shiftMillis: Long = 0L) {
        if (programs.isEmpty()) return
        val entities = programs.map { p ->
            EpgProgramEntity(
                id = "$channelId:${p.startTimeMillis + shiftMillis}",
                channelId = channelId,
                title = EpgWindow.clampTitle(p.title),
                description = EpgWindow.clampDescription(p.description),
                startTimeMillis = p.startTimeMillis + shiftMillis,
                endTimeMillis = p.endTimeMillis + shiftMillis
            )
        }
        withContext(Dispatchers.IO) { epgProgramDao.upsertAll(entities) }
    }

    // Прошлый край скользящего окна (−2ч, см. PROMPT_EPG.md) — вызывается
    // EpgCleanupWorker по расписанию, не при каждом чтении: чтение сетки
    // (getForChannelInRange) и так не покажет то, что вне окна, лишняя
    // чистка на каждый запрос была бы избыточной работой с БД.
    suspend fun cleanupOutsideWindow() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        // Сначала по глубине архива каждого канала (нет архива — 2 ч, архив 1 сутки — сутки и т. д.), затем общий потолок.
        epgProgramDao.deleteStartingAfter(now + EpgWindow.FUTURE_MS)
        for (days in 0 until EpgWindow.MAX_PAST_DAYS) epgProgramDao.deleteOlderForArchiveUpTo(now - EpgWindow.pastMillis(days), days)
        epgProgramDao.deleteOlderThan(now - EpgWindow.pastMillis(epgProgramDao.maxCatchupDays()))
        epgProgramDao.deleteOrphans()
    }

    /** Глубина архива по каналам (только у каналов с архивом) — чтобы прошлую программу хранить по-разному. */
    suspend fun catchupDaysByChannel(): Map<String, Int> = withContext(Dispatchers.IO) {
        epgProgramDao.catchupByChannel().associate { it.channelId to it.days }
    }

    /** Сколько прошлого хранить сейчас (мс): глубина архива каналов, но не больше потолка EpgWindow. */
    suspend fun pastWindowMillis(): Long = withContext(Dispatchers.IO) { EpgWindow.pastMillis(epgProgramDao.maxCatchupDays()) }
}
