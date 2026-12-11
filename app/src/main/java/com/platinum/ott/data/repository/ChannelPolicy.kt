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
        "runway", "подиум", "lingerie", "белье", "luxury"
    )
    private val FASHION_TOKENS = setOf("ftv", "models", "model")
    private val BLOGGER_STEMS = listOf(
        "blog", "блог", "vlog", "влог", "youtube", "ютуб", "ютьюб", "стример", "streamer", "twitch", "tiktok", "тикток",
        "influenc", "инфлюенс", "creator"
    )
    private val MUSIC_STEMS = listOf(
        "муз", "music", "mtv", "vh1", "mezzo", "stingray", "clubbing", "клип", "радио", "radio", "concert", "концерт",
        "karaoke", "караоке", "hip hop", "hip-hop", "jazz", "lounge", "шансон", "schlager", "шлагер", "europa plus", "европа плюс", "ру тв", "ru tv", "ру.тв", "ru.tv"
    )
    private val MUSIC_TOKENS = setOf("trace", "rap", "rock", "dance", "disco", "fm", "chart", "clip", "clips")
    // Природа без речи: камин, аквариум, релакс, пейзажи. Документальные («BBC Earth», «Nat Geo», «Love Nature») сюда
    // не входят — у них есть закадровая речь на чужом языке, они скрываются как обычные нерусские.
    private val NATURE_STEMS = listOf(
        "fireplace", "камин", "aquarium", "аквариум", "relax", "релакс", "ambient", "landscape", "пейзаж", "scenic", "webcam", "веб-камер", "вебкамер"
    )

    /** Основа должна начинаться с начала слова: «nature» не находится в «signature», «pop» — в «laptop». */
    private fun containsStem(text: String, stem: String): Boolean {
        var i = text.indexOf(stem)
        while (i >= 0) {
            if (i == 0 || !text[i - 1].isLetterOrDigit()) return true
            i = text.indexOf(stem, i + 1)
        }
        return false
    }

    /** Фраза целиком: перед ней и после неё не буква/цифра («tv rain» не находится в «tv rainbow», «russia 1» — в «russia 10»). */
    private fun containsPhrase(text: String, phrase: String): Boolean {
        var i = text.indexOf(phrase)
        while (i >= 0) {
            val end = i + phrase.length
            if ((i == 0 || !text[i - 1].isLetterOrDigit()) && (end >= text.length || !text[end].isLetterOrDigit())) return true
            i = text.indexOf(phrase, i + 1)
        }
        return false
    }

    private fun has(text: String, toks: Set<String>, stems: List<String>, tokenList: Set<String>): Boolean =
        stems.any { containsStem(text, it) } || toks.any { it in tokenList }

    // «Adult Swim», «Adult Animation», «Pop Adult» (жанр музыки) — не 18+.
    private val NOT_ADULT = Regex("adult[ -](swim|animation|contemporary|education|learning)|(pop|hits|rock|urban) adult")

    /** Тема по названию и категории; null — обычный канал. Порядок важен: сначала самое «особое». */
    fun theme(name: String?, category: String?): ChannelTheme? {
        val text = " " + norm(name) + " | " + norm(category) + " "
        val toks = tokens(text)
        val adultText = NOT_ADULT.replace(text, " ")
        if (ChannelCategorizer.isAdultCategory(category) || has(adultText, tokens(adultText), ADULT_STEMS, ADULT_TOKENS)) return ChannelTheme.ADULT
        if (has(text, toks, FASHION_STEMS, FASHION_TOKENS)) return ChannelTheme.FASHION
        if (has(text, toks, BLOGGER_STEMS, emptySet())) return ChannelTheme.BLOGGER
        if (has(text, toks, MUSIC_STEMS, MUSIC_TOKENS)) return ChannelTheme.MUSIC
        if (has(text, toks, NATURE_STEMS, emptySet())) return ChannelTheme.NATURE
        return null
    }

    /** Попадает ли канал в умную категорию «Особые»: 18+, мода, блогеры и подобное. */
    fun isSpecial(theme: ChannelTheme?): Boolean = theme == ChannelTheme.ADULT || theme == ChannelTheme.FASHION || theme == ChannelTheme.BLOGGER

    // ---------- язык ----------

    private val RU_MARKERS = setOf(
        "ru", "rus", "russian", "рус", "русский", "русская", "русское", "multi", "mlt", "dub", "дубляж", "многоязычный", "bilingual",
        // Транслитерация: «TV Mana Russkiy», «Russkoe Radio».
        "russkiy", "russkij", "russkii", "russkoe", "russkaya", "russkoye", "russkie"
    )
    // Русскоязычные вещатели, которые вещают и за границей (в мировых списках у них код чужой страны в tvg-id).
    // Названия латиницей; только однозначные — «NTV», «TNT», «STS», «Match» есть и у других стран, их здесь нет.
    private val RU_BROADCASTER_PHRASES = listOf(
        "rossiya", "rossija", "rossiia", "russia 1", "russia 24", "russia k", "russia-1", "russia-24", "russia-k",
        "pervyj kanal", "pervy kanal", "perviy kanal", "pervyi kanal", "pervyy kanal", "channel one russia", "channel 1 russia",
        "first channel russia", "first channel worldwide", "channel one worldwide",
        "ntv mir", "ntv-mir", "ntvmir", "ntv russia", "rtr planeta", "rtr-planeta", "rtrplaneta",
        "ren tv", "rentv", "pyatnitsa", "pjatnica", "piatnitsa", "tv centr", "tv-centr", "tvcentr", "muz tv", "muz-tv", "muztv",
        "karusel", "domashniy", "domashnij", "domashnii", "mir 24", "mir24", "sts love", "sts kids", "ctc love", "ctc kids",
        "tnt4", "tnt music", "tnt premier", "tnt-premier", "rtvi", "current time tv", "tv rain", "dozhd", "israel plus", "9 kanal",
        "first baltic channel", "pervyj baltijskij", "pervyi baltiiskii", "nostalgia tv russia", "russian musicbox", "shanson tv"
    )
    private val RU_CATEGORY_STEMS = listOf("росси", "russia", "русск", "russian", "россия")

    // Слова категорий/названий → код страны. Короткие слова сверяются целиком (токен), длинные — по вхождению.
    private val COUNTRY_STEMS: List<Pair<String, String>> = listOf(
        "германи" to "DE", "немецк" to "DE", "germany" to "DE", "deutsch" to "DE", "german" to "DE",
        "украин" to "UA", "україн" to "UA", "ukrain" to "UA", "македон" to "MK", "эмират" to "AE", "emirat" to "AE", "abu dhabi" to "AE", "dubai" to "AE", "дубай" to "AE", "канад" to "CA", "canada" to "CA", "австрал" to "AU", "australia" to "AU", "мексик" to "MX", "mexic" to "MX", "аргентин" to "AR", "argentin" to "AR", "египет" to "EG", "egypt" to "EG", "саудов" to "SA", "swiss" to "CH", "швейцар" to "CH", "австри" to "AT", "austria" to "AT", "бельги" to "BE", "belgi" to "BE", "ирланд" to "IE", "ireland" to "IE", "кипр" to "CY", "словак" to "SK", "словен" to "SI", "босни" to "BA", "черногор" to "ME", "монгол" to "MN", "польш" to "PL", "польск" to "PL", "poland" to "PL", "polsk" to "PL", "polish" to "PL",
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
    // Страны с кириллицей, но не русским языком: «БНТ 1 BG», «РТС 1 RS», «Інтер UA».
    private val CYRILLIC_FOREIGN = setOf("UA", "BG", "RS", "MK", "BA", "ME", "MN")
    private val COUNTRY_TOKENS = mapOf("uk" to "UK", "usa" to "US", "de" to "DE", "ua" to "UA", "tr" to "TR", "pl" to "PL", "оаэ" to "AE", "uae" to "AE", "сша" to "US")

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

    /** Страна и «фид» из tvg-id вида «Name.cc@Feed» (список iptv-org): «DW.de@Russian» → страна DE, фид «russian». */
    class TvgParts(val country: String?, val feed: String?)

    private val TVG_ID = Regex("^[^.@\\s]+(?:\\.[^.@\\s]+)*\\.([A-Za-z]{2})(?:@([^@\\s]+))?$")
    // Двухбуквенные «домены», которые чаще встречаются как не-страны.
    private val NOT_COUNTRY = setOf("TV", "FM", "CC", "WS")
    private val COUNTRY_CODES: Set<String> = (
        "AD AE AF AG AL AM AO AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BM BN BO BR BS BT BW BY BZ CA CD CF CG CH CI CK CL CM CN CO CR CU CV CW CY CZ " +
        "DE DJ DK DM DO DZ EC EE EG ER ES ET FI FJ FK FO FR GA GB GD GE GF GH GI GL GM GN GP GQ GR GT GU GW GY HK HN HR HT HU ID IE IL IM IN IQ IR IS IT JE JM JO JP " +
        "KE KG KH KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV MA MC MD ME MG MK ML MM MN MO MQ MR MT MU MV MW MX MY MZ NA NC NE NG NI NL NO NP NZ OM " +
        "PA PE PF PG PH PK PL PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SI SK SL SM SN SO SR SS SV SY SZ TC TD TG TH TJ TL TM TN TR TT TW TZ " +
        "UA UG UK US UY UZ VA VC VE VG VI VN VU WF XK YE YT ZA ZM ZW " +
        "AI AQ BL BQ BV CX EH GG GS HM IO LY MF MH MP MS NF NR NU PM PN SH SJ SX TF TK TO UM"
        ).split(' ').toSet()
    private val RU_FEEDS = setOf("russian", "russia", "rus")

    /**
     * Разбор id канала из плейлиста с tvg-id («ch_tvg_<tvg-id>»). null — id другого вида или в нём нет кода страны
     * (тогда язык определяется по названию и категории, как раньше).
     */
    fun tvgParts(channelId: String?): TvgParts? {
        val id = channelId ?: return null
        if (!id.startsWith("ch_tvg_")) return null
        val m = TVG_ID.find(id.substring(7)) ?: return null
        val cc = m.groupValues[1].uppercase()
        val feed = m.groupValues[2].ifEmpty { null }?.lowercase()
        val country = cc.takeIf { it in COUNTRY_CODES && it !in NOT_COUNTRY }
        if (country == null && feed == null) return null
        return TvgParts(country, feed)
    }

    fun language(name: String?, category: String?, keep: Set<String>, tvg: TvgParts? = null): Lang {
        val n = norm(name)
        val c = norm(category)
        val nameTokens = tokens(n)
        // 1. Явная пометка русскоязычного/многоязычного канала.
        if (nameTokens.any { it in RU_MARKERS } || RU_CATEGORY_STEMS.any { c.contains(it) } || tvg?.feed?.let { it in RU_FEEDS } == true) return Lang.RUSSIAN
        val nameWithSpaces = " $n"
        if (RU_BROADCASTER_PHRASES.any { containsPhrase(nameWithSpaces, it) }) return Lang.RUSSIAN
        val raw = name.orEmpty()
        // 2. Чужая письменность.
        if (raw.any { isForeignScript(it) }) return Lang.FOREIGN
        // 3. Буквы национальных кириллиц.
        if (n.any { it in "їєґ" }) return if ("UA" in keep) Lang.RUSSIAN else Lang.FOREIGN
        if (n.any { it == 'ў' }) return if ("BY" in keep) Lang.RUSSIAN else Lang.FOREIGN
        if (n.any { it in "әғқңөұүһ" }) return if ("KZ" in keep) Lang.RUSSIAN else Lang.FOREIGN
        val suffix = ChannelNameParts.parse(raw).country
        val country = suffix ?: tvg?.country ?: countryOf(c)
        // 4. Кириллица: русский, кроме украинских по стране.
        if (n.any { it in 'а'..'я' }) {
            return if (country != null && country in CYRILLIC_FOREIGN && country !in keep) Lang.FOREIGN else Lang.RUSSIAN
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

    private val RU_LANGUAGE_TAGS = setOf("russian", "rus", "ru", "русский", "russkiy")

    /** Язык из tvg-language («Russian», «English;Russian») содержит русский. */
    fun isRussianLanguageTag(tag: String?): Boolean {
        if (tag.isNullOrBlank()) return false
        return norm(tag).split(';', ',', '/', '|', ' ').any { it.trim() in RU_LANGUAGE_TAGS }
    }

    // ---------- EPG ----------

    private val BRACKET_TAGS = Regex("\\[[^\\]]*\\]")
    private val NO_EPG_MARKERS = listOf(
        "24/7", "24x7", "24х7", "24/24", "тест", "test", "резерв", "reserve", "backup", "webcam", "веб-камер", "вебкамер", "радио", "radio"
    )

    /** Нет смысла грузить программу: 18+, мода, блогеры, природа/«камин», радио, 24/7-петли, тестовые и резервные. */
    fun epgPointless(name: String?, category: String?, theme: ChannelTheme?): Boolean {
        if (theme == ChannelTheme.ADULT || theme == ChannelTheme.FASHION || theme == ChannelTheme.BLOGGER || theme == ChannelTheme.NATURE) return true
        // «[Not 24/7]» значит «НЕ круглосуточный» — это обычный канал с программой, а не 24/7-петля.
        val text = norm(BRACKET_TAGS.replace(name.orEmpty(), " ")) + " | " + norm(category)
        return NO_EPG_MARKERS.any { text.contains(it) }
    }
}

/**
 * Личный список «Особые» — каналы 18+, моды и подобные, которые пользователь выбирает сам (долгое нажатие / меню
 * канала). Хранится в отдельном файле настроек, поэтому доступен и экранам, и [ChannelPolicy].
 */
class SpecialChannelsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun ids(): Set<String> = prefs.getStringSet(KEY, emptySet()).orEmpty().toSet()

    /** Добавляет/убирает канал и возвращает новый набор. */
    fun toggle(id: String): Set<String> {
        val cur = ids()
        val next = if (id in cur) cur - id else cur + id
        prefs.edit().putStringSet(KEY, next).apply()
        return next
    }

    companion object {
        const val FILE = "special_channels"
        const val KEY = "ids"
    }
}

/**
 * Политика каналов: автоскрытие нерусских и пропуск EPG для лишних каналов.
 * Видимость вычисляется на лету (в базу скрытых записи не пишутся) — поэтому ручное «показать канал» /
 * «показать категорию» (запись-решение в [HiddenChannelsStore]) всегда сильнее автоскрытия, а выключение
 * переключателя сразу возвращает все каналы. Каналы из личного списка «Особые» автоскрытием не трогаются.
 */
class ChannelPolicy(context: Context, private val store: HiddenChannelsStore) {
    private val prefs = context.getSharedPreferences("channel_policy", Context.MODE_PRIVATE)
    /** Каналы доверенных источников и с языком Russian: автоскрытие их не трогает. */
    val trusted = TrustedChannelsStore(context)
    private val specialPrefs = context.applicationContext.getSharedPreferences(SpecialChannelsStore.FILE, Context.MODE_PRIVATE)
    @Volatile private var specialIds: Set<String> = specialPrefs.getStringSet(SpecialChannelsStore.KEY, emptySet()).orEmpty().toSet()
    // Слушатель хранится в поле: SharedPreferences держит на него только слабую ссылку.
    private val specialListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
        if (key == SpecialChannelsStore.KEY) specialIds = sp.getStringSet(SpecialChannelsStore.KEY, emptySet()).orEmpty().toSet()
    }
    init { specialPrefs.registerOnSharedPreferenceChangeListener(specialListener) }

    @Volatile var autoHideForeign: Boolean = prefs.getBoolean("auto_hide_foreign", true)
        set(v) { field = v; prefs.edit().putBoolean("auto_hide_foreign", v).apply() }
    /** Казахстан, Беларусь и Киргизия не считаются «нерусскими»: там русский — обычный язык эфира. */
    @Volatile var keepNeighbors: Boolean = prefs.getBoolean("keep_neighbors", true)
        set(v) { field = v; cache.clear(); prefs.edit().putBoolean("keep_neighbors", v).apply() }
    @Volatile var skipEpgExtras: Boolean = prefs.getBoolean("skip_epg_extras", true)
        set(v) { field = v; prefs.edit().putBoolean("skip_epg_extras", v).apply() }
    /**
     * Скрывать ли музыкальные/радио-каналы других стран. По умолчанию выключено (как и было): музыка понятна без языка.
     * Для больших мировых плейлистов (сотни музыкальных каналов) можно включить.
     */
    @Volatile var hideForeignMusic: Boolean = prefs.getBoolean("hide_foreign_music", false)
        set(v) { field = v; cache.clear(); prefs.edit().putBoolean("hide_foreign_music", v).apply() }

    private class Info(val autoHide: Boolean, val epgPointless: Boolean)
    private val cache = ConcurrentHashMap<String, Info>()

    private fun keep(): Set<String> = if (keepNeighbors) setOf("RU", "KZ", "BY", "KG") else setOf("RU")

    private fun info(id: String, name: String, category: String?): Info {
        val tvg = ChannelClassifier.tvgParts(id)
        val key = name + "\u0000" + category.orEmpty() + "\u0000" + (tvg?.country ?: "") + "@" + (tvg?.feed ?: "")
        return cache.getOrPut(key) { computeInfo(name, category, tvg) }
    }

    private fun computeInfo(name: String, category: String?, tvg: ChannelClassifier.TvgParts?): Info {
        val theme = ChannelClassifier.theme(name, category)
        val lang = ChannelClassifier.language(name, category, keep(), tvg)
        return Info(
            autoHide = lang == ChannelClassifier.Lang.FOREIGN &&
                (theme == null || (hideForeignMusic && theme == ChannelTheme.MUSIC)),
            epgPointless = ChannelClassifier.epgPointless(name, category, theme)
        )
    }

    /** Скрыт ли канал автоматически как нерусский (ручное решение пользователя и список «Особые» отменяют автоскрытие). */
    fun isAutoHidden(id: String, name: String, category: String?): Boolean {
        if (!autoHideForeign) return false
        if (id in specialIds || trusted.contains(id) || store.hasChannelDecision(id) || store.hasCategoryDecision(category)) return false
        return info(id, name, category).autoHide
    }

    /** Не грузить программу передач для канала: скрытые (вручную, категорией, автоскрытием, PIN-ом), «Особые» и «безпрограммные». */
    fun skipEpg(id: String, name: String, category: String?): Boolean {
        if (!skipEpgExtras) return false
        if (id in specialIds) return true
        if (store.isChannelHidden(id) || store.isCategoryHidden(category) || isAutoHidden(id, name, category)) return true
        return info(id, name, category).epgPointless
    }
}
