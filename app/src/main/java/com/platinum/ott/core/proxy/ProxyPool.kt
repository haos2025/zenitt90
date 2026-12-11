package com.platinum.ott.core.proxy

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Пул прокси для каналов, закрытых по гео. Два режима:
 *  - СВОЙ прокси ([setOwnProxy]): вы указываете адрес своего сервера, и только он и используется. Ему доверяют: через
 *    него идут и обычный http, и потоки с логином. Публичные списки не скачиваются.
 *  - ПУБЛИЧНЫЕ российские прокси: проверенные рабочие хранятся в списке, текущий липкий (см. [ProxyRoster]),
 *    упавшие и слишком медленные снимаются, пул сам пополняется. Пока пользователь не принял предупреждение
 *    ([acceptRisk]), включить его нельзя.
 *
 * Состояние переживает перезапуск приложения. Получение: `ProxyPool.get(context)`. По умолчанию выключен.
 */
class ProxyPool private constructor(
    context: Context,
    plainClient: OkHttpClient,
) {
    data class State(
        val enabled: Boolean = false,
        val working: List<ProxyNode> = emptyList(),
        val refreshing: Boolean = false,
        val status: String = "",
        val updatedAt: Long = 0L,
        /** Собственный прокси, пароль скрыт; пусто, если не задан. */
        val ownLabel: String = "",
        val ownStatus: String = "",
        val riskAccepted: Boolean = false,
    ) {
        val hasOwn: Boolean get() = ownLabel.isNotEmpty()

        /** Одна строка для экрана настроек. */
        val summary: String
            get() = when {
                hasOwn -> "Свой прокси $ownLabel" + if (ownStatus.isBlank()) "" else ". $ownStatus"
                refreshing -> status.ifBlank { "Обновляю…" }
                working.isEmpty() -> status.ifBlank { "Список пуст, нажмите «Обновить»" }
                else -> "Рабочих прокси: ${working.size}. Нажмите, чтобы обновить"
            }
    }

    /** Общая память «какой хост закрыт по гео»: её делят плеер и субтитровый экстрактор. */
    val routes = GeoRouteMemory()

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshMutex = Mutex()
    private val roster = ProxyRoster()
    private val fetcher = PublicProxyFetcher(plainClient)
    private val validator = ProxyValidator(plainClient)
    private val activeCalls = ConcurrentHashMap<Call, String>()

    @Volatile private var refreshJob: Job? = null
    @Volatile private var lastAttemptAt = 0L
    @Volatile private var lastSuccessAt = 0L
    @Volatile private var lastStallAt = 0L
    @Volatile private var lastPersistAt = 0L

    @Volatile private var own: ProxyNode? = null
    @Volatile private var ownFailures = 0
    @Volatile private var ownDownUntil = 0L

    @Volatile var allowPlainHttp: Boolean = prefs.getBoolean(KEY_PLAIN_HTTP, true)
        private set

    private val _state: MutableStateFlow<State>
    val state: StateFlow<State>

    init {
        roster.replaceAll(loadNodes())
        own = prefs.getString(KEY_OWN, null)?.let { OwnProxyParser.parse(it).node }
        val accepted = prefs.getBoolean(KEY_RISK, false)
        // Включено без принятого предупреждения (старая сборка) и нет своего прокси: выключаем, пока не подтвердят.
        val startEnabled = prefs.getBoolean(KEY_ENABLED, false) && (accepted || own != null)
        _state = MutableStateFlow(
            State(
                enabled = startEnabled,
                working = roster.snapshot(),
                updatedAt = prefs.getLong(KEY_UPDATED, 0L),
                ownLabel = own?.toString().orEmpty(),
                riskAccepted = accepted,
            ),
        )
        state = _state.asStateFlow()
    }

    val enabled: Boolean get() = _state.value.enabled

    /** Свой прокси задан: ему доверяют, ограничения для http и учётных данных не действуют. */
    val trusted: Boolean get() = own != null

    /**
     * Включает или выключает функцию. Включить публичные прокси без принятого предупреждения нельзя (вернёт false):
     * экран обязан сначала показать его и вызвать [acceptRisk].
     */
    fun setEnabled(value: Boolean): Boolean {
        if (value && own == null && !_state.value.riskAccepted) return false
        prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        _state.update { it.copy(enabled = value) }
        if (value) ensureFresh()
        return true
    }

    /** Пользователь прочитал, что публичный прокси — чужой компьютер. */
    fun acceptRisk() {
        prefs.edit().putBoolean(KEY_RISK, true).apply()
        _state.update { it.copy(riskAccepted = true) }
    }

    /**
     * Разрешить ли гнать через ПУБЛИЧНЫЙ прокси обычные http:// потоки. Через https прокси видит только имя хоста, а
     * http (типичный IPTV) читается целиком и может быть подменён. Учётные данные Xtream через публичный прокси не
     * уходят никогда (см. [HostRules.hasCredentials]). На свой прокси настройка не действует.
     */
    fun setAllowPlainHttp(value: Boolean) {
        allowPlainHttp = value
        prefs.edit().putBoolean(KEY_PLAIN_HTTP, value).apply()
    }

    // ---- собственный прокси ----

    /**
     * Сохраняет собственный прокси (`адрес:порт`, `http://логин:пароль@адрес:порт`, `socks5://адрес:порт`).
     * Возвращает текст ошибки или null. Адрес проверяется в фоне, результат попадает в [State.ownStatus]; сохраняется
     * он в любом случае. Пароль лежит в закрытом хранилище приложения (SharedPreferences), не в коде и не в логах.
     */
    fun setOwnProxy(text: String): String? {
        val parsed = OwnProxyParser.parse(text)
        val node = parsed.node ?: return parsed.error
        own = node
        ownFailures = 0
        ownDownUntil = 0L
        prefs.edit().putString(KEY_OWN, text.trim()).putBoolean(KEY_ENABLED, true).apply()
        routes.clear()
        _state.update { it.copy(enabled = true, ownLabel = node.toString(), ownStatus = "Проверяю…") }
        scope.launch { testOwn(node) }
        return null
    }

    /** Убирает собственный прокси. Публичные остаются включёнными, только если пользователь принимал предупреждение. */
    fun clearOwnProxy() {
        own = null
        ownFailures = 0
        ownDownUntil = 0L
        routes.clear()
        prefs.edit().remove(KEY_OWN).apply()
        val keep = _state.value.riskAccepted && _state.value.enabled
        prefs.edit().putBoolean(KEY_ENABLED, keep).apply()
        _state.update { it.copy(enabled = keep, ownLabel = "", ownStatus = "") }
    }

    private suspend fun testOwn(node: ProxyNode) {
        val result = validator.testOwn(node)
        if (own?.key != node.key) return // за время проверки адрес сменили
        if (result.ok) {
            ownFailures = 0
            ownDownUntil = 0L
        }
        _state.update { it.copy(ownStatus = result.message) }
    }

    // ---- выбор и отчёты ----

    /** Текущий (липкий) прокси или null: пул пуст либо свой прокси недавно не отвечал. */
    fun current(): ProxyNode? {
        val o = own
        if (o != null) return if (System.currentTimeMillis() < ownDownUntil) null else o
        return roster.current()
    }

    /** Принудительно перейти к следующему публичному прокси. Свой прокси один, ему менять нечего. */
    fun rotate() {
        if (own == null) roster.rotate()
    }

    /** Запрос через прокси удался. */
    fun reportSuccess(node: ProxyNode) {
        lastSuccessAt = System.currentTimeMillis()
        if (node.own) {
            ownFailures = 0
            ownDownUntil = 0L
        } else {
            roster.success(node.key)
        }
    }

    /**
     * Сбой через прокси. У публичного [weight] 2 снимает его сразу (обрыв TLS, подмена). Свой прокси не удаляется: после
     * двух сбоев подряд или одного тяжёлого он на [OWN_COOLDOWN_MS] выпадает из работы, запросы идут напрямую.
     */
    fun reportFailure(node: ProxyNode, weight: Int = 1) {
        if (node.own) {
            ownFailures += weight
            if (ownFailures >= 2) {
                ownDownUntil = System.currentTimeMillis() + OWN_COOLDOWN_MS
                _state.update { it.copy(ownStatus = "Не отвечает, запросы идут напрямую") }
            }
            return
        }
        if (!roster.strike(node.key, weight)) return
        persist(_state.value.updatedAt)
        publish()
        if (roster.size < LOW_WATERMARK) ensureFresh(force = true)
    }

    /**
     * Скорость, измеренная по настоящему сегменту, пришедшему через [node]. Прокси со стабильно низкой скоростью
     * снимается, быстрые поднимаются в списке и выбираются первыми при следующем поиске текущего.
     */
    fun reportThroughput(node: ProxyNode, kbps: Int) {
        if (node.own) return
        if (roster.learnSpeed(node.key, kbps)) {
            reportFailure(node, 2)
        } else if (System.currentTimeMillis() - lastPersistAt > PERSIST_EVERY_MS) {
            persist(_state.value.updatedAt)
        }
    }

    /**
     * Картинка стоит дольше порога, а прокси сейчас в деле: текущий публичный прокси получает «удар» (два подряд
     * снимают его), выбирается следующий, а зависшие запросы через прежний отменяются, чтобы плеер повторил их уже
     * через новый. Вызывается из [StallWatchdog]. Не чаще раза в [STALL_COOLDOWN_MS].
     */
    fun reportStall() {
        if (own != null) return
        val now = System.currentTimeMillis()
        if (now - lastSuccessAt > STALL_PROXY_WINDOW_MS) return // через прокси сейчас ничего не идёт
        if (now - lastStallAt < STALL_COOLDOWN_MS) return
        val node = roster.current() ?: return
        lastStallAt = now
        if (!roster.strike(node.key, 1)) roster.rotate()
        cancelTracked(node.key)
        persist(_state.value.updatedAt)
        publish()
        if (roster.size < LOW_WATERMARK) ensureFresh(force = true)
    }

    /** Берёт на учёт запрос, идущий через [key]; пока он на учёте, [reportStall] может его отменить. */
    fun track(key: String, call: Call) {
        activeCalls[call] = key
    }

    fun untrack(call: Call) {
        activeCalls.remove(call)
    }

    private fun cancelTracked(key: String) {
        for ((call, k) in activeCalls) {
            if (k == key) {
                activeCalls.remove(call)
                call.cancel()
            }
        }
    }

    /** Есть ли у устройства сеть. Без сети сбои прокси не считаются, иначе пул опустеет на ровном месте. */
    fun isOnline(): Boolean {
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = cm.activeNetwork ?: return false
            cm.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ?: true
        } catch (_: Exception) {
            true
        }
    }

    /** Фоновое пополнение, если пул маленький или устарел. Ничего не делает при выключенной функции и со своим прокси. */
    fun ensureFresh(force: Boolean = false) {
        val s = _state.value
        if (!s.enabled || s.refreshing || own != null) return
        val stale = System.currentTimeMillis() - s.updatedAt > MAX_AGE_MS
        if (force || roster.size < LOW_WATERMARK || stale) startRefresh()
    }

    /**
     * Блокирующее ожидание первого рабочего прокси (вызывается из потока загрузки, не из UI). Возвращается, как только
     * найден ПЕРВЫЙ прокси (поиск остальных продолжается в фоне), или когда поиск закончился ни с чем, или по таймауту.
     * Со своим прокси не ждёт: он либо доступен, либо нет.
     */
    fun awaitUsable(timeoutMs: Long): ProxyNode? {
        if (own != null) return current()
        roster.current()?.let { return it }
        if (!enabled) return null
        startRefresh()
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        try {
            while (roster.current() == null && refreshJob?.isActive == true && System.nanoTime() < deadline) {
                Thread.sleep(100)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return roster.current()
    }

    /** Сбросить публичный пул, баны и память маршрутов (кнопка «Сбросить»). Свой прокси остаётся. */
    fun clear() {
        roster.clear()
        routes.clear()
        persist(0L)
        publish { it.copy(updatedAt = 0L, status = "") }
    }

    /** Скачать списки, проверить, пополнить пул (со своим прокси — перепроверить его). Возвращает число рабочих прокси. */
    suspend fun refresh(): Int {
        val mine = own
        if (mine != null) {
            _state.update { it.copy(ownStatus = "Проверяю…") }
            testOwn(mine)
            return 1
        }
        if (!refreshMutex.tryLock()) {
            refreshMutex.withLock { }
            return roster.size
        }
        try {
            publish { it.copy(refreshing = true, status = "Проверяю сохранённые прокси…") }
            recheckExisting()
            if (roster.size < TARGET_SIZE) searchNew()
            measureUnmeasured()
            val now = System.currentTimeMillis()
            persist(now)
            publish {
                it.copy(
                    updatedAt = now,
                    status = if (roster.size == 0) {
                        "Рабочих российских прокси не нашлось, попробуйте позже"
                    } else {
                        "Рабочих прокси: ${roster.size}"
                    },
                )
            }
            return roster.size
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            publish { it.copy(status = "Ошибка обновления: ${e.message}") }
            return roster.size
        } finally {
            publish { it.copy(refreshing = false) }
            refreshMutex.unlock()
        }
    }

    // ---- шаги обновления ----

    private suspend fun recheckExisting() {
        val existing = roster.snapshot()
        if (existing.isEmpty()) return
        // Прокси, через который прямо сейчас идёт видео, не перепроверяем: смена IP посреди просмотра ломает поток.
        val inUse = if (System.currentTimeMillis() - lastSuccessAt < IN_USE_WINDOW_MS) roster.current()?.key else null
        val toCheck = existing.filter { it.key != inUse }
        val alive = validator.recheck(toCheck).associateBy { it.key }
        for (node in toCheck) {
            val fresh = alive[node.key]
            if (fresh != null) {
                roster.update(fresh)
            } else {
                roster.remove(node.key)
                roster.ban(node.key, SHORT_BAN_MS)
            }
        }
        publish()
    }

    private suspend fun searchNew() {
        val ru = fetcher.fetch().filter { !roster.contains(it.key) && !roster.isBanned(it.key) }
        if (ru.isNotEmpty()) {
            publish { it.copy(status = "Ищу рабочие прокси…") }
            searchIn(ru, maxCandidates = 500, totalTimeoutMs = 40_000)
        }
        if (roster.size >= LOW_WATERMARK) return
        // Российских не хватило: общие мировые списки, российские в них отбирает проверка страны.
        publish { it.copy(status = "Ищу в общих списках…") }
        val world = fetcher.fetchFallback().filter { !roster.contains(it.key) && !roster.isBanned(it.key) }
        if (world.isNotEmpty()) searchIn(world, maxCandidates = 700, totalTimeoutMs = 30_000)
        if (ru.isEmpty() && world.isEmpty() && roster.size == 0) {
            publish { it.copy(status = "Не удалось загрузить списки прокси") }
        }
    }

    private suspend fun searchIn(candidates: List<ProxyNode>, maxCandidates: Int, totalTimeoutMs: Long) {
        val checked = AtomicInteger(0)
        val need = (TARGET_SIZE - roster.size).coerceAtLeast(1)
        validator.findWorking(
            candidates = candidates,
            wanted = need,
            maxCandidates = maxCandidates,
            parallelism = if (Runtime.getRuntime().availableProcessors() <= 4) 16 else 24,
            totalTimeoutMs = totalTimeoutMs,
            onChecked = { node, ok ->
                if (!ok) roster.ban(node.key, SHORT_BAN_MS)
                val n = checked.incrementAndGet()
                if (n % 10 == 0) publish { it.copy(status = "Проверено $n, рабочих: ${roster.size}") }
            },
            onFound = { node ->
                if (roster.add(node)) {
                    persist(_state.value.updatedAt)
                    publish()
                }
            },
        )
    }

    private suspend fun measureUnmeasured() {
        val todo = roster.snapshot().filter { it.kbps == 0 }.take(TARGET_SIZE)
        if (todo.isEmpty()) return
        publish { it.copy(status = "Замеряю скорость…") }
        for (node in validator.measureSpeed(todo)) {
            if (node.kbps in 1 until MIN_KBPS) {
                roster.remove(node.key)
                roster.ban(node.key, SHORT_BAN_MS)
            } else {
                roster.update(node)
            }
        }
        publish()
    }

    @Synchronized
    private fun startRefresh() {
        if (refreshJob?.isActive == true) return
        val now = System.currentTimeMillis()
        if (now - lastAttemptAt < MIN_RETRY_MS) return
        lastAttemptAt = now
        refreshJob = scope.launch { refresh() }
    }

    // ---- состояние и хранение ----

    private fun publish(update: (State) -> State = { it }) {
        _state.update { update(it).copy(working = roster.snapshot()) }
    }

    private fun loadNodes(): List<ProxyNode> = runCatching {
        val arr = JSONArray(prefs.getString(KEY_NODES, "[]"))
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val kind = runCatching { ProxyKind.valueOf(o.getString("k")) }.getOrNull() ?: return@mapNotNull null
            ProxyNode(kind, o.getString("h"), o.getInt("p"), o.optLong("r"), o.optInt("s"))
        }
    }.getOrDefault(emptyList())

    private fun persist(updatedAt: Long) {
        lastPersistAt = System.currentTimeMillis()
        val arr = JSONArray()
        roster.snapshot().forEach {
            arr.put(
                JSONObject().put("k", it.kind.name).put("h", it.host).put("p", it.port)
                    .put("r", it.rttMs).put("s", it.kbps),
            )
        }
        prefs.edit().putString(KEY_NODES, arr.toString()).putLong(KEY_UPDATED, updatedAt).apply()
    }

    companion object {
        private const val PREFS = "zenith_proxy_pool"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_RISK = "risk_accepted"
        private const val KEY_OWN = "own_proxy"
        private const val KEY_PLAIN_HTTP = "plain_http"
        private const val KEY_NODES = "nodes"
        private const val KEY_UPDATED = "updated_at"
        private const val TARGET_SIZE = 8
        private const val LOW_WATERMARK = 3
        private const val MIN_KBPS = 600
        private const val IN_USE_WINDOW_MS = 90_000L
        private const val MIN_RETRY_MS = 15_000L
        private const val SHORT_BAN_MS = 20L * 60_000L
        private const val OWN_COOLDOWN_MS = 30_000L
        private const val STALL_PROXY_WINDOW_MS = 60_000L
        private const val STALL_COOLDOWN_MS = 20_000L
        private const val PERSIST_EVERY_MS = 30_000L
        private val MAX_AGE_MS = TimeUnit.MINUTES.toMillis(20)

        @Volatile private var instance: ProxyPool? = null

        fun get(context: Context): ProxyPool = instance ?: synchronized(this) {
            instance ?: ProxyPool(context.applicationContext, defaultClient()).also { instance = it }
        }

        private fun defaultClient() = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
