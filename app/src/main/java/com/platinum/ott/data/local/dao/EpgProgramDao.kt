package com.platinum.ott.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.platinum.ott.data.local.entity.EpgProgramEntity

/** Глубина архива канала (наибольшая среди его потоков), только для каналов с архивом. */
data class ChannelCatchup(val channelId: String, val days: Int)

@Dao
interface EpgProgramDao {
    // REPLACE, не IGNORE — при повторном фетче того же канала актуальная
    // версия программы (например, изменившееся описание/время) должна
    // перезаписать старую строку с тем же составным id, см. комментарий
    // в EpgProgramEntity.kt.
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(programs: List<EpgProgramEntity>)

    // Используется UI сеткой программ (подзадача 5) — все программы канала,
    // которые хоть частично попадают в запрошенный диапазон (не только
    // начинающиеся внутри него, иначе программа, начавшаяся до fromMillis,
    // но всё ещё идущая, пропала бы из выдачи).
    @Query(
        "SELECT * FROM epg_programs WHERE channelId = :channelId " +
            "AND endTimeMillis > :fromMillis AND startTimeMillis < :toMillis " +
            "ORDER BY startTimeMillis ASC"
    )
    suspend fun getForChannelInRange(channelId: String, fromMillis: Long, toMillis: Long): List<EpgProgramEntity>

    // "Сейчас идёт" для канала — например, для строки текущей программы
    // в списке каналов до того, как будет готова полная сетка (подзадача 5).
    @Query(
        "SELECT * FROM epg_programs WHERE channelId = :channelId " +
            "AND startTimeMillis <= :nowMillis AND endTimeMillis > :nowMillis LIMIT 1"
    )
    suspend fun getCurrentForChannel(channelId: String, nowMillis: Long): EpgProgramEntity?

    // Поиск передач по названию (поле поиска в EPG-сетке) — только ещё не закончившиеся.
    @Query(
        "SELECT * FROM epg_programs WHERE title LIKE '%' || :query || '%' " +
            "AND endTimeMillis > :nowMillis ORDER BY startTimeMillis ASC LIMIT :limit"
    )
    suspend fun searchByTitle(query: String, nowMillis: Long, limit: Int): List<EpgProgramEntity>

    @Query("SELECT COUNT(*) FROM epg_programs")
    suspend fun countAll(): Int

    @Query("SELECT COUNT(DISTINCT channelId) FROM epg_programs WHERE endTimeMillis > :nowMillis")
    suspend fun countChannelsWithFuture(nowMillis: Long): Int

    // Полная замена расписания канала одним свежим фетчем: старые слоты,
    // которых больше нет в новом XMLTV/Xtream-ответе (сетка передач могла
    // измениться), REPLACE по upsertAll не удалит сам по себе — только
    // явный delete-затем-insert в одной транзакции (используется парсерами
    // из подзадачи 3) гарантирует, что расписание канала не содержит и
    // старых, и новых версий одновременно.
    //
    // Прошлое НЕ стирается: удаляется только то, что заканчивается позже начала нового расписания, — иначе архив
    // («смотреть с начала» для передач вчерашнего и позавчерашнего дня) терялся бы при каждом обновлении EPG,
    // стоит провайдеру отдавать XMLTV только с текущего момента. Пустой ответ, как и раньше, очищает канал целиком.
    @Transaction
    suspend fun replaceForChannel(channelId: String, programs: List<EpgProgramEntity>) {
        val from = programs.minOfOrNull { it.startTimeMillis }
        if (from == null) deleteForChannel(channelId) else deleteEndingAfter(channelId, from)
        upsertAll(programs)
    }

    @Query("DELETE FROM epg_programs WHERE channelId = :channelId AND endTimeMillis > :fromMillis")
    suspend fun deleteEndingAfter(channelId: String, fromMillis: Long)

    // Наибольшая глубина архива среди потоков — от неё зависит, сколько прошлого EPG хранить (см. EpgWindow).
    @Query("SELECT COALESCE(MAX(catchupDays), 0) FROM channel_streams")
    suspend fun maxCatchupDays(): Int

    @Query("DELETE FROM epg_programs WHERE channelId = :channelId")
    suspend fun deleteForChannel(channelId: String)

    @Query("SELECT channelId, MAX(catchupDays) AS days FROM channel_streams GROUP BY channelId HAVING MAX(catchupDays) > 0")
    suspend fun catchupByChannel(): List<ChannelCatchup>

    // Прошлое по каналам: у канала без архива хранится только короткое «прошлое» (2 ч), у канала с архивом — столько
    // суток, сколько в архиве. Эта выборка стирает старее cutoff программы каналов, у которых архив НЕ глубже [days] суток.
    @Query("DELETE FROM epg_programs WHERE endTimeMillis < :cutoffMillis AND channelId NOT IN (SELECT channelId FROM channel_streams WHERE catchupDays > :days)")
    suspend fun deleteOlderForArchiveUpTo(cutoffMillis: Long, days: Int)

    // Фоновая чистка (EpgCleanupWorker) — прошлый край скользящего окна:
    // программы, которые уже полностью закончились раньше cutoffMillis.
    @Query("DELETE FROM epg_programs WHERE endTimeMillis < :cutoffMillis")
    suspend fun deleteOlderThan(cutoffMillis: Long)

    // Будущее дальше окна «вперёд» (настройка EPG): после уменьшения окна лишнее стирается.
    @Query("DELETE FROM epg_programs WHERE startTimeMillis > :cutoffMillis")
    suspend fun deleteStartingAfter(cutoffMillis: Long)

    // Программа каналов, которых в базе уже нет (канал удалён вместе с потоками при обновлении плейлиста): раньше
    // такие строки лежали, пока не истечёт срок по времени, и занимали место зря.
    @Query("DELETE FROM epg_programs WHERE channelId NOT IN (SELECT id FROM channels)")
    suspend fun deleteOrphans(): Int
}
