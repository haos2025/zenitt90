package com.platinum.ott.feed

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Запоминает результат проверки «есть ли карточка TMDB в нашем каталоге», чтобы при каждом заходе на главную
 * не гонять по одному поисковому запросу на каждую карточку ленты.
 * Значение: id в каталоге или "" (проверено — в каталоге нет). Найденное живёт [FOUND_TTL], «нет» — [ABSENT_TTL]
 * (каталог пополняется, поэтому отрицательный ответ устаревает быстрее). Неудачные проверки не сохраняются совсем.
 */
class FeedLookupCache(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("feed_lookup", Context.MODE_PRIVATE)
    private val map = LinkedHashMap<String, Pair<String, Long>>()
    private var loaded = false
    private var lastSave = 0L
    private var dirty = false

    @Synchronized
    private fun load() {
        if (loaded) return
        loaded = true
        try {
            val o = JSONObject(prefs.getString("data", null) ?: return)
            val it = o.keys()
            while (it.hasNext()) {
                val k = it.next()
                val a = o.optJSONArray(k) ?: continue
                map[k] = a.optString(0, "") to a.optLong(1, 0L)
            }
        } catch (_: Exception) { map.clear() }
    }

    /** null — в кэше нет (или устарело), иначе id / "". */
    @Synchronized
    fun get(key: String): String? {
        load()
        val (id, ts) = map[key] ?: return null
        val ttl = if (id.isEmpty()) ABSENT_TTL else FOUND_TTL
        if (System.currentTimeMillis() - ts > ttl) { map.remove(key); dirty = true; return null }
        return id
    }

    @Synchronized
    fun put(key: String, id: String) {
        load()
        map.remove(key)
        map[key] = id to System.currentTimeMillis()
        while (map.size > MAX_ENTRIES) map.remove(map.keys.first())
        dirty = true
        // Пишем не чаще раза в несколько секунд: проверок идёт много подряд.
        if (System.currentTimeMillis() - lastSave > SAVE_EVERY) flush()
    }

    @Synchronized
    fun flush() {
        if (!dirty) return
        try {
            val o = JSONObject()
            for ((k, v) in map) o.put(k, JSONArray().put(v.first).put(v.second))
            prefs.edit().putString("data", o.toString()).apply()
            dirty = false
        } catch (_: Exception) { }
        lastSave = System.currentTimeMillis()
    }

    private companion object {
        const val FOUND_TTL = 7L * 24 * 3600 * 1000
        const val ABSENT_TTL = 24L * 3600 * 1000
        const val MAX_ENTRIES = 2000
        const val SAVE_EVERY = 5_000L
    }
}
