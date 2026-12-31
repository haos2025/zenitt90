package com.platinum.ott.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Небольшой кэш «ключ → строка» на диске (SharedPreferences, один JSON) со сроком жизни записей и потолком размера.
 * Читается лениво и целиком один раз, пишется не чаще раза в [saveEveryMs] (и по [flush]).
 * Для адресов постеров и форм обложек: после перезапуска приложения первый кадр сразу с готовыми картинками.
 */
class TimedDiskCache(
    context: Context,
    name: String,
    private val ttlMs: Long,
    private val maxEntries: Int,
    private val saveEveryMs: Long = 5_000L
) {
    private val prefs = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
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
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val a = o.optJSONArray(k) ?: continue
                map[k] = a.optString(0, "") to a.optLong(1, 0L)
            }
        } catch (_: Exception) { map.clear() }
    }

    /** null — в кэше нет или запись устарела. */
    @Synchronized
    fun get(key: String): String? {
        load()
        val (v, ts) = map[key] ?: return null
        if (System.currentTimeMillis() - ts > ttlMs) { map.remove(key); dirty = true; return null }
        return v
    }

    @Synchronized
    fun put(key: String, value: String) {
        load()
        map.remove(key)
        map[key] = value to System.currentTimeMillis()
        while (map.size > maxEntries) map.remove(map.keys.first())
        dirty = true
        if (System.currentTimeMillis() - lastSave > saveEveryMs) flush()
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
}
