package com.platinum.ott.core

import android.content.Context

/**
 * «Капризные» каналы: те, что после сбоя снова начинали работать (перегруз провайдера, лимит подключений и т. п.).
 * Для них плеер повторяет попытки дольше и настойчивее. Ничего не удаляет и не скрывает: это только счётчик
 * в настройках приложения; записи старше двух недель забываются.
 */
class FlakyChannels(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("zenith_flaky", Context.MODE_PRIVATE)

    private class Rec(var pendingFailAt: Long, var recoveries: Int, var lastRecoveryAt: Long)

    private fun load(): MutableMap<String, Rec> {
        val out = LinkedHashMap<String, Rec>()
        val now = System.currentTimeMillis()
        prefs.getString("data", "").orEmpty().lineSequence().forEach { line ->
            val p = line.split('|')
            if (p.size == 4) {
                val rec = Rec(p[1].toLongOrNull() ?: 0L, p[2].toIntOrNull() ?: 0, p[3].toLongOrNull() ?: 0L)
                val last = maxOf(rec.pendingFailAt, rec.lastRecoveryAt)
                if (now - last < KEEP_MS) out[p[0]] = rec
            }
        }
        return out
    }

    private fun save(map: Map<String, Rec>) {
        val lines = map.entries.toList().takeLast(MAX_ENTRIES).joinToString("\n") { (k, v) -> "$k|${v.pendingFailAt}|${v.recoveries}|${v.lastRecoveryAt}" }
        prefs.edit().putString("data", lines).apply()
    }

    /** Канал не заиграл (сбой) — запоминаем время; если потом он заиграет, это «возвращение после сбоя». */
    @Synchronized fun noteFailure(channelId: String) {
        if (channelId.isBlank()) return
        val map = load()
        val rec = map.getOrPut(channelId) { Rec(0L, 0, 0L) }
        if (rec.pendingFailAt == 0L) rec.pendingFailAt = System.currentTimeMillis()
        map.remove(channelId); map[channelId] = rec
        save(map)
    }

    /** Канал заиграл. Если до этого был неразрешённый сбой (не старше 6 часов) — он вернулся: считаем возвращение. */
    @Synchronized fun notePlaying(channelId: String) {
        if (channelId.isBlank()) return
        val map = load()
        val rec = map[channelId] ?: return
        if (rec.pendingFailAt == 0L) return
        val now = System.currentTimeMillis()
        if (now - rec.pendingFailAt <= PENDING_MS) { rec.recoveries++; rec.lastRecoveryAt = now }
        rec.pendingFailAt = 0L
        save(map)
    }

    @Synchronized fun isFlaky(channelId: String): Boolean = (load()[channelId]?.recoveries ?: 0) >= 1

    private companion object {
        const val KEEP_MS = 14L * 24 * 3_600_000
        const val PENDING_MS = 6L * 3_600_000
        const val MAX_ENTRIES = 300
    }
}
