package com.platinum.ott.data.local.dao

import androidx.room.*
import com.platinum.ott.data.local.entity.ChannelEntity

@Dao
interface ChannelDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(channel: ChannelEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(channels: List<ChannelEntity>)

    @Query("SELECT * FROM channels ORDER BY sortOrder ASC")
    suspend fun getAll(): List<ChannelEntity>

    @Query("SELECT * FROM channels WHERE isSubscribed = 1 ORDER BY sortOrder ASC")
    suspend fun getSubscribed(): List<ChannelEntity>

    @Query("SELECT * FROM channels WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ChannelEntity?

    // PROMPT_EPG.md, подзадача 6 (заппинг по номерам) — только среди
    // подписанных: набирая номер на пульте, пользователь дозванивается до
    // канала из СВОЕГО списка, не до любого канала каталога панели.
    @Query("SELECT * FROM channels WHERE sortOrder = :number AND isSubscribed = 1 LIMIT 1")
    suspend fun getSubscribedByNumber(number: Int): ChannelEntity?

    // Для авто-нумерации новых каналов без явного tvg-chno/num от источника
    // (см. ChannelMatchingRepository.resolveChannelId()) — следующий
    // свободный номер, а не 0/повтор уже занятого.
    @Query("SELECT MAX(sortOrder) FROM channels")
    suspend fun getMaxSortOrder(): Int?

    /** Логотип из XMLTV <icon> — только если у канала своего нет. */
    @Query("UPDATE channels SET logo = :logo WHERE id = :id AND (logo IS NULL OR logo = '')")
    suspend fun setLogoIfEmpty(id: String, logo: String): Int

    @Query("UPDATE channels SET isSubscribed = :isSubscribed WHERE id = :id")
    suspend fun setSubscribed(id: String, isSubscribed: Boolean)

    @Query("UPDATE channels SET canonicalName = :name, regionHint = :regionHint WHERE id = :id")
    suspend fun rename(id: String, name: String, regionHint: String?)

    @Query("DELETE FROM channels WHERE id = :id")
    suspend fun deleteById(id: String)

    // Ручные правки пользователя (редактор канала/категории). Int-возврат — тот же обход KSP2, что и ниже.
    @Query("UPDATE channels SET sortOrder = :sortOrder WHERE id = :id")
    suspend fun setSortOrder(id: String, sortOrder: Int): Int

    @Query("UPDATE channels SET category = :category WHERE id IN (:ids)")
    suspend fun setCategory(ids: List<String>, category: String?): Int

    // Каналы-сироты (потоков больше нет ни в одном источнике). Подписки на каналы убраны (20.10.2026) —
    // колонка isSubscribed осталась в схеме, но у всех каналов = 1, поэтому чистим любых сирот.
    // Int-возврат — обход бага KSP2 с неявным Unit.
    @Query("DELETE FROM channels WHERE id NOT IN (SELECT DISTINCT channelId FROM channel_streams)")
    suspend fun deleteOrphans(): Int

    // Подписок больше нет: все каналы «подписаны» (так продолжают работать getSubscribed() и всё, что на нём стоит —
    // заппинг, телепрограмма, проверка ссылок). Идемпотентно, вызывается при старте сессии.
    @Query("UPDATE channels SET isSubscribed = 1 WHERE isSubscribed = 0")
    suspend fun subscribeAll(): Int
}
