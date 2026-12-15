package com.platinum.ott.data.playlist

import com.platinum.ott.data.local.entity.PlaylistMovieEntity

/**
 * Парсер M3U-плейлиста в список PlaylistMovieEntity. Формат — построчный
 * текстовый стандарт: строка "#EXTINF:-1 tvg-logo="..." group-title="...",Название"
 * затем следующей непустой строкой — сама ссылка на поток.
 *
 * ФИКС (аудит): id раньше строился как "m3u_" + порядковый индекс —
 * стабилен только пока провайдер не переупорядочит плейлист; при
 * переупорядочивании избранное/история, привязанные к старому id,
 * переставали находить совпадение. Теперь id — стабильный хэш от tvg-id
 * (если он есть — это как раз штатный атрибут именно для устойчивого
 * опознания канала/записи, см. комментарий ниже про дедуп) либо, если
 * tvg-id нет, от связки "название+URL" — то и другое не меняется от
 * перестановки строк в файле. Коллизия хэша теоретически возможна (как и
 * везде в проекте, где используется String.hashCode() — см. также
 * SeriesUpdateWorker), но крайне маловероятна при реальном размере
 * плейлиста одного пользователя.
 *
 * ДОБАВЛЕНО: между #EXTINF и URL многие реальные плейлисты (особенно
 * русскоязычные, проверено на реальном примере) вставляют
 * "#EXTVLCOPT:http-user-agent=..."/"http-referrer=..." — конкретный канал
 * без ЭТОГО заголовка отдаёт 404/403 от источника, общий User-Agent на все
 * каналы сразу это не покрывает. Раньше эти строки просто пропускались
 * как обычные комментарии — теперь читаются и сохраняются на канал.
 *
 * ДОБАВЛЕНО (PROMPT_IPTV_FOUNDATION.md): tvg-id тоже раньше не читался,
 * хотя это стандартный M3U-атрибут именно для различения одинаковых по
 * названию каналов разных регионов или, наоборот, надёжного опознания
 * одного и того же канала у разных провайдеров — без него дедуп каналов
 * между несколькими источниками по одному лишь названию небезопасен.
 */
/**
 * Запись плейлиста + подсказки для классификатора (EntryClassifier), которые
 * НЕ хранятся в БД (PlaylistMovieEntity не расширяем — см. план 07, п. 4.2).
 * durationSec: число из "#EXTINF:<сек>" (-1/0 у живого эфира), null — не удалось прочитать.
 * rawGroup: group-title как в файле (null, если не задан) — у entity.genre в этом случае "Мой плейлист".
 */
data class ParsedEntry(
    val entity: PlaylistMovieEntity,
    val durationSec: Int?,
    val rawGroup: String?,
    // tvg-language из #EXTINF («Russian», «Russian;English»), если источник его указывает; в БД не хранится.
    val language: String? = null
)

object M3uPlaylistParser {
    private val DURATION_REGEX = Regex("^#EXTINF:\\s*(-?\\d+(?:\\.\\d+)?)")
    private val YEAR_REGEX = Regex("\\((\\d{4})\\)")
    private val ATTR_REGEX = Regex("(tvg-id|tvg-logo|group-title|catchup|catchup-days|catchup-source|tvg-chno|tvg-language)=\"([^\"]*)\"")
    // Логотип: в «живых» плейлистах встречаются tvg-logo='..' (одинарные кавычки), tvg-logo=http://.. (без кавычек)
    // и просто logo="..". ATTR_REGEX знает только двойные кавычки, поэтому такие логотипы терялись.
    private val LOGO_REGEX = Regex("(?<![\\w-])(?:tvg-logo|logo)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\",]+))", RegexOption.IGNORE_CASE)
    private fun extractLogo(line: String): String? {
        for (m in LOGO_REGEX.findAll(line)) {
            val v = (m.groups[1]?.value ?: m.groups[2]?.value ?: m.groups[3]?.value)?.trim().orEmpty()
            if (v.isNotEmpty()) return v
        }
        return null
    }
    private val VLCOPT_REGEX = Regex("#EXTVLCOPT:(http-user-agent|http-referrer)=(.*)", RegexOption.IGNORE_CASE)
    // PROMPT_EPG.md, подзадача 2 — стандартный атрибут шапки плейлиста
    // (строка "#EXTM3U url-tvg="http://...""), не строки #EXTINF, поэтому
    // отдельный regex и отдельная функция ниже, а не добавление в ATTR_REGEX.
    // url-tvg / x-tvg-url, кавычки двойные или одинарные, значение может быть списком через запятую.
    private val URL_TVG_REGEX = Regex("(?:url-tvg|x-tvg-url)\\s*=\\s*[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)
    // У M3U, в отличие от Xtream, нет структурированного API сериалов —
    // единственный источник "это серия N сезона M" — сам текст названия.
    // Это ЭВРИСТИКА, не гарантия: сработает на "Шоу S01E02", не сработает
    // на "Шоу 1 сезон 2 серия" или нестандартных форматах провайдера.
    private val EPISODE_REGEX = Regex("S(\\d{1,2})E(\\d{1,3})", RegexOption.IGNORE_CASE)
    // См. комментарий у вычисления catchupDays в parse() ниже.
    private const val DEFAULT_CATCHUP_DAYS_WHEN_UNSPECIFIED = 1

    fun parse(raw: String): List<PlaylistMovieEntity> = parseEntries(raw).map { it.entity }

    /** Тот же id для того же ключа; другой ключ с тем же хэшем получает суффикс «_1», «_2»… */
    private fun uniqueId(base: String, key: String, owners: HashMap<String, String>): String {
        var id = base
        var n = 0
        while (true) {
            val owner = owners[id]
            if (owner == null) { owners[id] = key; return id }
            if (owner == key) return id
            n++
            id = base + "_" + n
        }
    }

    fun parseEntries(raw: String): List<ParsedEntry> = parseEntries(java.io.StringReader(raw))

    /** Потоковый разбор файла построчно: большой плейлист (десятки МБ) не держится в памяти строкой и списком строк. */
    fun parseEntries(file: java.io.File): List<ParsedEntry> = openReader(file).use { parseEntries(it) }

    /** Файл читается построчно; сжатый (.gz) — через распаковку на лету. */
    private fun openReader(file: java.io.File): java.io.BufferedReader =
        if (file.name.endsWith(".gz")) java.util.zip.GZIPInputStream(file.inputStream(), 64 * 1024).bufferedReader() else file.bufferedReader()

    fun parseEntries(input: java.io.Reader): List<ParsedEntry> {
        val reader = input as? java.io.BufferedReader ?: java.io.BufferedReader(input, 64 * 1024)
        val result = mutableListOf<ParsedEntry>()
        // id записи — 32-битный хэш ключа; на десятках тысяч записей случайные совпадения неизбежны, а REPLACE молча
        // затирал бы одну запись другой. Запись с тем же ключом (дубль плейлиста) по-прежнему получает тот же id.
        val idOwners = HashMap<String, String>()
        while (true) {
            val line = (reader.readLine() ?: break).trim()
            if (line.startsWith("#EXTINF")) {
                val attrs = ATTR_REGEX.findAll(line).associate { it.groupValues[1] to it.groupValues[2] }
                val title = line.substringAfterLast(",", "").trim().ifBlank { "Без названия" }
                val year = YEAR_REGEX.find(title)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val episodeMatch = EPISODE_REGEX.find(title)
                val seasonNumber = episodeMatch?.groupValues?.get(1)?.toIntOrNull()
                val episodeNumber = episodeMatch?.groupValues?.get(2)?.toIntOrNull()
                // seriesId — не ID из какого-то реестра (M3U его не даёт),
                // а название БЕЗ SxxEyy-части, нормализованное — чтобы у
                // "Шоу S01E01" и "Шоу S01E02" совпал ключ группировки.
                // Название сериала — текст ДО SxxEyy (хвост после номера серии, например
                // "- Big Buck Bunny 360p", у каждой серии свой и не должен попадать в ключ).
                val showName = if (episodeMatch != null) title.substring(0, episodeMatch.range.first).trim().trim('-', '—', '–', ':', ' ') else ""
                val seriesKey = showName.ifBlank { title.replace(EPISODE_REGEX, "").trim().trim('-', '—', '–', ' ') }
                val seriesId = if (seasonNumber != null) "m3u_series_" + seriesKey.lowercase() else null
                // Раньше здесь был trimEnd(...) — чистил лишний "- "/"— "
                // только с конца, а после удаления кода серии (S1E1 и т.п.)
                // из НАЧАЛА строки остаётся ведущее тире. trim(chars) чистит
                // с обеих сторон.
                val seriesTitle = if (seasonNumber != null) seriesKey else null

                // PROMPT_EPG.md, подзадача 5 — catchup-days="N" однозначен;
                // просто catchup="default"/"shift"/"append" БЕЗ catchup-days
                // тоже реально встречается (провайдер поддерживает архив, но
                // не пишет срок явно). ДОПУЩЕНИЕ (честно, не проверено на
                // реальном плейлисте без catchup-days): в этом случае берём
                // консервативный DEFAULT_CATCHUP_DAYS_WHEN_UNSPECIFIED, а не
                // считаем, что архива нет вообще — это не единственно
                // возможная трактовка, если окажется не так, поправить
                // только эту константу.
                val catchupAttr = attrs["catchup"]?.ifBlank { null }
                val catchupDaysAttr = attrs["catchup-days"]?.toIntOrNull()
                val catchupDays = when {
                    catchupDaysAttr != null && catchupDaysAttr > 0 -> catchupDaysAttr
                    catchupAttr != null -> DEFAULT_CATCHUP_DAYS_WHEN_UNSPECIFIED
                    else -> null
                }
                val catchupTemplate = attrs["catchup-source"]?.ifBlank { null }
                val channelNumber = attrs["tvg-chno"]?.toIntOrNull()

                // Между #EXTINF и URL могут быть #EXTVLCOPT (заголовки для
                // этого конкретного канала) и другие строки-комментарии —
                // собираем первые, пропускаем вторые, пока не дойдём до URL.
                var userAgent: String? = null
                var referrer: String? = null
                var url: String? = null
                while (true) {
                    val next = reader.readLine() ?: break
                    val trimmed = next.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                        val vlcMatch = VLCOPT_REGEX.find(trimmed)
                        if (vlcMatch != null) {
                            val (key, value) = vlcMatch.destructured
                            if (key.equals("http-user-agent", ignoreCase = true)) userAgent = value.trim()
                            if (key.equals("http-referrer", ignoreCase = true)) referrer = value.trim()
                        }
                        continue
                    }
                    url = trimmed
                    break
                }

                if (!url.isNullOrBlank()) {
                    val tvgId = attrs["tvg-id"]?.ifBlank { null }
                    // ФИКС (аудит): стабильный id вместо "m3u_$index" — см.
                    // комментарий в KDoc файла выше.
                    val stableKey = tvgId ?: "$title|$url"
                    val durationSec = DURATION_REGEX.find(line)?.groupValues?.get(1)?.toDoubleOrNull()?.toInt()
                    val rawGroup = attrs["group-title"]?.ifBlank { null }
                    result.add(ParsedEntry(
                        durationSec = durationSec,
                        rawGroup = rawGroup,
                        language = attrs["tvg-language"]?.ifBlank { null },
                        entity = PlaylistMovieEntity(
                            id = uniqueId("m3u_" + stableKey.hashCode().toUInt().toString(16), stableKey, idOwners),
                            title = title,
                            year = year,
                            poster = extractLogo(line),
                            genre = attrs["group-title"]?.ifBlank { null } ?: "Мой плейлист",
                            streamUrl = url,
                            userAgent = userAgent,
                            referrer = referrer,
                            seriesId = seriesId,
                            seriesTitle = seriesTitle,
                            seasonNumber = seasonNumber,
                            episodeNumber = episodeNumber,
                            tvgId = tvgId,
                            catchupDays = catchupDays,
                            catchupTemplate = catchupTemplate,
                            channelNumber = channelNumber
                        )
                    ))
                }
            }
        }
        return result
    }

    /**
     * Достаёт "url-tvg=" из шапки плейлиста (первая строка "#EXTM3U ...",
     * если она вообще есть — не все плейлисты её пишут). Не часть parse()
     * намеренно: это метаданные ИСТОЧНИКА целиком (PlaylistSourceEntity.epgUrl),
     * а не какой-то отдельной записи — вызывается один раз на refresh(),
     * не по одной на каждый канал, как ATTR_REGEX внутри цикла выше.
     *
     * ДОПУЩЕНИЕ (не проверено на реальном плейлисте с несколькими url-tvg
     * через запятую — такой вариант тоже встречается в дикой природе):
     * берём только первый адрес. Мульти-источник XMLTV на один плейлист —
     * не тема этой подзадачи, если реально понадобится, это отдельное
     * расширение парсинга, не архитектурное решение.
     */
    /** То же, для файла: читает только начало (шапка «#EXTM3U …» стоит в первых строках). */
    fun parseEpgUrl(file: java.io.File): String? = openReader(file).use { r ->
        val head = StringBuilder()
        var n = 0
        while (n < 20) {
            val l = r.readLine() ?: break
            if (l.trim().startsWith("#EXTM3U")) { head.append(l); break }
            n++
        }
        parseEpgUrl(head.toString())
    }

    fun parseEpgUrl(raw: String): String? {
        val headerLine = raw.lineSequence().firstOrNull { it.trim().startsWith("#EXTM3U") } ?: return null
        // Несколько адресов через запятую — храним строкой как есть (в т.ч. из нескольких
        // атрибутов), разбирает на отдельные адреса parseEpgUrls().
        val all = URL_TVG_REGEX.findAll(headerLine).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()
        return all.joinToString(",").ifBlank { null }
    }

    /** Разбивает значение epgUrl (возможно список через запятую/пробел) на отдельные http(s)-адреса. */
    fun parseEpgUrls(value: String?): List<String> =
        value.orEmpty().split(',', ' ', ';').map { it.trim() }.filter { it.startsWith("http", ignoreCase = true) }.distinct()
}
