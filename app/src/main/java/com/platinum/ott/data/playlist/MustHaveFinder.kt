package com.platinum.ott.data.playlist

/**
 * Поиск «обязательных» каналов (Россия 1, Рен ТВ) в чужих плейлистах. Из каждого найденного списка берутся только
 * записи нужных каналов, из них собирается маленький M3U — он подключается как обычный источник
 * (см. PlaylistSourceRepository.ensureMustHaveChannels). Чистая логика без Android.
 */
object MustHaveFinder {
    class Target(val title: String, val keys: Set<String>, val tvgId: String)

    val TARGETS = listOf(
        Target("Россия 1", setOf("россия1", "russia1", "rossiya1", "rossiia1"), "Russia1.ru"),
        Target("Рен ТВ", setOf("рентв", "rentv"), "RENTV.ru")
    )

    /** Где искать (по порядку). Первые два — списки Free-TV и «сырые» потоки iptv-org (в них больше, чем в проверенных). */
    val CANDIDATE_LISTS = listOf(
        "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8",
        "https://raw.githubusercontent.com/iptv-org/iptv/master/streams/ru.m3u",
        "https://iptv-org.github.io/iptv/languages/rus.m3u",
        "https://iptv-org.github.io/iptv/countries/ru.m3u",
        "https://iptv-org.github.io/iptv/index.m3u"
    )

    const val PER_CHANNEL_LIMIT = 6

    /** Название → ключ: без скобок («(576p)»), HD/SD и любых знаков; «Russia-1 +1» не совпадёт с «Россия 1». */
    fun key(name: String): String {
        var n = name.lowercase()
        n = n.replace(Regex("\\([^)]*\\)|\\[[^]]*]"), " ")
        n = n.replace(Regex("(?<![a-z0-9])(hd|fhd|uhd|sd|hevc|4k)(?![a-z0-9])"), " ")
        return n.filter { it.isLetterOrDigit() }
    }

    fun targetOf(name: String): Target? {
        val k = key(name)
        return TARGETS.firstOrNull { k in it.keys }
    }

    class Hit(val target: Target, val logo: String?, val extraLines: List<String>, val url: String)

    /** Разбирает один плейлист и возвращает совпавшие записи (не больше [limitLeft] на канал). */
    fun scan(body: String, limitLeft: MutableMap<String, Int>): List<Hit> {
        val out = ArrayList<Hit>()
        val lines = body.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (!line.startsWith("#EXTINF")) { i++; continue }
            val name = line.substringAfterLast(',', "").trim()
            val extras = ArrayList<String>()
            var j = i + 1
            while (j < lines.size && lines[j].startsWith("#")) {
                if (lines[j].startsWith("#EXTVLCOPT") || lines[j].startsWith("#EXTHTTP")) extras += lines[j]
                j++
            }
            val url = lines.getOrNull(j)
            val target = targetOf(name)
            if (target != null && url != null && (url.startsWith("http://") || url.startsWith("https://"))) {
                val left = limitLeft[target.title] ?: PER_CHANNEL_LIMIT
                if (left > 0) {
                    val logo = Regex("tvg-logo=\"([^\"]*)\"").find(line)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
                    out += Hit(target, logo, extras, url)
                    limitLeft[target.title] = left - 1
                }
            }
            i = j + 1
        }
        return out
    }

    /** Собирает итоговый M3U из найденного (одинаковые ссылки отбрасываются). */
    fun buildM3u(hits: List<Hit>): String {
        val sb = StringBuilder("#EXTM3U\n")
        val seen = HashSet<String>()
        for (h in hits) {
            if (!seen.add(h.url)) continue
            sb.append("#EXTINF:-1 tvg-id=\"").append(h.target.tvgId).append("\" tvg-name=\"").append(h.target.title).append('"')
            if (h.logo != null) sb.append(" tvg-logo=\"").append(h.logo).append('"')
            sb.append(" group-title=\"Россия\",").append(h.target.title).append('\n')
            h.extraLines.forEach { sb.append(it).append('\n') }
            sb.append(h.url).append('\n')
        }
        return sb.toString()
    }
}
