package com.platinum.ott.data.repository

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * Тема канала. Каналы с такими темами не скрываются автоскрытием «нерусских» (музыка, природа и т. п. понятны
 * и без языка), а ADULT / FASHION / BLOGGER ещё и попадают в умную категорию «Особые».
 */
enum class ChannelTheme { ADULT, FASHION, BLOGGER, MUSIC, NATURE }

/**
 * Чистая логика (без Android): язык канала по названию и категории и тема канала.
 *
 * Данных об аудиодорожке у плейлиста нет (tvg-language не разбирается), поэтому язык определяется по признакам:
 *  1. явная пометка русского/многоязычного канала в названии («RU», «Rus», «Multi», «Русский», «Dub») → русский;
 *  2. чужая письменность (арабская, китайская, греческая, иврит, хинди, тайская, армянская, грузинская…) → нерусский;
 *  3. буквы украинского (ї є ґ), белорусского (ў), казахского (ә ғ қ ң ө ұ ү һ) → язык этой страны;
 *  4. кириллица в названии → русский (в том числе «двуязычные» названия: «Discovery Россия», «Euronews / Евроньюс»);
 *     исключение — украинские по стране/категории;
 *  5. латиница: страна из суффикса («… DE») или категории («Германия», «Turkey») → по списку оставляемых стран;
 *  6. латиница с диакритикой (ä ö ü ß ñ ç ş ğ ł ą ę č ř…) → нерусский;
 *  7. известные зарубежные вещатели (BBC, ESPN, RTL, TVP…) → нерусский; известные бренды с русской версией
 *     (Discovery, Eurosport, Nickelodeon, MTV…) → русский;
 *  8. остальное — «неизвестно»: такие каналы НЕ скрываются (лучше показать лишний, чем спрятать нужный).
 */
object ChannelClassifier {
    enum class Lang { RUSSIAN, FOREIGN, UNKNOWN }

    private fun norm(s: String?): String = (s ?: "").lowercase().replace('ё', 'е')
    private val SPLIT = Regex("[^\\p{L}\\p{Nd}+]+")
    private fun tokens(s: String): Set<String> = s.split(SPLIT).filter { it.isNotEmpty() }.toSet()

    // ---------- темы ----------

    private val ADULT_STEMS = listOf(
        "xxx", "porn", "erotic", "эрот", "секс", "playboy", "penthouse", "dorcel", "hustler", "brazzers", "18+",
        "adult", "взросл", "eroxx", "redlight", "hentai", "хентай", "nuart", "milf", "babes", "private"
    )
    private val ADULT_TOKENS = setOf("sex", "venus", "xxx", "porn")
    private val FASHION_STEMS = listOf(
        "fashion", "мода", "моды", "моде", "моду", "модел", "glamour", "стиль", "beauty", "красот", "couture", "vogue",
        "runway", "подиум", "lingerie", "белье", "luxury", "haute"
    )
    private val FASHION_TOKENS = setOf("ftv", "models", "model")
    private val BLOGGER_STEMS = listOf(
        "blog", "блог", "vlog", "влог", "youtube", "ютуб", "ютьюб", "стример", "streamer", "twitch", "tiktok", "тикток",
        "influenc", "инфлюенс", "creator"
    )
    private val MUSIC_STEMS = listOf(
        "муз", "music", "mtv", "vh1", "mezzo", "stingray", "clubbing", "клип", "радио", "radio", "concert", "концерт",
        "karaoke", "караоке", "hip hop", "hip-hop", "jazz", "lounge", "шансон", "europa plus", "европа плюс", "ру тв", "ru tv", "ру.тв", "ru.tv"
    )
    private val MUSIC_TOKENS = setOf("trace", "deluxe", "hits", "hit", "rap", "rock", "dance", "disco", "fm", "pop", "chart", "clip", "clips")
    private val NATURE_STEMS = listOf(
        "nature", "природ", "wildlife", "wild ", "животн", "animal", "earth", "ocean", "океан", "aqua", "аквариум", "fireplace",
        "камин", "relax", "релакс", "landscape", "пейзаж", "ambient", "safari", "сафари", "птиц", "nat geo", "national geographic"
    )

    private fun has(text: String, toks: Set<String>, stems: List<String>, tokenList: Set<String>): Boolean =
        stems.any { text.contains(it) } || toks.any { it in tokenList }

    /** Тема по названию и категории; null — обычный канал. Порядок важен: сначала самое «особое». */
    fun theme(name: String?, category: String?): ChannelTheme? {
        val text = " " + norm(name) + " | " + norm(category) + " "
        val toks = tokens(text)
        if (ChannelCategorizer.isAdultCategory(category) || has(text, toks, ADULT_STEMS, ADULT_TOKENS)) return ChannelTheme.ADULT
        if (has(text, toks, FASHION_STEMS, FASHION_TOKENS)) return ChannelTheme.FASHION
        if (has(text, toks, BLOGGER_STEMS, emptySet())) return ChannelTheme.BLOGGER
        if (has(text, toks, MUSIC_STEMS, MUSIC_TOKENS)) return ChannelTheme.MUSIC
        if (has(text, toks, NATURE_STEMS, emptySet())) return ChannelTheme.NATURE
        return null
    }

    /** Попадает ли канал в умную категорию «Особые»: 18+, мода, блогеры и подобное. */
    fun isSpecial(theme: ChannelTheme?): Boolean = theme == ChannelTheme.ADULT || theme == ChannelTheme.FASHION || theme == ChannelTheme.BLOGGER

    // ---------- язык ----------

    private val RU_MARKERS = setOf("ru", "rus", "russian", "рус", "русский", "русская", "русское", "multi", "mlt", "dub", "дубляж", "многоязычный", "bilingual")
    private val RU_CATEGORY_STEMS = listOf("росси", "russia", "русск", "russian", "россия")

    // Слова категорий/названий → код страны. Короткие слова сверяются целиком (токен), длинные — по вхождению.
    private val COUNTRY_STEMS: List<Pair<String, String>> = listOf(
        "германи" to "DE", "немецк" to "DE", "germany" to "DE", "deutsch" to "DE", "german" to "DE",
        "украин" to "UA", "ukrain" to "UA", "польш" to "PL", "польск" to "PL", "poland" to "PL", "polsk" to "PL", "polish" to "PL",
        "турци" to "TR", "турец" to "TR", "turk" to "TR", "türk" to "TR", "сша" to "US", "америк" to "US", "american" to "US",
        "великобритан" to "UK", "british" to "UK", "англи" to "UK", "english" to "UK",
        "франци" to "FR", "france" to "FR", "french" to "FR", "итали" to "IT", "italy" to "IT", "italia" to "IT", "italian" to "IT",
        "испани" to "ES", "испанск" to "ES", "spain" to "ES", "spanish" to "ES", "español" to "ES", "португал" to "PT", "portug" to "PT",
        "бразил" to "BR", "brazil" to "BR", "арабск" to "AE", "arab" to "AE",
        "индия" to "IN", "индий" to "IN", "india" to "IN", "hindi" to "IN", "bollywood" to "IN", "tamil" to "IN", "telugu" to "IN",
        "китай" to "CN", "china" to "CN", "chinese" to "CN", "япон" to "JP", "japan" to "JP", "корея" to "KR", "корей" to "KR", "korea" to "KR",
        "таиланд" to "TH", "thai" to "TH", "вьетнам" to "VN", "израил" to "IL", "israel" to "IL", "hebrew" to "IL",
        "иран" to "IR", "persian" to "IR", "пакистан" to "PK", "албани" to "AL", "серби" to "RS", "serbia" to "RS",
        "хорват" to "HR", "болгар" to "BG", "bulgaria" to "BG", "румын" to "RO", "romania" to "RO",
        "греци" to "GR", "греческ" to "GR", "greece" to "GR", "greek" to "GR", "чехи" to "CZ", "чешск" to "CZ", "czech" to "CZ", "венгри" to "HU", "hungar" to "HU",
        "нидерланд" to "NL", "голланд" to "NL", "dutch" to "NL", "швеци" to "SE", "шведск" to "SE", "sweden" to "SE", "норвег" to "NO",
        "дания" to "DK", "denmark" to "DK", "финлянд" to "FI", "финск" to "FI", "finland" to "FI",
        "литва" to "LT", "литов" to "LT", "lithuan" to "LT", "латви" to "LV", "latvia" to "LV", "эстони" to "EE", "eston" to "EE",
        "армени" to "AM", "armen" to "AM", "азербайдж" to "AZ", "azerb" to "AZ", "грузи" to "GE", "georgia" to "GE",
        "молдав" to "MD", "moldov" to "MD", "узбек" to "UZ", "uzbek" to "UZ", "таджик" to "TJ",
        "киргиз" to "KG", "kyrgyz" to "KG", "казахстан" to "KZ", "kazakh" to "KZ", "беларус" to "BY", "белорус" to "BY", "belarus" to "BY"
    )
    private val COUNTRY_TOKENS = mapOf("uk" to "UK", "usa" to "US", "de" to "DE", "ua" to "UA", "tr" to "TR", "pl" to "PL")

    private fun countryOf(text: String): String? {
        val toks = tokens(text)
        COUNTRY_TOKENS.entries.firstOrNull { it.key in toks }?.let { return it.value }
        return COUNTRY_STEMS.firstOrNull { text.contains(it.first) }?.second
    }

    private fun isForeignScript(ch: Char): Boolean {
        val c = ch.code
        return c in 0x0590..0x06FF || c in 0x0700..0x08FF || c in 0x0900..0x0DFF || c in 0x0E00..0x0EFF ||
            c in 0x10A0..0x10FF || c in 0x0530..0x058F || c in 0x0370..0x03FF || c in 0x3040..0x30FF ||
            c in 0x4E00..0x9FFF || c in 0xAC00..0xD7AF
    }

    private const val DIACRITICS = "äöüßñçşğıłąęśźżćńčřšžőűăâîșțéèêëáàíìóòúùãõôøåæœ"

    private val FOREIGN_TOKENS = setOf(
        "bbc", "itv", "cnn", "cnbc", "msnbc", "hbo", "amc", "nbc", "cbs", "abc", "espn", "nfl", "nba", "mlb", "nhl", "bein", "dazn",
        "tf1", "m6", "arte", "rtl", "zdf", "ard", "ndr", "wdr", "rai", "tve", "tvp", "tvn", "trt", "npo", "svt", "nrk", "yle", "tv2",
        "dr1", "sbs", "cbc", "ctv", "bfm"
    )
    private val FOREIGN_PHRASES = listOf(
        "sky sports", "sky cinema", "sky news", "sky atlantic", "fox news", "channel 4", "channel4", "canal+", "prosieben", "sat.1",
        "kabel", "mediaset", "canale 5", "antena 3", "telecinco", "la sexta", "polsat", "kanal d", "star tv", "show tv",
        "al jazeera", "univision", "telemundo"
    )
    private val RU_BRAND_PHRASES = listOf(
        "discovery", "animal planet", "nat geo", "national geographic", "tlc", "viasat", "travel channel", "eurosport", "nickelodeon",
        "disney", "cartoon network", "boomerang", "mtv", "vh1", "fox life", "axn", "comedy central", "paramount", "tv1000", "kinopoisk",
        "amedia", "euronews", "2x2", "ren tv", "rentv", "perviy", "pervyj", "rossiya", "russia", "rtr", "karusel", "multimir"
    )

    fun language(name: String?, category: String?, keep: Set<String>): Lang {
        val n = norm(name)
        val c = norm(category)
        val nameTokens = tokens(n)
        // 1. Явная пометка русскоязычного/многоязычного канала.
        if (nameTokens.any { it in RU_MARKERS } || RU_CATEGORY_STEMS.any { c.contains(it) }) return Lang.RUSSIAN
        val raw = name.orEmpty()
        // 2. Чужая письменность.
        if (raw.any { isForeignScript(it) }) return Lang.FOREIGN
        // 3. Буквы национальных кириллиц.
        if (n.any { it in "їєґ" }) return if ("UA" in keep) Lang.RUSSIAN else Lang.FOREIGN
        if (n.any { it == 'ў' }) return if ("BY" in keep) Lang.RUSSIAN else Lang.FOREIGN
        if (n.any { it in "әғқңөұүһ" }) return if ("KZ" in keep) Lang.RUSSIAN else Lang.FOREIGN
        val suffix = ChannelNameParts.parse(raw).country
        val country = suffix ?: countryOf(c)
        // 4. Кириллица: русский, кроме украинских по стране.
        if (n.any { it in 'а'..'я' }) {
            return if (country == "UA" && "UA" !in keep) Lang.FOREIGN else Lang.RUSSIAN
        }
        // 5. Латиница: страна из суффикса или категории.
        if (country != null) return if (country == "RU" || country in keep) Lang.RUSSIAN else Lang.FOREIGN
        val nameCountry = countryOf(n)
        if (nameCountry != null) return if (nameCountry in keep) Lang.RUSSIAN else Lang.FOREIGN
        // 6. Диакритика.
        if (n.any { it in DIACRITICS }) return Lang.FOREIGN
        // 7. Известные вещатели.
        if (nameTokens.any { it in FOREIGN_TOKENS } || FOREIGN_PHRASES.any { n.contains(it) }) return Lang.FOREIGN
        if (RU_BRAND_PHRASES.any { n.contains(it) }) return Lang.RUSSIAN
        return Lang.UNKNOWN
    }

    // ---------- EPG ----------

    private val NO_EPG_MARKERS = listOf(
        "24/7", "24x7", "24х7", "24/24", "тест", "test", "резерв", "reserve", "backup", "webcam", "веб-камер", "вебкамер", "радио", "radio"
    )

    private val LOOP_MARKERS = listOf(
        "fireplace", "камин", "aqua", "аквариум", "relax", "релакс", "ambient", "landscape", "пейзаж", "love nature", "ocean", "океан"
    )

    /** Нет смысла грузить программу: 18+, мода, блогеры, природа/«камин», радио, 24/7-петли, тестовые и резервные. */
    fun epgPointless(name: String?, category: String?, theme: ChannelTheme?): Boolean {
        if (theme == ChannelTheme.ADULT || theme == ChannelTheme.FASHION || theme == ChannelTheme.BLOGGER) return true
        val text = norm(name) + " | " + norm(category)
        // Природа: у «Nat Geo», «Animal Planet» программа есть; без неё только петли — камин, аквариум, релакс, пейзажи.
        if (theme == ChannelTheme.NATURE && LOOP_MARKERS.any { text.contains(it) }) return true
        return NO_EPG_MARKERS.any { text.contains(it) }
    }
}

/**
 * Политика каналов: автоскрытие нерусских, умная категория «Особые», пропуск EPG для лишних каналов.
 * Видимость вычисляется на лету (в базу скрытых записи не пишутся) — поэтому ручное «показать канал» /
 * «показать категорию» (запись-решение в [HiddenChannelsStore]) всегда сильнее автоскрытия, а выключение
 * переключателя сразу возвращает все каналы.
 */
class ChannelPolicy(context: Context, private val store: HiddenChannelsStore) {
    private val prefs = context.getSharedPreferences("channel_policy", Context.MODE_PRIVATE)

    @Volatile var autoHideForeign: Boolean = prefs.getBoolean("auto_hide_foreign", true)
        set(v) { field = v; prefs.edit().putBoolean("auto_hide_foreign", v).apply() }
    /** Казахстан, Беларусь и Киргизия не считаются «нерусскими»: там русский — обычный язык эфира. */
    @Volatile var keepNeighbors: Boolean = prefs.getBoolean("keep_neighbors", true)
        set(v) { field = v; cache.clear(); prefs.edit().putBoolean("keep_neighbors", v).apply() }
    @Volatile var skipEpgExtras: Boolean = prefs.getBoolean("skip_epg_extras", true)
        set(v) { field = v; prefs.edit().putBoolean("skip_epg_extras", v).apply() }

    private class Info(val autoHide: Boolean, val special: Boolean, val epgPointless: Boolean)
    private val cache = ConcurrentHashMap<String, Info>()

    private fun keep(): Set<String> = if (keepNeighbors) setOf("RU", "KZ", "BY", "KG") else setOf("RU")

    private fun info(name: String, category: String?): Info = cache.getOrPut(name + "\u0000" + category.orEmpty()) {
        val theme = ChannelClassifier.theme(name, category)
        val lang = ChannelClassifier.language(name, category, keep())
        Info(
            autoHide = lang == ChannelClassifier.Lang.FOREIGN && theme == null,
            special = ChannelClassifier.isSpecial(theme),
            epgPointless = ChannelClassifier.epgPointless(name, category, theme)
        )
    }

    /** Скрыт ли канал автоматически как нерусский (ручное решение пользователя отменяет автоскрытие). */
    fun isAutoHidden(id: String, name: String, category: String?): Boolean {
        if (!autoHideForeign) return false
        if (store.hasChannelDecision(id) || store.hasCategoryDecision(category)) return false
        return info(name, category).autoHide
    }

    /** Входит ли канал в «Особые» (18+, мода, блогеры и подобное). */
    fun isSpecial(name: String, category: String?): Boolean = info(name, category).special

    /** Не грузить программу передач для канала: скрытые (вручную, категорией, автоскрытием, PIN-ом) и «безпрограммные». */
    fun skipEpg(id: String, name: String, category: String?): Boolean {
        if (!skipEpgExtras) return false
        if (store.isChannelHidden(id) || store.isCategoryHidden(category) || isAutoHidden(id, name, category)) return true
        return info(name, category).epgPointless
    }
}
