package com.platinum.ott.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.platinum.ott.core.SessionGraph
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/**
 * PROMPT_EPG.md, подзадача 1 — тот же принцип @HiltWorker + @AssistedInject,
 * что и SeriesUpdateWorker.kt/ChannelHealthCheckWorker.kt (см. комментарий в
 * SeriesUpdateWorker.kt про HiltWorkerFactory/отключённый автоинициализатор
 * WorkManager, на всё приложение он один).
 *
 * 6 часов, не чаще — прошлый край окна двигается медленно (−2ч), незачем
 * гонять чистку так же часто, как health-check каналов (30 минут); не реже
 * тоже нежелательно — до появления парсеров (подзадача 3) таблица пустая,
 * но как только они начнут писать сюда полное расписание при каждом
 * refresh() источника, старые слоты не удаляются сами по себе
 * (см. комментарий в EpgProgramDao.kt про upsert vs delete), и без
 * регулярной чистки строки за пределами окна копились бы бессрочно.
 */
@HiltWorker
class EpgCleanupWorker @AssistedInject constructor(
    @Assisted ctx: Context,
    @Assisted params: WorkerParameters,
    sessionGraph: SessionGraph
) : CoroutineWorker(ctx, params) {
    private val sessionGraphRef = sessionGraph
    private val epgProgramRepository = sessionGraph.epgProgramRepository

    override suspend fun doWork(): Result = try {
        epgProgramRepository.cleanupOutsideWindow()
        // Тела плейлистов по ссылке — в сжатом виде; прежние несжатые сжимаем, файлы-сироты убираем.
        runCatching { sessionGraphRef.playlistSourceRepository.compressLegacyBodies() }.getOrNull()
            ?.takeIf { it > 0 }?.let { com.platinum.ott.core.AppLog.i("База", "Плейлисты сжаты: освобождено ${it / 1048576} МБ") }
        // Файл базы сам не уменьшается: после чистки сжимаем его, если в нём много пустых страниц, и пишем размеры в журнал.
        runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.platinum.ott.data.local.ZenithDatabase.getInstance(applicationContext).compactIfWasteful(applicationContext)
            }?.let { com.platinum.ott.core.AppLog.i("База", it) }
        }
        // Плановый замер размера (раз в 6 ч, даже если приложение не запускали): ловит рост, который происходит без нас —
        // например, перекомпиляцию кода системой после перезагрузки. Заодно убирает лишнее в cache/.
        runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.platinum.ott.core.StorageMonitor.trim(applicationContext)?.let { com.platinum.ott.core.AppLog.i("Размер", it) }
                com.platinum.ott.core.StorageMonitor.record(applicationContext, "по расписанию")
            }
        }
        Result.success()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e // отмена задачи — не сбой, в журнал не пишем
    } catch (e: Exception) {
        com.platinum.ott.core.AppLog.e("Фон", "Очистка EPG: сбой, повтор позже", e)
        Result.retry()
    }

    companion object {
        /** Разовый запуск очистки сейчас (после обновления приложения). */
        fun runOnce(context: Context) {
            val request = androidx.work.OneTimeWorkRequestBuilder<EpgCleanupWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork("epg_cleanup_once", androidx.work.ExistingWorkPolicy.KEEP, request)
        }

        fun enqueue(context: Context) {
            val request = PeriodicWorkRequestBuilder<EpgCleanupWorker>(6, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("epg_cleanup", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
