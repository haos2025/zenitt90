package com.platinum.ott.data.repository

/**
 * Разбор названия канала из плейлиста без tvg-id: «Россия 1 HD 50», «Первый канал +6»,
 * «Россия 1 +0 (Элиста)», «Sky Sports F1 HD 50 UK».
 *
 * Выделяет:
 *  - качество (HD / FHD / 4K / SD, пометки orig / HDR и «50»/«60» кадров) — оно НЕ делает канал другим
 *    каналом, это варианты одного и того же;
 *  - страну из двухбуквенного суффикса («… DE», «… UA»);
 *  - регион (город в скобках) и сдвиг по времени («+2») — это РАЗНЫЕ каналы, в ключ склейки они входят.
 *
 * [mergeKey] одинаков у всех вариантов одного канала. Чистая логика без Android.
 */
data class ChannelNameInfo(
    /** Название без пометок качества — для показа и для id канала. */
    val baseName: String,
    /** Ключ склейки вариантов одного канала. */
    val mergeKey: String,
    /** "4K" | "FHD" | "HD" | "SD" | null. */
    val quality: String?,
    val isOrig: Boolean,
    val isHdr: Boolean,
    /** Меньше — предпочтительнее как вариант по умолчанию (см. [ChannelNameParts.parse]). */
    val qualityRank: Int,
    /** Код страны из суффикса названия или null. */
    val country: String?,
    /** Город/область из скобок или null. */
    val region: String?,
    /** Сдвиг по времени вида «+2» или null. */
    val shift: String?
) {
    /** Короткая метка качества для значка: «FHD», «HD orig», «4K HDR»; null — в названии пометок не было. */
    val qualityLabel: String?
        get() {
            val parts = ArrayList<String>(3)
            quality?.let { parts.add(it) }
            if (isHdr) parts.add("HDR")
            if (isOrig) parts.add("orig")
            return parts.joinToString(" ").ifEmpty { null }
        }
}

object ChannelNameParts {
    private val QUALITY_WORDS = setOf("hd", "fhd", "uhd", "sd", "4k", "8k", "hdr", "hevc", "h265", "h264", "orig", "original")
    private val FPS_WORDS = setOf("50", "60")
    private val RESOLUTION = Regex("\\d{3,4}[pi]", RegexOption.IGNORE_CASE)
    // Служебные пометки списков iptv-org: «не круглосуточный», «ограничен по региону» — к названию канала не относятся.
    private val SERVICE_TAGS = Regex("\\[\\s*(?:not\\s*24\\s*/\\s*7|geo[- ]?blocked|geo[- ]?restricted)\\s*]", RegexOption.IGNORE_CASE)
    private val SHIFT = Regex("\\+\\d{1,2}(?![\\p{L}\\p{Nd}])")
    private val PARENS = Regex("\\(([^)]*)\\)")
    private val COUNTRY_SUFFIX = Regex("\\s([A-Z]{2})$")
    private val WHITESPACE = Regex("\\s+")

    // Пометки в скобках, которые не являются регионом.
    private val NOT_REGION = setOf(
        "триколор", "tricolor", "tricolour", "резерв", "резервный", "backup", "reserve", "mirror", "зеркало",
        "test", "тест", "multi", "dub", "eng", "rus", "orig", "original", "hevc", "hdr"
    )

    private val COUNTRIES: Map<String, String> = mapOf(
        "DE" to "Германия", "UA" to "Украина", "ES" to "Испания", "PL" to "Польша", "UK" to "Великобритания",
        "SE" to "Швеция", "AM" to "Армения", "IN" to "Индия", "FR" to "Франция", "IT" to "Италия",
        "PT" to "Португалия", "LT" to "Литва", "LV" to "Латвия", "HR" to "Хорватия", "EE" to "Эстония",
        "US" to "США", "GR" to "Греция", "BG" to "Болгария", "TR" to "Турция", "NL" to "Нидерланды",
        "RO" to "Румыния", "RS" to "Сербия", "CZ" to "Чехия", "SK" to "Словакия", "HU" to "Венгрия",
        "AT" to "Австрия", "CH" to "Швейцария", "BE" to "Бельгия", "DK" to "Дания", "NO" to "Норвегия",
        "FI" to "Финляндия", "IL" to "Израиль", "AE" to "ОАЭ", "PK" to "Пакистан", "TJ" to "Таджикистан",
        "KZ" to "Казахстан", "BY" to "Беларусь", "MD" to "Молдова", "GE" to "Грузия", "AZ" to "Азербайджан",
        "UZ" to "Узбекистан", "KG" to "Киргизия", "KR" to "Корея", "JP" to "Япония", "CN" to "Китай",
        "BR" to "Бразилия", "MX" to "Мексика", "AR" to "Аргентина", "CA" to "Канада", "AU" to "Австралия",
        "IE" to "Ирландия", "SI" to "Словения", "BA" to "Босния", "MK" to "Македония", "AL" to "Албания",
        "CY" to "Кипр", "MT" to "Мальта", "LU" to "Люксембург", "IS" to "Исландия", "EG" to "Египет",
        "SA" to "Саудовская Аравия", "IR" to "Иран", "IQ" to "Ирак", "MA" to "Марокко", "DZ" to "Алжир",
        "TN" to "Тунис", "LB" to "Ливан", "TH" to "Таиланд", "VN" to "Вьетнам", "ID" to "Индонезия",
        "PH" to "Филиппины", "MY" to "Малайзия", "SG" to "Сингапур", "BD" to "Бангладеш", "LK" to "Шри-Ланка",
        "NP" to "Непал", "AF" to "Афганистан", "RU" to "Россия"
    )

    /** Русское название страны по коду («DE» → «Германия») или null. */
    fun countryName(code: String?): String? = code?.let { COUNTRIES[it.uppercase()] }

    private fun hasCyrillic(s: String): Boolean = s.any { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' }

    // Разбор названия — чистая функция, а регулярные выражения в нём дорогие: при каждой сборке списка каналов он
    // вызывался для каждого потока каждого канала. Результаты запоминаются (неизменяемые объекты, общие для всех потоков).
    private val parseCache = java.util.concurrent.ConcurrentHashMap<String, ChannelNameInfo>()
    private const val PARSE_CACHE_MAX = 60_000

    fun parse(name: String): ChannelNameInfo {
        parseCache[name]?.let { return it }
        val info = parseUncached(name)
        if (parseCache.size >= PARSE_CACHE_MAX) parseCache.clear()
        parseCache[name] = info
        return info
    }

    private fun parseUncached(name: String): ChannelNameInfo {
        val raw = SERVICE_TAGS.replace(name, " ").replace(WHITESPACE, " ").trim().ifEmpty { name.trim() }
        val kept = ArrayList<String>()
        var quality: String? = null
        var orig = false
        var hdr = false
        var afterQuality = false
        for (token in raw.split(WHITESPACE)) {
            if (token.isEmpty()) continue
            val t = token.lowercase().trim('(', ')', ',', ';')
            if (t in QUALITY_WORDS || RESOLUTION.matches(t)) {
                afterQuality = true
                when (t) {
                    "4k", "uhd", "8k", "2160p" -> quality = "4K"
                    "fhd", "1080p", "1080i" -> if (quality != "4K") quality = "FHD"
                    "hd", "720p" -> if (quality == null) quality = "HD"
                    "sd", "576p", "480p", "576i", "480i" -> if (quality == null) quality = "SD"
                    "orig", "original" -> orig = true
                    "hdr" -> hdr = true
                }
                continue
            }
            if (afterQuality && t in FPS_WORDS) { afterQuality = false; continue }
            afterQuality = false
            kept.add(token)
        }
        var base = kept.joinToString(" ").trim()
        if (base.isEmpty()) base = raw

        val country = COUNTRY_SUFFIX.find(base)?.groupValues?.get(1)?.takeIf { it in COUNTRIES }
        val shift = SHIFT.find(base)?.value
        var region: String? = null
        for (m in PARENS.findAll(base)) {
            val p = m.groupValues[1].trim()
            val pl = p.lowercase()
            if (p.length < 4 || pl in NOT_REGION || pl in QUALITY_WORDS || p.all { it.isDigit() || it == '+' || it == '-' }) continue
            // «(RU)», «(UA)» — это страна, а не регион.
            if (p.all { it in 'A'..'Z' } && p.length <= 3) continue
            // Названия латиницей из мировых списков: «(Sweden)», «(United States)» — страна, а не регион канала.
            // Прежнее поведение сохранено для названий с кириллицей («Россия 1 (Элиста)»).
            if (!hasCyrillic(p) && !hasCyrillic(base)) continue
            region = p
            break
        }

        val key = StringBuilder()
        for (ch in base.lowercase().replace('ё', 'е').replace("+", " plus ")) {
            if (ch.isLetterOrDigit()) key.append(ch)
        }
        val rank = when {
            quality == "4K" -> 5
            quality == "SD" -> 6
            orig -> 3
            quality == "HD" -> 0
            quality == "FHD" -> 1
            else -> 2
        }
        return ChannelNameInfo(
            baseName = base,
            mergeKey = key.toString().ifEmpty { raw.lowercase() },
            quality = quality, isOrig = orig, isHdr = hdr, qualityRank = rank,
            country = country, region = region, shift = shift
        )
    }
}
