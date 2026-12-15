package com.platinum.ott.data.repository

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Готовый к показу список каналов, общий для всего процесса. Его собирают и экран «Каналы» (с обновлением при
 * каждом открытии), и фоновый прогрев после запуска приложения — поэтому к первому открытию список обычно уже готов.
 * Сборка идёт под замком: если она уже идёт, второй запрос ждёт и берёт её результат, а не разбирает всё заново.
 */
object ChannelListCache {
    class Snapshot(val channels: List<ChannelUiItem>, val hidden: List<String>, val order: List<String>, val builtAt: Long)

    @Volatile var snapshot: Snapshot? = null
        private set
    private val lock = Mutex()

    /** Сбросить готовый список (например, после включения/выключения источника): следующая загрузка соберёт его заново. */
    fun invalidate() { snapshot = null }

    /**
     * Свежий список. [maxAgeMs] — насколько старый уже собранный список годится (0 — всегда собирать заново).
     * [storeEmpty] = false — пустой результат (канал ещё не добавлены) не запоминать, чтобы экран не показал
     * «ничего нет» вместо «Загружаю каналы…».
     */
    suspend fun load(repository: ChannelRepository, maxAgeMs: Long = 0L, storeEmpty: Boolean = true): Snapshot = lock.withLock {
        val cached = snapshot
        if (cached != null && maxAgeMs > 0L && SystemClock.elapsedRealtime() - cached.builtAt < maxAgeMs) return@withLock cached
        // Подписанные — сначала, внутри группы — по алфавиту. Ошибка чтения БД не должна ронять приложение — пустой список.
        val raw = try {
            repository.getAll()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("ChannelListCache", "load failed", e)
            emptyList()
        }
        // Сортировка — вне главного потока и с одним lowercase() на канал (раньше — на каждое сравнение). Порядок тот же.
        val sorted = withContext(Dispatchers.Default) {
            raw.map { it.canonicalName.lowercase() to it }.sortedBy { it.first }.map { it.second }
        }
        val s = Snapshot(sorted, repository.hiddenCategoryNames(), repository.categoryOrder(), SystemClock.elapsedRealtime())
        if (sorted.isNotEmpty() || storeEmpty) snapshot = s
        s
    }
}
