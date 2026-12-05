package com.platinum.ott.data.repository

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Форма карточек в рядах плейлиста на главной. */
enum class HomeCardShape(val id: String, val title: String) {
    AUTO("auto", "Авто"), POSTER("poster", "Постер"), WIDE("wide", "Широкая");

    fun next(): HomeCardShape = entries[(ordinal + 1) % entries.size]
    companion object { fun fromId(id: String?): HomeCardShape = entries.firstOrNull { it.id == id } ?: AUTO }
}

/** Порядок карточек в рядах плейлиста. */
enum class HomeRowSort(val id: String, val title: String) {
    PLAYLIST("playlist", "Как в плейлисте"), TITLE("title", "По названию"), YEAR("year", "Новые по году");

    fun next(): HomeRowSort = entries[(ordinal + 1) % entries.size]
    companion object { fun fromId(id: String?): HomeRowSort = entries.firstOrNull { it.id == id } ?: PLAYLIST }
}

/** Настройки того, как один источник (плейлист) показывается на главной. */
data class SourceHomeSettings(
    val showOnHome: Boolean = true,
    val continueRow: Boolean = true,
    val hideWatched: Boolean = true,
    val shape: HomeCardShape = HomeCardShape.AUTO,
    val sort: HomeRowSort = HomeRowSort.PLAYLIST,
    /** Сколько карточек в ряду; 0 — все. */
    val perRow: Int = 50,
    /** Порядок групп (названия), как их расставил пользователь. */
    val groupOrder: List<String> = emptyList(),
    /** Группы, каждая из которых — отдельный ряд на главной. */
    val enabledGroups: Set<String> = emptySet()
) {
    companion object {
        val PER_ROW_STEPS = listOf(20, 50, 100, 0)
    }
    fun nextPerRow(): Int = PER_ROW_STEPS[(PER_ROW_STEPS.indexOf(perRow).let { if (it < 0) 0 else it } + 1) % PER_ROW_STEPS.size]
}

/**
 * Хранилище настроек «Мой плейлист → Настройки на главной»: по одной записи (JSON) на источник.
 * [state] обновляется сразу при записи — главная пересобирает ряды без перезапуска.
 */
class HomeSourceStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("home_source_settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(readAll())
    val state: StateFlow<Map<String, SourceHomeSettings>> get() = _state

    fun get(sourceId: String?): SourceHomeSettings =
        if (sourceId == null) SourceHomeSettings() else _state.value[sourceId] ?: SourceHomeSettings()

    @Synchronized
    fun update(sourceId: String, change: (SourceHomeSettings) -> SourceHomeSettings) {
        val next = change(get(sourceId))
        prefs.edit().putString(sourceId, encode(next)).apply()
        _state.value = _state.value + (sourceId to next)
    }

    private fun readAll(): Map<String, SourceHomeSettings> {
        val out = HashMap<String, SourceHomeSettings>()
        for ((k, v) in prefs.all) {
            val raw = v as? String ?: continue
            out[k] = decode(raw)
        }
        return out
    }

    private fun encode(s: SourceHomeSettings): String = JSONObject().apply {
        put("show", s.showOnHome); put("cont", s.continueRow); put("hide", s.hideWatched)
        put("shape", s.shape.id); put("sort", s.sort.id); put("per", s.perRow)
        put("order", JSONArray(s.groupOrder)); put("groups", JSONArray(s.enabledGroups.toList()))
    }.toString()

    private fun decode(raw: String): SourceHomeSettings = try {
        val o = JSONObject(raw)
        val d = SourceHomeSettings()
        fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
        SourceHomeSettings(
            showOnHome = o.optBoolean("show", d.showOnHome),
            continueRow = o.optBoolean("cont", d.continueRow),
            hideWatched = o.optBoolean("hide", d.hideWatched),
            shape = HomeCardShape.fromId(o.optString("shape")),
            sort = HomeRowSort.fromId(o.optString("sort")),
            perRow = o.optInt("per", d.perRow),
            groupOrder = strings(o.optJSONArray("order")),
            enabledGroups = strings(o.optJSONArray("groups")).toSet()
        )
    } catch (_: Exception) { SourceHomeSettings() }
}
