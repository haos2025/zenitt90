package com.platinum.ott.data.playlist

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import javax.xml.parsers.SAXParserFactory

/**
 * PROMPT_EPG.md, подзадача 3 — "channel" здесь СЫРОЙ id из XMLTV (значение
 * атрибута `channel=` у `<programme>`), НЕ ChannelEntity.id. По конвенции
 * XMLTV/M3U это и есть значение tvg-id/epg_channel_id — вызывающий код
 * (PlaylistSourceRepository) сам превращает его в "ch_tvg_<channelId>",
 * зная схему id из ChannelMatchingRepository.resolveChannelId(); этот
 * парсер сознательно не знает о ChannelEntity вообще — та же граница
 * ответственности, что у XtreamEpgProgram в XtreamEpgClient.kt.
 */
data class XmltvProgram(
    val channelId: String,
    val title: String,
    val description: String?,
    val category: String?,
    val startTimeMillis: Long,
    val endTimeMillis: Long
)

// "20240101203000 +0300" — 14 цифр даты/времени + необязательный offset
// (пробел перед ним тоже необязателен — на практике встречаются оба
// варианта). Без offset ДОПУЩЕНИЕ (честно, не проверено на реальном файле
// без таймзоны): считаем UTC — сам стандарт XMLTV этого не требует, но
// большинство реальных генераторов пишут offset всегда, случай без него
// на практике редкий.
//
// Разбор вручную, без SimpleDateFormat/TimeZone: раньше на КАЖДОЕ время (две штуки на программу, десятки тысяч
// программ) создавались SimpleDateFormat и TimeZone — секунды лишней работы и мусор в памяти на слабой приставке.
internal fun parseXmltvTimestamp(raw: String): Long? {
    val s = raw.trim()
    if (s.length < 14) return null
    for (i in 0 until 14) if (s[i] !in '0'..'9') return null
    fun two(i: Int) = (s[i] - '0') * 10 + (s[i + 1] - '0')
    val year = (s[0] - '0') * 1000 + (s[1] - '0') * 100 + (s[2] - '0') * 10 + (s[3] - '0')
    val month = two(4); val day = two(6); val hour = two(8); val minute = two(10); val second = two(12)
    if (month !in 1..12 || day !in 1..31 || hour > 23 || minute > 59 || second > 59) return null
    var offsetSeconds = 0L
    var i = 14
    while (i < s.length && s[i].isWhitespace()) i++
    if (i < s.length) {
        if (s.length - i != 5) return null
        val sign = when (s[i]) { '+' -> 1L; '-' -> -1L; else -> return null }
        for (k in i + 1 until i + 5) if (s[k] !in '0'..'9') return null
        val oh = (s[i + 1] - '0') * 10 + (s[i + 2] - '0')
        val om = (s[i + 3] - '0') * 10 + (s[i + 4] - '0')
        offsetSeconds = sign * (oh * 3600L + om * 60L)
    }
    val epochSeconds = daysFromCivil(year, month, day) * 86_400L + hour * 3_600L + minute * 60L + second - offsetSeconds
    return epochSeconds * 1000L
}

/** Число суток от 1970-01-01 до даты по григорианскому календарю (алгоритм Говарда Хиннанта). */
private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
    val y = if (month <= 2) year - 1 else year
    val era = (if (y >= 0) y else y - 399) / 400
    val yoe = y - era * 400
    val doy = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era.toLong() * 146_097L + doe - 719_468L
}

/**
 * Сведения о разборе файла для журнала EPG: сколько передач в файле всего, до какого времени заканчивается
 * программа наших каналов (файл «устарел», если это время уже прошло) и чем оборвался разбор, если оборвался.
 */
class XmltvParseStats {
    @Volatile var programmesSeen: Int = 0
    @Volatile var latestEndMillis: Long = 0L
    @Volatile var error: Throwable? = null
}

/**
 * SAX, не DOM (см. PROMPT_EPG.md, п.4/подзадача 3) — XMLTV-файлы бывают на
 * десятки МБ (опыт с Xiaomi TV Stick 4K/Amlogic S905Y4, см. NEXT_STEPS.md),
 * загрузка всего документа в память как дерево DOM на таком устройстве
 * рискует уронить приложение. Обработчик фильтрует по скользящему окну
 * ПРЯМО ПРИ РАЗБОРЕ (endElement "programme") — программа, которая в окно
 * не попадает или не распарсилась, не попадает даже во временный список
 * result, не то что в БД. Итоговый список — это уже отфильтрованный
 * результат, на порядки меньше исходного файла (типичная панель — не
 * тысячи одновременно идущих окон на все каналы сразу).
 *
 * `<channel>`-блоки (с display-name/icon) СОЗНАТЕЛЬНО не разбираются —
 * сопоставление с ChannelEntity идёт по tvg-id/epg_channel_id (уже
 * решено в подзадачах 1-2), название канала из XMLTV самим Channel не
 * нужно, разбор этих блоков был бы чистой тратой времени/памяти.
 */
object XmltvSaxParser {
    fun parse(
        input: InputStream,
        windowStartMillis: Long,
        windowEndMillis: Long,
        // Фильтр по каналу XMLTV: false — программы этого канала отбрасываются сразу при разборе
        // (не попадают в память). null — брать все. Решение кэшируется на канал.
        accept: ((channelId: String) -> Boolean)? = null,
        onChannelName: ((channelId: String, displayName: String) -> Unit)? = null,
        // <icon src="..."/> внутри <channel> — логотип канала (используется, когда в плейлисте tvg-logo нет).
        onChannelIcon: ((channelId: String, src: String) -> Unit)? = null,
        stats: XmltvParseStats? = null
    ): List<XmltvProgram> {
        val result = mutableListOf<XmltvProgram>()
        val factory = SAXParserFactory.newInstance()
        disableExternalEntitiesQuietly(factory)
        val parser = factory.newSAXParser()
        try {
            parser.parse(input, XmltvHandler(windowStartMillis, windowEndMillis, accept, onChannelName, onChannelIcon, stats) { result.add(it) })
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Файл оборвался или в нём битый символ: всё, что разобрано ДО места сбоя, остаётся (раньше терялось целиком,
            // и канал «не получал программу», хотя 90% файла прочитано). Сбой в самом начале — как и раньше, ошибка.
            if (result.isEmpty()) throw e
            stats?.error = e
        }
        return result
    }

    // Защита от XXE (внешние DTD/entity — чужой XML с чужой панели, не наш
    // формат). try/catch на каждую фичу отдельно и по имени: встроенный на
    // Android SAX-парсер (Expat-based, не Xerces) может не знать имена
    // фич из Xerces-мира ("disallow-doctype-decl" и т.п.) и выбросить
    // SAXNotRecognizedException — не фатально, Expat и так не тянет
    // внешние DTD по сети сам по себе (в отличие от Xerces на JVM), это
    // явное включение проверки — просто defense in depth, а не единственная линия защиты.
    private fun disableExternalEntitiesQuietly(factory: SAXParserFactory) {
        val features = listOf(
            "http://apache.org/xml/features/disallow-doctype-decl" to true,
            "http://xml.org/sax/features/external-general-entities" to false,
            "http://xml.org/sax/features/external-parameter-entities" to false
        )
        for ((name, value) in features) {
            try {
                factory.setFeature(name, value)
            } catch (_: Exception) {
                // см. комментарий выше — не критично, если конкретный
                // движок эту фичу не знает.
            }
        }
    }
}

private class XmltvHandler(
    private val windowStartMillis: Long,
    private val windowEndMillis: Long,
    private val accept: ((String) -> Boolean)?,
    private val onChannelName: ((String, String) -> Unit)?,
    private val onChannelIcon: ((String, String) -> Unit)?,
    private val stats: XmltvParseStats?,
    private val onProgramme: (XmltvProgram) -> Unit
) : DefaultHandler() {
    private var inProgramme = false
    // true — программа чужого (не нашего) канала: тексты не читаем, в результат не кладём.
    private var skipProgramme = false
    private val acceptCache = HashMap<String, Boolean>()
    private var currentChannelDef: String? = null
    private var channel: String? = null
    private var startMillis: Long? = null
    private var endMillis: Long? = null
    private var title: String? = null
    private var description: String? = null
    private var category: String? = null

    // Общий буфер для title/desc/category — они у <programme> идут по
    // очереди, не вложены друг в друга, так что один StringBuilder на все
    // три безопасен: currentTextTarget обнуляется на endElement каждого
    // из них до старта следующего.
    private val textBuffer = StringBuilder()
    private var currentTextTarget: StringBuilder? = null

    override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
        when (qName) {
            "channel" -> currentChannelDef = attributes.getValue("id")
            "display-name" -> if (currentChannelDef != null && onChannelName != null) startCapturing()
            "icon" -> {
                val id = currentChannelDef
                val src = attributes.getValue("src")
                if (id != null && !src.isNullOrBlank()) onChannelIcon?.invoke(id, src.trim())
            }
            "programme" -> {
                inProgramme = true
                if (stats != null) stats.programmesSeen++
                channel = attributes.getValue("channel")
                skipProgramme = accept != null && channel.let { id ->
                    id == null || !acceptCache.getOrPut(id) { accept.invoke(id) }
                }
                // Время чужих каналов не разбираем вовсе — программа всё равно отбрасывается.
                startMillis = if (skipProgramme) null else attributes.getValue("start")?.let(::parseXmltvTimestamp)
                endMillis = if (skipProgramme) null else attributes.getValue("stop")?.let(::parseXmltvTimestamp)
                title = null; description = null; category = null
            }
            // Берём только ПЕРВЫЙ <title>/<desc>/<category> — реальные
            // XMLTV-файлы нередко несут несколько штук на разных lang=
            // (ДОПУЩЕНИЕ, честно: без выбора по предпочитаемому языку,
            // это отдельное расширение, не архитектурное решение).
            "title" -> if (inProgramme && !skipProgramme && title == null) startCapturing()
            "desc" -> if (inProgramme && !skipProgramme && description == null) startCapturing()
            "category" -> if (inProgramme && !skipProgramme && category == null) startCapturing()
        }
    }

    private fun startCapturing() {
        textBuffer.setLength(0)
        currentTextTarget = textBuffer
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        currentTextTarget?.append(ch, start, length)
    }

    override fun endElement(uri: String?, localName: String?, qName: String) {
        when (qName) {
            "channel" -> currentChannelDef = null
            "display-name" -> {
                val id = currentChannelDef
                if (id != null && onChannelName != null) { capturedTextOrNull()?.let { onChannelName.invoke(id, it) }; currentTextTarget = null }
            }
            "title" -> if (inProgramme && !skipProgramme && title == null) { title = capturedTextOrNull(); currentTextTarget = null }
            "desc" -> if (inProgramme && !skipProgramme && description == null) { description = capturedTextOrNull()?.take(600); currentTextTarget = null }
            "category" -> if (inProgramme && !skipProgramme && category == null) { category = capturedTextOrNull(); currentTextTarget = null }
            "programme" -> {
                inProgramme = false
                val ch = channel; val start = startMillis; val end = endMillis; val t = title
                if (stats != null && !skipProgramme && end != null && end > stats.latestEndMillis) stats.latestEndMillis = end
                // Фильтр окна прямо здесь — суть "потокового" разбора:
                // то, что вне скользящего окна или не распарсилось,
                // отбрасывается сразу, не попадая даже во временный
                // список результата.
                if (!skipProgramme && ch != null && start != null && end != null && t != null && end > windowStartMillis && start < windowEndMillis) {
                    onProgramme(XmltvProgram(ch, t, description, category, start, end))
                }
                channel = null; startMillis = null; endMillis = null; title = null; description = null; category = null
            }
        }
    }

    private fun capturedTextOrNull(): String? = textBuffer.toString().trim().ifBlank { null }
}
