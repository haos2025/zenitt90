package com.platinum.ott.feed

import android.content.Context

/** Настройки ленты. Хранятся в SharedPreferences, читаются прямо в момент построения рядов. */
class FeedPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("feed_prefs", Context.MODE_PRIVATE)

    /** Кэш «есть ли карточка в каталоге» (отдельный файл — resetAll() его не трогает, это не настройка). */
    val lookups = FeedLookupCache(context)

    /** Адреса TMDB-постеров, найденные для карточек каталога (id → url), 14 дней: без «мигания» при запуске. */
    val posterUrls = com.platinum.ott.core.TimedDiskCache(context, "poster_urls", 14L * 24 * 3600 * 1000, 1500)

    var mode: FeedMode
        get() = FeedMode.fromId(prefs.getString("mode", null))
        set(v) { prefs.edit().putString("mode", v.id).apply() }

    /** Какие виды подборок показывать (основной режим). По умолчанию всё включено, кроме корейских сериалов. */
    fun flag(key: String, def: Boolean = true): Boolean = prefs.getBoolean("row_$key", def)
    fun setFlag(key: String, v: Boolean) { prefs.edit().putBoolean("row_$key", v).apply() }

    /** Порог числа голосов (отсекает случайно завышенные оценки). */
    var minVotes: Int
        get() = prefs.getInt("min_votes", 25)
        set(v) { prefs.edit().putInt("min_votes", v).apply() }

    /** Оставлять только карточки с названием или описанием на кириллице. */
    var cyrillicOnly: Boolean
        get() = prefs.getBoolean("cyrillic", true)
        set(v) { prefs.edit().putBoolean("cyrillic", v).apply() }

    /** "" / "0+" / "6+" / "12+" / "16+" / "18+" — возрастной рейтинг (Россия). */
    var age: String
        get() = prefs.getString("age", "") ?: ""
        set(v) { prefs.edit().putString("age", v).apply() }

    /** 0 — не исключать, 1 — манга/манхва/донхуа, 2 — ещё и аниме. */
    var excludeAsian: Int
        get() = prefs.getInt("exclude_asian", 1)
        set(v) { prefs.edit().putInt("exclude_asian", v).apply() }

    /** Не показывать корейские и индийские фильмы и сериалы. */
    var noKoreanIndian: Boolean
        get() = prefs.getBoolean("no_ko_in", true)
        set(v) { prefs.edit().putBoolean("no_ko_in", v).apply() }

    /** Не показывать малоизвестное (низкая популярность в TMDB). Российское не режется. */
    var hideObscure: Boolean
        get() = prefs.getBoolean("hide_obscure", true)
        set(v) { prefs.edit().putBoolean("hide_obscure", v).apply() }

    var startOnFeed: Boolean
        get() = prefs.getBoolean("start_on_feed", false)
        set(v) { prefs.edit().putBoolean("start_on_feed", v).apply() }

    /** Адрес подключённого файла с наборами (пусто — встроенные). */
    var configUrl: String
        get() = prefs.getString("config_url", "") ?: ""
        set(v) { prefs.edit().putString("config_url", v).apply() }

    fun resetAll() {
        val keep = prefs.getString("config_url", "") ?: ""
        prefs.edit().clear().putString("config_url", keep).apply()
    }
}
