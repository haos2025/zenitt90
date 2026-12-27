package com.platinum.ott.data.repository

import com.platinum.ott.data.local.dao.ChannelDao
import com.platinum.ott.data.local.dao.ChannelStreamDao
import com.platinum.ott.data.local.entity.ChannelStreamEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import com.platinum.ott.core.proxy.withGeoFallback

// Базовый интервал повторной проверки для "unknown"/"alive" стрима — не
// имеет смысла проверять чаще, живой эфир не меняет статус каждую минуту.
private val BASE_RECHECK_INTERVAL_MS = TimeUnit.MINUTES.toMillis(15)
// Потолок бэкоффа для стрима, который уже много раз подряд не ответил —
// не проверяем чаще раза в сутки, сколько бы неудач подряд ни накопилось.
private val MAX_RECHECK_INTERVAL_MS = TimeUnit.HOURS.toMillis(24)
// Health-check должен быть быстрым по своей природе (это не факт
// воспроизведения, только проверка доступности) — отдельный клиент с
// коротким таймаутом, независимый от пользовательской настройки таймаута
// API (networkPreferences), которая рассчитана на реальные запросы каталога.
private const val CHECK_TIMEOUT_SECONDS = 6L
// Не проверяем больше нескольких стримов параллельно одновременно — на
// слабом TV-чипе/плохом Wi-Fi десятки одновременных соединений на разные
// хосты создают собственную нагрузку, которая мешает точно тому
// воспроизведению, ради которого весь health-check и затевался.
private const val MAX_CONCURRENT_CHECKS = 4

/** Массовый отказ одного хоста: «нет такого потока» на столько потоков и на столько процентов своих за один проход. */
private const val MASS_DEAD_MIN = 20
private const val MASS_DEAD_PERCENT = 80

/**
 * PROMPT_IPTV_FOUNDATION.md, подзадача "health-check" — тот же принцип
 * backoff/изоляции, что и на бэкенде (plugins/health.py, call_with_isolation),
 * продублированный на Kotlin-стороне (решение сессии: offline-first, без
 * переноса личных M3U/Xtream-данных пользователя на бэкенд).
 *
 * Намеренно НЕ проверяет каждый ChannelStream каждого канала подряд —
 * только у ПОДПИСАННЫХ каналов (isSubscribed = true): непросмотренные
 * кандидаты на подписку/слияние не нужны для воспроизведения прямо сейчас,
 * тратить на них сетевые запросы и время устройства смысла нет.
 */
class ChannelHealthChecker(
    private val channelDao: ChannelDao,
    private val channelStreamDao: ChannelStreamDao,
    private val hiddenStore: HiddenChannelsStore,
    // Тот же маршрут, что у плеера: если включены прокси для каналов, закрытых по гео, проверка идёт через них и
    // не помечает «мёртвым» канал, который через прокси играет. Без пула (null) — только напрямую, как раньше.
    private val proxyPool: com.platinum.ott.core.proxy.ProxyPool? = null
) {
    /** Автоскрытие нерусских; задаётся в SessionGraph. */
    @Volatile var policy: ChannelPolicy? = null

    // retryOnConnectionFailure(true) — тот же аргумент, что уже применён
    // для mediaHttpClient в PlayerViewModel.kt (архивная нестабильность
    // некоторых IPTV-хостов, не только archive.org).
    private val client: OkHttpClient by lazy {
        val builder = OkHttpClient.Builder()
            .connectTimeout(CHECK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(CHECK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
        if (proxyPool != null) builder.withGeoFallback(proxyPool) else builder.build()
    }

    private enum class Probe {
        /** Ответил 200/206. */ ALIVE,
        /** Явный отказ «нет такого потока» (404/410 и т.п.). */ DEAD,
        /** Таймаут, обрыв, 5xx, 429 — может быть секундный сбой сети или раздатчика. */ SOFT_FAIL,
        /** 401/403/451 — чаще всего гео-блок или защита от неизвестного клиента; доказательством «мёртвый» не служит. */ BLOCKED
    }

    /**
     * Проверяет стримы всех подписанных каналов, уважая бэкофф (см.
     * isDue() ниже) — вызывается и из ChannelHealthCheckWorker (по
     * расписанию), и напрямую из UI ("Проверить сейчас", следующий
     * коммит ChannelsViewModel).
     */
    suspend fun checkSubscribedChannels(background: Boolean = false): Unit = withContext(Dispatchers.IO) {
        // Фоновая проверка не занимает подключения, пока пользователь смотрит канал с одним источником (см. PlaybackGate).
        if (background && com.platinum.ott.core.PlaybackGate.shouldPauseBackgroundProbes()) return@withContext
        // Автоскрытые нерусские каналы не проверяем — их всё равно никто не видит.
        val subscribed = channelDao.getSubscribed().filter { hiddenStore.isVisible(it.id, it.category) && policy?.isAutoHidden(it.id, it.canonicalName, it.category) != true }
        // Ссылки выключенных источников не проверяем — они всё равно не используются.
        val disabled = channelStreamDao.disabledSourceIds().toHashSet()
        val due = subscribed
            .flatMap { channelStreamDao.getByChannelId(it.id) }
            .filter { it.sourceId !in disabled && isDue(it) }

        // Чанками по MAX_CONCURRENT_CHECKS, не все сразу через
        // awaitAll(due.map{...}) — тот же аргумент, что и в комментарии
        // у константы выше: ограничиваем реальный параллелизм, а не
        // просто запускаем и забываем.
        // В журнал — ОДНА итоговая строка за проход, а не строка на каждый поток: раньше сотни строк «Проверка:» заполняли
        // весь журнал (1000 записей) и вытесняли ошибки и размеры. Подробная строка остаётся только для разовой проверки
        // одного канала ([checkChannel]).
        val started = System.currentTimeMillis()
        val counts = HashMap<Probe, Int>()
        val failedByHost = HashMap<String, Int>()
        val deadByHost = HashMap<String, Int>()
        val totalByHost = HashMap<String, Int>()
        // Сначала опрашиваем все потоки и только потом записываем статусы: нужно увидеть картину по хостам целиком,
        // чтобы массовый отказ одного сервера не превратился в десятки «мёртвых» каналов.
        val results = ArrayList<Pair<ChannelStreamEntity, Probe>>(due.size)
        due.chunked(MAX_CONCURRENT_CHECKS).forEach { chunk ->
            chunk.map { stream -> async { stream to probe(stream) } }.awaitAll().forEach { (stream, probe) ->
                results.add(stream to probe)
                counts[probe] = (counts[probe] ?: 0) + 1
                val host = hostOf(stream.streamUrl)
                totalByHost[host] = (totalByHost[host] ?: 0) + 1
                if (probe == Probe.DEAD || probe == Probe.SOFT_FAIL) failedByHost[host] = (failedByHost[host] ?: 0) + 1
                if (probe == Probe.DEAD) deadByHost[host] = (deadByHost[host] ?: 0) + 1
            }
        }
        // Хост, который за один проход ответил «нет такого потока» на 20+ потоков и на 80%+ своих, — это сбой сервера,
        // а не десятки умерших каналов: такие потоки получают «неизвестно» и перепроверяются по обычному расписанию.
        val massDeadHosts = deadByHost.filter { (host, dead) ->
            val total = totalByHost[host] ?: return@filter false
            dead >= MASS_DEAD_MIN && dead * 100 / total >= MASS_DEAD_PERCENT
        }.keys
        results.forEach { (stream, result) ->
            applyResult(stream, result, verbose = false, massFailure = result == Probe.DEAD && hostOf(stream.streamUrl) in massDeadHosts)
        }
        if (due.isEmpty()) return@withContext
        val seconds = (System.currentTimeMillis() - started) / 1000
        val worstHosts = failedByHost.entries.sortedByDescending { it.value }.take(4)
            .joinToString(", ") { "${it.key} ${it.value} из ${totalByHost[it.key] ?: it.value}" }
        com.platinum.ott.core.AppLog.i(
            "Каналы",
            "Проверка потоков: проверено ${due.size} за $seconds с — живых ${counts[Probe.ALIVE] ?: 0}, мёртвых (нет такого потока) ${counts[Probe.DEAD] ?: 0}, " +
                "не ответили ${counts[Probe.SOFT_FAIL] ?: 0}, закрыты/гео ${counts[Probe.BLOCKED] ?: 0}" +
                if (worstHosts.isNotEmpty()) "; больше всего отказов у: $worstHosts" else ""
        )
        // Массовый отказ одного хоста — отдельным предупреждением (статусы этих потоков выше не менялись на «мёртвый»).
        for (host in massDeadHosts) {
            val dead = deadByHost[host] ?: continue
            val total = totalByHost[host] ?: continue
            com.platinum.ott.core.AppLog.w("Каналы", "Хост $host ответил «нет такого потока» на $dead из $total потоков за один проход — похоже на сбой сервера: эти потоки не помечены мёртвыми, перепроверка по расписанию")
        }
    }

    /** Разовая проверка одного канала — открыть его настройки/попытаться воспроизвести уже достаточный сигнал "проверь сейчас". */
    suspend fun checkChannel(channelId: String): Unit = withContext(Dispatchers.IO) {
        channelStreamDao.getByChannelId(channelId).map { stream -> async { checkOne(stream, verbose = true) } }.awaitAll()
        Unit
    }

    private fun hostOf(url: String): String =
        runCatching { java.net.URI(url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: "?"

    private suspend fun checkOne(stream: ChannelStreamEntity, verbose: Boolean): Probe {
        val result = probe(stream)
        applyResult(stream, result, verbose, massFailure = false)
        return result
    }

    /** Записывает результат проверки. [massFailure] — «мёртвый» от хоста с массовым отказом: статус «неизвестно», счётчик неудач не растёт. */
    private suspend fun applyResult(stream: ChannelStreamEntity, result: Probe, verbose: Boolean, massFailure: Boolean) {
        val (status, failures) = when (result) {
            Probe.ALIVE -> "alive" to 0
            Probe.DEAD -> if (massFailure) "unknown" to stream.consecutiveFailures else "dead" to stream.consecutiveFailures + 1
            // Одиночный таймаут (слабый Wi-Fi, секундная перегрузка раздатчика) не должен ставить «мёртвый» и перебивать
            // ручной priority: «dead» — только со второй неудачи подряд.
            Probe.SOFT_FAIL -> {
                val n = stream.consecutiveFailures + 1
                (if (n >= 2) "dead" else "unknown") to n
            }
            // Гео/доступ: статус неизвестен, а не «мёртвый»; проверять чаще раза в час незачем.
            Probe.BLOCKED -> "unknown" to stream.consecutiveFailures.coerceAtLeast(2)
        }
        if (verbose && result != Probe.ALIVE) {
            com.platinum.ott.core.AppLog.i("Каналы", "Проверка: ${stream.rawTitle ?: stream.channelId} → $status (${result.name.lowercase()}) | ${com.platinum.ott.core.AppLog.maskUrl(stream.streamUrl)}")
        }
        channelStreamDao.updateCheckResult(
            id = stream.id,
            timestamp = System.currentTimeMillis(),
            status = status,
            consecutiveFailures = failures
        )
    }

    /**
     * "Живой" — это HTTP 200/206 на попытку начать читать поток, не
     * успешная докачка целиком (это бы качало сами каналы вхолостую).
     * Range с самого первого байта: большинство IPTV-раздатчиков (Xtream/
     * nginx-rtmp/обычный nginx для .ts-сегментов) поддерживают Range и
     * отвечают 206 без отдачи всего файла; если Range не поддержан —
     * обычный 200 тоже считается успехом (см. isSuccessful ниже, не
     * привязано к конкретному коду). HEAD не используется — часть
     * реальных IPTV-раздатчиков на него не отвечает вовсе (405/таймаут),
     * хотя GET у них рабочий.
     */
    private fun probe(stream: ChannelStreamEntity): Probe {
        return try {
            val builder = Request.Builder().url(stream.streamUrl).header("Range", "bytes=0-1")
            builder.header("User-Agent", stream.userAgent ?: com.platinum.ott.core.PlaybackPrefs.userAgent)
            stream.referrer?.let { builder.header("Referer", it) }
            client.newCall(builder.build()).execute().use {
                when {
                    it.isSuccessful -> Probe.ALIVE
                    it.code == 401 || it.code == 403 || it.code == 451 -> Probe.BLOCKED
                    it.code == 404 || it.code == 410 -> Probe.DEAD
                    else -> Probe.SOFT_FAIL
                }
            }
        } catch (_: Exception) {
            Probe.SOFT_FAIL
        }
    }

    /**
     * Экспоненциальный бэкофф от consecutiveFailures, тот же принцип
     * "изоляции", что и на бэкенде — стрим, который уже много раз подряд
     * не ответил, проверяется всё реже, не наравне со свежим/живым.
     * Ни разу не проверенный (lastCheckedAt == null) — всегда due сразу.
     */
    private fun isDue(stream: ChannelStreamEntity): Boolean {
        val lastChecked = stream.lastCheckedAt ?: return true
        val interval = (BASE_RECHECK_INTERVAL_MS * (1L shl stream.consecutiveFailures.coerceAtMost(10)))
            .coerceAtMost(MAX_RECHECK_INTERVAL_MS)
        return System.currentTimeMillis() - lastChecked >= interval
    }
}
