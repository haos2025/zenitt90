package com.platinum.ott.data.repository

/**
 * Категория канала для плейлистов, где группы провайдера — это не жанры, а «качество»
 * («HD», «HD Orig», «4K») или свалка («другие»).
 *
 *  1. Региональные версии («+0 (Элиста)») и сдвиги по времени («+2») → «Регионы».
 *  2. Группа провайдера, похожая на настоящую категорию («кино», «спорт», «взрослые»…) — остаётся как есть.
 *  3. Для «технических» групп (HD, HD Orig, 4K, другие…): иностранные каналы → страна («Германия»),
 *     остальные — по ключевым словам в названии (спорт, кино, музыка, новости, детям, познавательные…),
 *     общероссийские эфирные → «Эфирные»; что не опознано — «Другие».
 *
 * Чистая логика без Android.
 */
object ChannelCategorizer {
    const val REGIONS = "Регионы"
    const val FEDERAL = "Эфирные"
    const val OTHER = "Другие"
    const val ADULT = "Взрослые"

    // Группы, которые описывают качество или «всё подряд», а не жанр.
    private val TECHNICAL_GROUPS = setOf(
        "hd", "fhd", "uhd", "sd", "4k", "8k", "hd orig", "orig", "original", "hevc",
        "другие", "прочие", "разное", "other", "others", "misc", "all", "все", "без категории", "uncategorized", "undefined"
    )

    private val ADULT_MARKERS = listOf("взросл", "adult", "xxx", "18+", "эрот", "erotic")

    // Общероссийские эфирные каналы: сравниваются по точному ключу названия (см. ChannelNameInfo.mergeKey).
    private val FEDERAL_KEYS = setOf(
        "первыйканал", "россия1", "россияк", "россиякультура", "нтв", "пятыйканал", "отр", "твцентр", "твц",
        "рентв", "стс", "домашний", "тв3", "пятница", "звезда", "мир", "тнт", "че", "ю", "спас"
    )

    private val ADULT_WORDS = listOf("xxx", "porn", " sex ", "erotic", "эрот", "секс", "playboy", "hustler", "brazzers", "18+")
    private val SPORT = listOf(
        "матч", "спорт", "sport", "football", "футбол", "хоккей", "hockey", "khl", "кхл", "бокс", "boxing", "ufc", "mma",
        "формула", "formula", "eurosport", "extreme", "экстрим", "fight", "бойц", "nhl", "nba", "tennis", "теннис", "golf", "racing", "motor"
    )
    private val NEWS = listOf(
        "news", "новост", "рбк", "rbc", "euronews", "вести", "cnn", "al jazeera", "aljazeera", "россия 24", "москва 24",
        "мир 24", "инфо", "info", "rt ", "рт "
    )
    private val KIDS = listOf(
        "детск", "детям", "детей", "дети", "kids", "kid ", "cartoon", "мульт", "nick", "disney", "карусель", "baby", "малыш", "boomerang", "junior", " jr"
    )
    private val MUSIC = listOf(
        "муз", "music", "mtv", "hits", " rap", "rock", "fresh", "радио", "radio", "ру.тв", "ru.tv", "dance", "disco", "jazz",
        "шансон", "clubbing", "vh1", "bridge", " pop", "lounge"
    )
    private val MOVIES = listOf(
        "кино", "kino", "film", "фильм", "cinema", "movie", "сериал", "serial", "детектив", "premiere", "hollywood", "cine",
        "драма", "horror", "ужас", "триллер", "мелодрам", "romance", "comedy", "комеди", "камеди"
    )
    private val KNOWLEDGE = listOf(
        "history", "истори", "discovery", "nature", "природ", "planet", "планета", "nat geo", "national geographic", "нацгео",
        "travel", "путешеств", "animal", "животн", "science", "наук", "познават", "docu", "документ", "wildlife", "охота",
        "рыбалк", "fishing", "hunting", "outdoor", "explor", "техно", "авто", "education", "образован", "cooking", "кухн", "food"
    )
    private val ENTERTAINMENT = listOf(
        "развлек", "entertain", "юмор", "lifestyle", "fashion", "шоу", "show", "gurman", "reality", "реалити", "game", "игр"
    )

    /** Взрослая ли категория (по названию): «Взрослые», «Adult», «XXX», «18+», «Эротика». */
    fun isAdultCategory(name: String?): Boolean {
        val n = name?.lowercase() ?: return false
        return ADULT_MARKERS.any { n.contains(it) }
    }

    /**
     * Составные группы списков iptv-org («Movies;Series», «Animation;Kids») — несколько категорий через «;».
     * В интерфейсе это сотни лишних разделов, поэтому берём первую настоящую. Группы с кириллицей не трогаем.
     */
    private fun simplifyGroup(group: String?): String? {
        if (group == null || ';' !in group || group.any { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' }) return group
        val parts = group.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        return parts.firstOrNull { !isTechnical(it) } ?: parts.firstOrNull() ?: group
    }

    private fun isTechnical(group: String?): Boolean {
        val g = group?.trim()?.lowercase().orEmpty()
        return g.isEmpty() || g in TECHNICAL_GROUPS
    }

    /**
     * [providerGroups] — группы провайдера всех вариантов канала (у склеенных дублей их может быть несколько),
     * [info] — разбор названия. Возвращает название категории; null — оставить как есть/не задавать.
     */
    fun categoryFor(providerGroups: List<String?>, info: ChannelNameInfo, known: Map<String, String> = emptyMap()): String? {
        // Если у провайдера уже есть такая категория («кино», «спорт»…) — берём её написание, чтобы не
        // получилось двух разделов «кино» и «Кино».
        fun c(name: String): String = known[name.lowercase()] ?: name
        // Взрослые группы не трогаем ни при каких условиях — по ним скрывается раздел.
        providerGroups.firstOrNull { g -> g != null && ADULT_MARKERS.any { g.lowercase().contains(it) } }
            ?.let { return it.trim() }

        if (info.region != null || info.shift != null) return c(REGIONS)

        providerGroups.firstOrNull { !it.isNullOrBlank() && !isTechnical(simplifyGroup(it)) }?.let { g -> simplifyGroup(g)?.trim()?.let { return it } }

        // Дальше — только «технические» группы: определяем по названию.
        val name = " " + info.baseName.lowercase().replace('ё', 'е') + " "
        if (ADULT_WORDS.any { name.contains(it) }) return c(ADULT)
        if (info.country != null && info.country != "RU") ChannelNameParts.countryName(info.country)?.let { return c(it) }
        if (info.mergeKey in FEDERAL_KEYS) return c(FEDERAL)
        return when {
            SPORT.any { name.contains(it) } -> c("Спорт")
            NEWS.any { name.contains(it) } -> c("Новости")
            KIDS.any { name.contains(it) } -> c("Детям")
            MUSIC.any { name.contains(it) } -> c("Музыка")
            MOVIES.any { name.contains(it) } -> c("Кино")
            KNOWLEDGE.any { name.contains(it) } -> c("Познавательные")
            ENTERTAINMENT.any { name.contains(it) } -> c("Развлекательные")
            else -> c(OTHER)
        }
    }
}
