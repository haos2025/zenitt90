package com.platinum.ott.data.playlist

/**
 * Сопоставление каналов по НАЗВАНИЮ (для каналов без tvg-id или с tvg-id, которого нет в XMLTV).
 * Только точное совпадение после нормализации — сознательно без «похожих» названий:
 * неверная программа хуже, чем её отсутствие.
 *
 * Нормализация: нижний регистр, ё→е, скобки без «+N» вырезаются («(HD)», «[Orig]»),
 * знаки препинания → пробелы, граница буква/цифра разделяется («ТВ3» = «ТВ-3» = «ТВ 3»),
 * слова качества (hd, fhd, uhd, sd, 4k, hevc, orig) отбрасываются, «+2» (сдвиг часового
 * пояса) сохраняется — «Первый +2» это другой канал. Порядок слов не важен.
 */
object EpgNameMatcher {
    private val quality = setOf("hd", "fhd", "uhd", "sd", "4k", "hevc", "orig", "original", "hq", "lq")
    private val filler = setOf("канал", "channel")
    private val bracket = Regex("[\\(\\[][^\\)\\]]*[\\)\\]]")
    private val shift = Regex("\\+\\s?\\d+")
    private val boundary = Regex("(?<=\\p{L})(?=\\d)|(?<=\\d)(?=\\p{L})")

    private fun tokens(raw: String): List<String> {
        var s = raw.lowercase().replace('ё', 'е')
        s = bracket.replace(s) { m -> if (shift.containsMatchIn(m.value)) " " + shift.find(m.value)!!.value.replace(" ", "") + " " else " " }
        s = s.replace(Regex("[^\\p{L}\\p{N}+]+"), " ")
        s = boundary.replace(s, " ")
        // «+0» — это «без сдвига» («Россия 1 +0 (Элиста)» = «Россия 1»); сдвиги +1…+9 остаются отдельными каналами.
        return s.split(' ').filter { it.isNotBlank() && it !in quality && it != "+0" }
    }

    // Русские федеральные каналы в мировых списках (iptv-org) названы латиницей, а в программе передач — по-русски:
    // «Channel One Russia» ↔ «Первый канал». Точное сопоставление их не свяжет, поэтому для однозначных названий
    // есть таблица соответствий. Только то, что не спутать с каналами других стран («NTV», «TNT», «STS» сюда не входят).
    private val ALIAS_TABLE: List<Pair<List<String>, List<String>>> = listOf(
        listOf("Channel One Russia", "Channel 1 Russia", "Pervyj Kanal", "Pervy Kanal", "Perviy Kanal", "Pervyi Kanal", "First Channel Russia") to listOf("Первый канал", "Первый"),
        listOf("Rossiya 1", "Russia 1", "Rossija 1", "Russia-1", "Rossiya-1") to listOf("Россия 1", "Россия-1"),
        listOf("Rossiya 24", "Russia 24", "Rossija 24", "Russia-24") to listOf("Россия 24", "Россия-24"),
        listOf("Rossiya K", "Russia K", "Rossiya Kultura", "Russia Culture", "Russia-K") to listOf("Россия К", "Россия Культура", "Культура"),
        listOf("NTV Russia", "NTV Mir", "NTV-Mir") to listOf("НТВ", "НТВ Мир"),
        listOf("REN TV", "Ren-TV", "RenTV") to listOf("РЕН ТВ", "Рен ТВ"),
        listOf("Pyatnitsa", "Pjatnica", "Piatnitsa") to listOf("Пятница", "Пятница!"),
        listOf("TV Centr", "TV-Centr", "TVCentr", "TV Tsentr") to listOf("ТВ Центр", "ТВЦ"),
        listOf("Zvezda TV", "TV Zvezda") to listOf("Звезда"),
        listOf("Public Television of Russia") to listOf("ОТР"),
        listOf("Spas TV") to listOf("Спас"),
        listOf("Mir TV") to listOf("Мир"),
        listOf("Mir 24", "Mir24") to listOf("Мир 24"),
        listOf("Karusel", "Karusel TV") to listOf("Карусель"),
        listOf("Domashniy", "Domashnij", "Domashnii") to listOf("Домашний"),
        listOf("Muz TV", "Muz-TV", "MuzTV") to listOf("Муз-ТВ", "Муз ТВ"),
        listOf("RTR Planeta", "RTR-Planeta", "RTRPlaneta") to listOf("РТР Планета", "РТР-Планета"),
        listOf("Match TV") to listOf("Матч ТВ", "Матч!"),
        listOf("TV-3 Russia", "TV3 Russia") to listOf("ТВ-3", "ТВ3")
    )

    private val ALIASES: Map<String, List<String>> by lazy {
        val map = HashMap<String, List<String>>()
        for ((latin, cyrillic) in ALIAS_TABLE) {
            val target = cyrillic.flatMap { baseKeys(it) }.distinct()
            for (name in latin) for (k in baseKeys(name)) map[k] = target
        }
        map
    }

    /** Ключи для поиска: полный и (если осмысленный) без слов «канал»/«channel»; для известных русских каналов — ещё и русские. */
    fun keys(raw: String): List<String> {
        val base = baseKeys(raw)
        val extra = base.firstNotNullOfOrNull { ALIASES[it] } ?: return base
        return base + extra.filter { it !in base }
    }

    private fun baseKeys(raw: String): List<String> {
        val t = tokens(raw)
        if (t.isEmpty()) return emptyList()
        val full = t.sorted().joinToString(" ")
        val shortT = t.filter { it !in filler }
        val short = shortT.sorted().joinToString(" ")
        // Короткий ключ из одних цифр/1–2 символов («Канал 3» → «3») слишком неоднозначен.
        val ok = shortT.isNotEmpty() && short != full && short.length >= 3 && short.any { it.isLetter() }
        return if (ok) listOf(full, short) else listOf(full)
    }
}
