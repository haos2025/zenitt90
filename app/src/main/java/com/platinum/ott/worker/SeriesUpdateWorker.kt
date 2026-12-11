package com.platinum.ott.worker

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.work.HiltWorker
import androidx.work.*
import com.platinum.ott.MainActivity
import com.platinum.ott.core.NotificationPreferences
import com.platinum.ott.core.SessionGraph
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

// Раньше doWork() читал tmdbRepository/seriesScheduleDao в локальные val
// и ничего с ними не делал (Result.success() сразу же) — по факту это
// была пустая функция. И enqueue() нигде не вызывался, так что даже
// пустая версия никогда не запускалась.
//
// WorkManager создаёт Worker'ы сам (не через обычный Hilt @AndroidEntryPoint,
// которого для Worker'ов не существует) — @HiltWorker + @AssistedInject
// это отдельный, специфичный для WorkManager способ получить DI: контекст и
// WorkerParameters передаются "на месте" (@Assisted, их знает только сам
// WorkManager в момент создания), остальные зависимости — уже обычным Hilt-
// графом. Чтобы это заработало, HiltWorkerFactory должен быть подключён в
// ZenithApplication (см. ZenithApplication.kt/Configuration.Provider) и
// дефолтный автоинициализатор WorkManager отключён в AndroidManifest.xml —
// без этого WorkManager создавал бы Worker пустым конструктором и падал бы
// с NoSuchMethodException.
@HiltWorker
class SeriesUpdateWorker @AssistedInject constructor(
    @Assisted private val ctx: Context,
    @Assisted params: WorkerParameters,
    private val notificationPreferences: NotificationPreferences,
    sessionGraph: SessionGraph
) : CoroutineWorker(ctx, params) {
    private val tracker = sessionGraph.seriesTrackerUseCase
    private val favoritesUseCase = sessionGraph.favoritesUseCase

    override suspend fun doWork(): Result {
        if (!notificationPreferences.isNewEpisodesEnabled()) return Result.success()
        return try {
            // "Новые серии" отслеживает избранные сериалы (contentType == "SERIES"),
            // не весь каталог целиком — как и подписки на сериалы в других
            // подобных приложениях.
            val seriesFavorites = favoritesUseCase.getByType("SERIES").first()
            for (fav in seriesFavorites) {
                val updated = tracker.updateSchedule(fav.contentId, fav.title) ?: continue
                val now = System.currentTimeMillis()
                // Уведомляем только если серия вышла недавно (в пределах суток
                // с последнего опроса раз в 12 часов) — а не о любой дате в
                // будущем, которую видим впервые.
                if (updated.nextEpisodeDate in (now - TimeUnit.HOURS.toMillis(24))..now) {
                    notifyNewEpisode(fav.title, updated.seasonNum, updated.episodeNum, fav.contentId)
                }
            }
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { com.platinum.ott.core.AppLog.e("Фон", "Проверка новых серий: сбой, повтор позже", e); Result.retry() }
    }

    private fun notifyNewEpisode(seriesTitle: String, season: Int, episode: Int, contentId: String) {
        if (ActivityCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        // Раньше диплинка на конкретный сериал не существовало — экрана
        // "по сериалам" не было вообще, открывать было физически некуда.
        // contentId избранного сериала — это ровно тот seriesId, который
        // понимает SeriesEpisodesScreen (см. PlaylistRepository.getSeriesList()).
        val intent = Intent(ctx, MainActivity::class.java).apply {
            data = android.net.Uri.parse("zenith://series?id=$contentId")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(ctx, contentId.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(seriesTitle)
            .setContentText("Новая серия: сезон $season, серия $episode")
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(ctx).notify(contentId.hashCode(), notification)
    }

    companion object {
        const val CHANNEL_ID = "series_updates"
        fun enqueue(context: Context) {
            val request = PeriodicWorkRequestBuilder<SeriesUpdateWorker>(12, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("series_update", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
