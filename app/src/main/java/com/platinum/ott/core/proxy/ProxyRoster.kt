package com.platinum.ott.core.proxy

/**
 * Список рабочих прокси без Android и сети (поэтому его можно проверять отдельно).
 *
 *  - «Текущий» прокси ЛИПКИЙ: пока он в списке, всегда отдаётся он. Это важно: у многих HLS-каналов токен
 *    привязан к IP, и если манифест получен через один прокси, а сегменты через другой, сегменты вернут 403.
 *  - Порядок: сначала узлы с измеренной скоростью (быстрые выше), затем по задержке.
 *  - Сбой не выкидывает прокси сразу: два «удара» подряд (или один «тяжёлый») — и прокси удаляется и
 *    не пробуется заново [DEFAULT_BAN_MS]. Успешный запрос обнуляет удары.
 */
class ProxyRoster(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L }) {
    private val lock = Any()
    private var nodes: List<ProxyNode> = emptyList()
    private var currentKey: String? = null
    private val strikes = HashMap<String, Int>()
    private val speedSamples = HashMap<String, Int>()
    private val banned = HashMap<String, Long>()

    val size: Int get() = synchronized(lock) { nodes.size }

    fun snapshot(): List<ProxyNode> = synchronized(lock) { nodes }

    fun replaceAll(list: List<ProxyNode>) = synchronized(lock) {
        nodes = list.distinctBy { it.key }.sortedWith(ORDER)
        if (currentKey != null && nodes.none { it.key == currentKey }) currentKey = null
    }

    fun contains(key: String): Boolean = synchronized(lock) { nodes.any { it.key == key } }

    fun isBanned(key: String): Boolean = synchronized(lock) {
        val until = banned[key] ?: return false
        if (until > nowMs()) true else { banned.remove(key); false }
    }

    fun ban(key: String, ms: Long = DEFAULT_BAN_MS) = synchronized(lock) {
        if (banned.size > MAX_BANNED) {
            val now = nowMs()
            banned.entries.removeAll { it.value <= now }
            if (banned.size > MAX_BANNED) banned.clear()
        }
        banned[key] = nowMs() + ms
    }

    /** false, если прокси уже в списке или в бане. */
    fun add(node: ProxyNode): Boolean = synchronized(lock) {
        if (nodes.any { it.key == node.key }) return false
        val until = banned[node.key]
        if (until != null && until > nowMs()) return false
        nodes = (nodes + node).sortedWith(ORDER)
        true
    }

    /** Обновить задержку/скорость уже известного прокси. */
    fun update(node: ProxyNode): Unit = synchronized(lock) {
        if (nodes.none { it.key == node.key }) return
        nodes = nodes.map { if (it.key == node.key) node else it }.sortedWith(ORDER)
    }

    fun remove(key: String) = synchronized(lock) {
        nodes = nodes.filterNot { it.key == key }
        strikes.remove(key)
        speedSamples.remove(key)
        if (currentKey == key) currentKey = null
    }

    /** Текущий (липкий) прокси; если текущего нет — лучший из списка. null, если список пуст. */
    fun current(): ProxyNode? = synchronized(lock) {
        val list = nodes
        if (list.isEmpty()) return null
        val key = currentKey
        val cur = if (key == null) null else list.firstOrNull { it.key == key }
        if (cur != null) return cur
        val first = list.first()
        currentKey = first.key
        first
    }

    /** Перейти к следующему прокси (текущий остаётся в списке). */
    fun rotate(): Unit = synchronized(lock) {
        val list = nodes
        if (list.size < 2) return
        val idx = list.indexOfFirst { it.key == currentKey }
        currentKey = list[(idx + 1).mod(list.size)].key
    }

    /** Успешный запрос через прокси: обнулить удары. */
    fun success(key: String) = synchronized(lock) { strikes.remove(key); Unit }

    /**
     * «Удар» по прокси. [weight] 2 и выше удаляет сразу. Возвращает true, если прокси удалён.
     * Для прокси, которого нет в списке, ничего не делает.
     */
    fun strike(key: String, weight: Int = 1, banMs: Long = DEFAULT_BAN_MS): Boolean = synchronized(lock) {
        if (nodes.none { it.key == key }) return false
        val total = (strikes[key] ?: 0) + weight
        if (total < MAX_STRIKES) {
            strikes[key] = total
            return false
        }
        nodes = nodes.filterNot { it.key == key }
        strikes.remove(key)
        speedSamples.remove(key)
        if (currentKey == key) currentKey = null
        banned[key] = nowMs() + banMs
        true
    }

    fun clear() = synchronized(lock) {
        nodes = emptyList()
        currentKey = null
        strikes.clear()
        speedSamples.clear()
    }

    /**
     * Скорость, подсмотренная у настоящего потока (сегмент через прокси): сглаживается со старым значением и
     * сохраняется в узле, так что быстрые прокси поднимаются в списке сами. Текущий (липкий) прокси при этом НЕ
     * меняется, чтобы не ломать идущий поток. Возвращает true, если после нескольких замеров прокси стабильно
     * слишком медленный ([SLOW_KBPS]); решает, что с ним делать, вызывающий.
     */
    fun learnSpeed(key: String, kbps: Int): Boolean = synchronized(lock) {
        val node = nodes.firstOrNull { it.key == key } ?: return false
        if (kbps <= 0) return false
        val n = speedSamples[key] ?: 0
        val old = node.kbps
        val mixed = when {
            old <= 0 -> kbps
            n == 0 -> (old + kbps) / 2 // старое значение пришло из пробного замера
            else -> (old * 7 + kbps * 3) / 10
        }
        speedSamples[key] = n + 1
        nodes = nodes.map { if (it.key == key) it.copy(kbps = mixed.coerceAtLeast(1)) else it }.sortedWith(ORDER)
        n + 1 >= SLOW_MIN_SAMPLES && mixed < SLOW_KBPS
    }

    companion object {
        /** Ниже этой скорости (кбит/с) не тянет даже SD-поток. */
        const val SLOW_KBPS = 500
        const val SLOW_MIN_SAMPLES = 3
        const val DEFAULT_BAN_MS = 30L * 60_000L
        private const val MAX_STRIKES = 2
        private const val MAX_BANNED = 2_000

        private val ORDER: Comparator<ProxyNode> = compareBy<ProxyNode>(
            { if (it.kbps > 0) 0 else 1 },
            { -it.kbps },
            { it.rttMs },
        )
    }
}
