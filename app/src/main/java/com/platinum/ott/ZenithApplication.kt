package com.platinum.ott

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.decode.SvgDecoder
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.platinum.ott.worker.SeriesUpdateWorker
import com.platinum.ott.worker.ChannelHealthCheckWorker
import com.platinum.ott.worker.EpgCleanupWorker
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@HiltAndroidApp
class ZenithApplication : Application(), ImageLoaderFactory, Configuration.Provider {
    // Field injection, не конструктор — как и все @Inject lateinit var в
    // Application/Activity, заполняется Hilt-ом ДО выполнения тела onCreate()
    // ниже, за счёт сгенерированного базового класса (см. официальную
    // документацию Hilt "Use Hilt with other Jetpack libraries").
    @Inject lateinit var hiltWorkerFactory: HiltWorkerFactory
    // Для автосинхронизации («Мои устройства»): подписка на изменения избранного/истории.
    @Inject lateinit var database: com.platinum.ott.data.local.ZenithDatabase
    @Inject lateinit var authPreferences: com.platinum.ott.core.AuthPreferences

    // Дефолтный автоинициализатор WorkManager отключён в AndroidManifest.xml
    // (androidx.startup.InitializationProvider, tools:node="remove" на
    // androidx.work.WorkManagerInitializer) — без этого WorkManager успел бы
    // проинициализироваться со штатной WorkerFactory (без DI) раньше, чем
    // сработает on-demand-инициализация через Configuration.Provider ниже, и
    // SeriesUpdateWorker остался бы без внедрённых зависимостей.
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(hiltWorkerFactory).build()

    override fun onCreate() {
        super.onCreate()
        // SessionGraph (замена ServiceLocator) — Hilt-синглтон, создаётся
        // лениво сам при первом инжекте (первый экран, который его
        // запросит — обычно HomeViewModel, т.к. Home стартовый экран), явный
        // init()-вызов здесь больше не нужен.
        com.platinum.ott.core.AppLog.init(this)
        // Режим анимаций (выкл / лёгкие / обычные) — до первого кадра.
        com.platinum.ott.ui.theme.MotionSettings.mode = com.platinum.ott.core.InterfacePreferences(this).animationMode
        // Сторож главного потока: при зависании дольше 3 с пишет в журнал, какой код его держит.
        com.platinum.ott.core.MainThreadWatchdog.start()
        com.platinum.ott.core.PlaybackPrefs.init(this)
        com.platinum.ott.data.repository.EpgWindow.load(this)
        setupCrashHandler()
        reportLastCrash()
        // Замер размера при уходе приложения в фон (после последней остановки экрана): так видно, что выросло за сеанс.
        registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            private var started = 0
            override fun onActivityStarted(activity: android.app.Activity) { started++ }
            override fun onActivityStopped(activity: android.app.Activity) {
                started--
                if (started <= 0 && !activity.isChangingConfigurations) {
                    CoroutineScope(Dispatchers.IO).launch {
                        com.platinum.ott.core.StorageMonitor.record(this@ZenithApplication, "фон")
                    }
                }
            }
            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {}
            override fun onActivityResumed(activity: android.app.Activity) {}
            override fun onActivityPaused(activity: android.app.Activity) {}
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: android.app.Activity) {}
        })
        // Раньше ни канал уведомлений не создавался, ни воркер не ставился
        // в очередь — SeriesUpdateWorker.enqueue() существовал, но был
        // мёртвым кодом, вызывавшимся из НИГДЕ.
        createNotificationChannel()
        // PROMPT_HOME_LOADING_FIX.md, п.2 — CHANNEL_NEW_CONTENT (уведомления
        // о новом контенте от плагинов, PluginApi.showNewContent()) нигде не
        // регистрировался, поэтому такие уведомления молча не показывались.
        com.platinum.ott.worker.NotificationHelper.createChannels(this)
        // Фоновые задачи (воркеры, автосинхронизация) не нужны в первые секунды: на слабой приставке они
        // конкурируют за процессор и диск с самым важным — первым экраном и стартом канала. Ставим их в очередь
        // через 25 секунд после запуска процесса, вне главного потока.
        CoroutineScope(Dispatchers.IO).launch {
            kotlinx.coroutines.delay(DEFERRED_START_MS)
            SeriesUpdateWorker.enqueue(this@ZenithApplication)
            ChannelHealthCheckWorker.enqueue(this@ZenithApplication)
            EpgCleanupWorker.enqueue(this@ZenithApplication)
            // Один раз после обновления: сразу применить сокращение хранилища (прошлая программа по каналам, сжатие плейлистов, база).
            getSharedPreferences("storage_trim", MODE_PRIVATE).let { p ->
                if (!p.getBoolean("v1_done", false)) {
                    EpgCleanupWorker.runOnce(this@ZenithApplication)
                    p.edit().putBoolean("v1_done", true).apply()
                } else if (!p.getBoolean("v2_epg_window", false)) {
                    // Окно EPG стало настраиваемым (по умолчанию 24 ч вперёд, 2 ч назад): лишнее стираем один раз.
                    EpgCleanupWorker.runOnce(this@ZenithApplication)
                }
                p.edit().putBoolean("v2_epg_window", true).apply()
            }
            // Размеры базы и папок — одной пачкой в журнал («Настройки → Журнал ошибок», тег «База»): видно, что именно растёт.
            runCatching {
                com.platinum.ott.data.local.ZenithDatabase.getInstance(this@ZenithApplication)
                    .diagnosticReport(this@ZenithApplication).forEach { com.platinum.ott.core.AppLog.i("База", it) }
            }
            // Убираем то, что приложение само оставило и что не нужно (брошенные временные файлы, разросшийся cache/, большой WAL),
            // и делаем замер размера: история замеров лежит отдельно от журнала и попадает в шапку выгруженного файла.
            runCatching { com.platinum.ott.core.StorageMonitor.trim(this@ZenithApplication)?.let { com.platinum.ott.core.AppLog.i("Размер", it) } }
            com.platinum.ott.core.StorageMonitor.record(this@ZenithApplication, "запуск", force = true)
            com.platinum.ott.worker.EpgRefreshWorker.enqueue(this@ZenithApplication)
            // Автосинхронизация через сервер (работает, только если устройство уже зарегистрировано
            // и она не выключена — см. AutoSyncWorker). Подписку на таблицы делаем вне главного потока.
            com.platinum.ott.sync.AutoSync.enqueuePeriodic(this@ZenithApplication)
            com.platinum.ott.sync.AutoSync.requestSoon(this@ZenithApplication, 20)
            com.platinum.ott.sync.AutoSync.observeChanges(this@ZenithApplication, database, authPreferences)
        }
        // Прогрев прокси для закрытых по гео каналов: если функция включена, список ищется заранее,
        // и первый такой канал не ждёт поиска. Не мешает запуску: через несколько секунд и вне главного потока.
        CoroutineScope(Dispatchers.IO).launch {
            kotlinx.coroutines.delay(4_000)
            com.platinum.ott.core.proxy.ProxyPool.get(this@ZenithApplication).ensureFresh()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(SeriesUpdateWorker.CHANNEL_ID, "Новые серии", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Уведомления о выходе новых серий избранных сериалов"
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    // Единая точка настройки загрузки постеров на всё приложение (TV и телефон).
    // Без своего ImageLoader Coil использует дефолтные лимиты кэша, которые на
    // TV-экранах с сеткой из десятков карточек одновременно на экране приводят
    // к частым перезагрузкам одних и тех же постеров с сервера при скролле туда-обратно.
    //
    // Логотипы каналов: многие хостинги отдают 403 клиенту с UA «okhttp/…», поэтому запросы идут с
    // браузерным User-Agent; поддержаны SVG (coil-svg); кэш-заголовки сервера игнорируются
    // (часть хостингов шлёт no-cache, и логотипы перекачивались при каждом показе).
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    chain.proceed(
                        chain.request().newBuilder()
                            .header("User-Agent", "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36")
                            .header("Accept", "image/*,*/*;q=0.8")
                            .build()
                    )
                }
                .build()
        }
        .components { add(SvgDecoder.Factory()) }
        .respectCacheHeaders(false)
        .crossfade(true)
        // Слабые приставки (мало ОЗУ): постеры в RGB_565 — вдвое меньше памяти на картинку, на тёмном фоне разницы не видно.
        .allowRgb565((getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)
            ?.let { it.isLowRamDevice || it.memoryClass <= 192 } ?: false)
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizePercent(0.15) // до 15% доступной памяти приложения под декодированные постеры (на стике с 2 ГБ 25% — много)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("poster_cache"))
                .maxSizeBytes(64L * 1024 * 1024) // 64 МБ на диске (было 250): самые нужные постеры остаются, лишнее вытесняется
                .build()
        }
        .build()
    private fun setupCrashHandler() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val logDir = File(filesDir, "crash_logs"); logDir.mkdirs()
                val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val sw = StringWriter(); throwable.printStackTrace(PrintWriter(sw))
                val ctxHeader = com.platinum.ott.core.CrashContext.header(this)
                val tail = runCatching { com.platinum.ott.core.AppLog.asText(com.platinum.ott.core.AppLog.read(12)) }.getOrDefault("")
                File(logDir, "crash_$ts.txt").writeText("$ctxHeader\nThread: ${thread.name}\n---\n$sw\n--- Последние записи журнала ---\n$tail")
                com.platinum.ott.core.AppLog.crash("АВАРИЯ", ctxHeader + "Поток ${thread.name}: ${throwable.javaClass.simpleName}: ${throwable.message}", throwable)
                pruneOldCrashLogs(logDir)
            } catch (_: Exception) {}
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }

    // Краш-логи лежат во внутренней памяти (filesDir/crash_logs) — без компьютера их не достать.
    // При запуске записываем самый свежий ещё не показанный отчёт в журнал приложения (в буфер обмена не копируем). Java-обработчик не видит native-падения и убийства по памяти — для них
    // берём причину последнего завершения процесса (Android 11+).
    // Номера причин ApplicationExitInfo: 2 SIGNALED, 3 LOW_MEMORY, 4 CRASH, 5 CRASH_NATIVE,
    // 6 ANR, 7 INITIALIZATION_FAILURE.
    private fun reportLastCrash() {
        try {
            val prefs = getSharedPreferences("crash_report", MODE_PRIVATE)
            val lastReported = prefs.getLong("last_reported", 0L)
            var newest = lastReported
            val sb = StringBuilder()
            // Обычное завершение фонового процесса системой (сигнал 9 у приложения в кэше/фоне — так Android освобождает
            // память) — не авария: пишем в журнал как справку, а не как предупреждение.
            var hasProblem = false
            val latest = File(filesDir, "crash_logs").listFiles()?.maxByOrNull { it.lastModified() }
            if (latest != null && latest.lastModified() > lastReported) {
                hasProblem = true
                val crashText = latest.readText()
                sb.append("JAVA CRASH ").append(latest.name).append('\n')
                    .append(crashText.take(3500)).append('\n')
                // Окно при запуске: на ТВ журнал лежит в настройках, а настройки могли быть причиной аварии.
                com.platinum.ott.core.CrashContext.pendingReport = com.platinum.ott.core.CrashContext.summarize(crashText)
                newest = maxOf(newest, latest.lastModified())
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val am = getSystemService(android.app.ActivityManager::class.java)
                for (info in am.getHistoricalProcessExitReasons(packageName, 0, 3)) {
                    if (info.timestamp > lastReported && info.reason in intArrayOf(2, 3, 4, 5, 6, 7)) {
                        sb.append("EXIT reason=").append(info.reason).append(" status=").append(info.status)
                            .append(" desc=").append(info.description).append(" at=").append(Date(info.timestamp))
                            .append(" importance=").append(info.importance).append('(').append(
                                when {
                                    info.importance <= 100 -> "на экране"
                                    info.importance <= 125 -> "foreground-сервис"
                                    info.importance <= 200 -> "виден"
                                    info.importance <= 230 -> "заметен (например, окно системы поверх приложения)"
                                    info.importance <= 300 -> "сервис"
                                    info.importance < 1000 -> "фон/кэш"
                                    else -> "уже не запущен"
                                }
                            ).append(')')
                            .append(" pss_mb=").append(info.pss / 1024).append(" rss_mb=").append(info.rss / 1024)
                            .append('\n')
                        newest = maxOf(newest, info.timestamp)
                        val routine = (info.reason == 2 || info.reason == 3) && info.importance >= 400
                        if (!routine) hasProblem = true
                        val exitText = "Прошлый запуск завершён: reason=${info.reason} (${exitReasonName(info.reason)}), ${info.description ?: "без описания"}, rss=${info.rss / 1024} МБ" +
                            if (routine) " — штатно: система освободила память, пока приложение было в фоне" else ""
                        if (routine) com.platinum.ott.core.AppLog.i("Система", exitText)
                        else com.platinum.ott.core.AppLog.w("Система", exitText)
                        // ANR: система сохраняет стеки потоков в момент зависания — достаём стек главного потока.
                        if (info.reason == 6) anrMainStack(info)?.let {
                            com.platinum.ott.core.AppLog.w("Система", "ANR: что делал главный поток в момент зависания:\n$it")
                        }
                    }
                }
                // Та же причина уходит в логи Render с первым запросом следующей сессии (поле ex),
                // чтобы не копировать отчёт вручную. Отдельная отметка, чтобы не слать дважды.
                val lastSent = prefs.getLong("last_sent", 0L)
                am.getHistoricalProcessExitReasons(packageName, 0, 3)
                    .firstOrNull { it.timestamp > lastSent && it.reason in intArrayOf(2, 3, 4, 5, 6, 7) }
                    ?.let { info ->
                        com.platinum.ott.core.DiagnosticsHub.pendingExit =
                            "${info.reason}_i${info.importance}_r${info.rss / 1024}_a${(System.currentTimeMillis() - info.timestamp) / 60000}"
                        prefs.edit().putLong("last_sent", info.timestamp).apply()
                    }
            }
            if (sb.isEmpty()) return
            prefs.edit().putLong("last_reported", newest).apply()
            // Буфер обмена не трогаем (на ТВ он не нужен и мешал): отчёт остаётся в журнале приложения
            // («Настройки → Журнал ошибок»), а при желании его можно скопировать там кнопкой вручную.
            val report = "Отчёт о прошлом завершении:\n" + sb.toString().trim().take(3500)
            if (hasProblem) com.platinum.ott.core.AppLog.w("Система", "Отчёт о прошлой аварии:\n" + sb.toString().trim().take(3500))
            else com.platinum.ott.core.AppLog.i("Система", report)
        } catch (_: Exception) {}
    }

    // Раньше файлов в crash_logs/ писалось сколько угодно, ничего никогда
    // не удалялось — на устройстве, которое годами крашится время от
    // времени (например, слабый TV-чип), папка растёт неограниченно.
    // Держим только последние MAX_CRASH_LOGS, старые удаляются сразу после
    // записи нового — не нужен отдельный шаг при старте приложения, момент
    // краша и так уже "фоновый" код.
    private fun pruneOldCrashLogs(logDir: File) {
        val files = logDir.listFiles() ?: return
        if (files.size <= MAX_CRASH_LOGS) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_CRASH_LOGS)
            .forEach { it.delete() }
    }

    /** Стек главного потока из трассы ANR (Android 11+): строки от «"main"» до пустой строки, не больше 45. */
    @android.annotation.TargetApi(Build.VERSION_CODES.R)
    private fun anrMainStack(info: android.app.ApplicationExitInfo): String? = try {
        info.traceInputStream?.bufferedReader()?.use { r ->
            val out = ArrayList<String>()
            var inMain = false
            for (line in r.lineSequence()) {
                if (!inMain) {
                    if (line.startsWith("\"main\"")) { inMain = true; out += line.trim() }
                } else {
                    if (line.isBlank()) break
                    out += line.trim()
                    if (out.size >= 45) break
                }
            }
            if (out.isEmpty()) null else out.joinToString("\n")
        }
    } catch (_: Throwable) { null }

    private fun exitReasonName(reason: Int) = when (reason) {
        2 -> "сигнал"; 3 -> "нехватка памяти"; 4 -> "сбой Java"; 5 -> "сбой native"; 6 -> "не отвечал (ANR)"; 7 -> "ошибка запуска"; else -> "прочее"
    }

    companion object {
        private const val DEFERRED_START_MS = 25_000L
        private const val MAX_CRASH_LOGS = 20
    }
}
