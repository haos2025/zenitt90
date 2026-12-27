package com.platinum.ott.core

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Журнал ошибок приложения — то, что можно прочитать прямо на экране ТВ («Настройки → Обслуживание → Журнал ошибок»)
 * и не нужно вытаскивать через компьютер.
 *
 * Хранение: два текстовых файла в filesDir/app_log (app.log и app.1.log), по ~200 КБ каждый; когда основной
 * заполняется, он становится app.1.log, старый app.1.log удаляется — это кольцевой буфер примерно на 800–1500 записей.
 * Запись идёт в отдельном потоке и не тормозит ни плеер, ни интерфейс; только запись при аварии — синхронная
 * (процесс сразу после этого завершится).
 *
 * Секреты: каждое сообщение перед записью проходит через [maskSecrets] — логины/пароли в ссылках Xtream,
 * userinfo, токены и ключи в query закрываются «***». Хост и имя файла остаются: по ним видно, ЧТО именно не открылось.
 */
object AppLog {
    enum class Level(val mark: Char) {
        INFO('I'), WARN('W'), ERROR('E');
        companion object { fun of(c: Char) = entries.firstOrNull { it.mark == c } ?: INFO }
    }

    data class Entry(val time: Long, val level: Level, val tag: String, val message: String)

    private const val DIR_NAME = "app_log"
    private const val MAX_FILE_BYTES = 200_000L
    private const val MAX_MESSAGE_CHARS = 4_000
    private const val MAX_TRACE_LINES = 24

    @Volatile private var dir: File? = null
    private val lock = Any()
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "AppLog").apply { isDaemon = true } }

    fun init(context: Context) {
        if (dir == null) dir = File(context.applicationContext.filesDir, DIR_NAME).also { it.mkdirs() }
    }

    fun i(tag: String, message: String) = add(Level.INFO, tag, message, null, sync = false)
    fun w(tag: String, message: String, t: Throwable? = null) = add(Level.WARN, tag, message, t, sync = false)
    fun e(tag: String, message: String, t: Throwable? = null) = add(Level.ERROR, tag, message, t, sync = false)

    /** Для аварийного обработчика: пишет сразу, не через очередь. */
    fun crash(tag: String, message: String, t: Throwable?) = add(Level.ERROR, tag, message, t, sync = true)

    private fun add(level: Level, tag: String, message: String, t: Throwable?, sync: Boolean) {
        val d = dir ?: return
        val time = System.currentTimeMillis()
        val text = buildString {
            append(message)
            if (t != null) {
                append('\n').append(t.javaClass.name)
                t.message?.let { append(": ").append(it) }
                t.stackTrace.take(MAX_TRACE_LINES).forEach { append("\n    at ").append(it) }
                var c = t.cause
                var depth = 0
                while (c != null && depth < 3) {
                    append("\nПричина: ").append(c.javaClass.name)
                    c.message?.let { append(": ").append(it) }
                    c = c.cause; depth++
                }
            }
        }
        val line = encode(Entry(time, level, tag, maskSecrets(text).take(MAX_MESSAGE_CHARS)))
        val job = Runnable { runCatching { append(d, line) } }
        if (sync) job.run() else io.execute(job)
    }

    private fun append(d: File, line: String) = synchronized(lock) {
        d.mkdirs()
        val main = File(d, "app.log")
        if (main.length() > MAX_FILE_BYTES) {
            val old = File(d, "app.1.log")
            old.delete()
            main.renameTo(old)
        }
        File(d, "app.log").appendText(line + "\n")
    }

    /** Все записи, новые сверху (не более [limit]). Вызывать не из главного потока. */
    fun read(limit: Int = 600): List<Entry> {
        val d = dir ?: return emptyList()
        val out = ArrayList<Entry>()
        synchronized(lock) {
            for (name in listOf("app.1.log", "app.log")) {
                val f = File(d, name)
                if (!f.exists()) continue
                runCatching { f.forEachLine { l -> decode(l)?.let(out::add) } }
            }
        }
        out.sortByDescending { it.time }
        return if (out.size > limit) out.subList(0, limit).toList() else out
    }

    fun clear() {
        val d = dir ?: return
        synchronized(lock) {
            File(d, "app.log").delete()
            File(d, "app.1.log").delete()
        }
    }

    /** Текст для буфера обмена / файла: старые сверху, как обычный лог. */
    fun asText(entries: List<Entry>): String {
        val fmt = SimpleDateFormat("dd.MM HH:mm:ss", Locale.US)
        return entries.asReversed().joinToString("\n") { e ->
            "${fmt.format(Date(e.time))} ${e.level.mark}/${e.tag}: ${e.message}"
        }
    }

    /** Куда сохранён файл журнала: [shown] — путь для показа человеку, [publicFolder] — true, если это «Документы». */
    data class ExportResult(val shown: String, val publicFolder: Boolean)

    private const val EXPORT_NAME = "zenith_log.txt"
    private const val EXPORT_DIR = "Zenith"

    /**
     * Выгрузка журнала в файл. Сначала — в общую папку «Документы/Zenith» (её видят все файловые менеджеры и компьютер
     * по USB; Android 10+ — через MediaStore, разрешений не нужно). Если не вышло (старый Android без разрешения на
     * запись, нет общей памяти) — как раньше, в папку приложения Android/data/<пакет>/files (она закрыта для
     * файловых менеджеров, но видна по USB с компьютера).
     */
    fun export(context: Context): ExportResult? {
        // Шапка с размером и историей размера лежит в отдельном файле и не зависит от кольцевого буфера журнала:
        // что бы ни вытеснило записи, ответ на вопрос «почему вырос размер» в файле останется.
        val text = "Zenith OTT, журнал на ${SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.US).format(Date())}\n\n" +
            StorageMonitor.headerText(context) + asText(read(1000))
        exportToDocuments(context, text)?.let { return ExportResult(it, true) }
        return runCatching {
            val base = context.getExternalFilesDir(null) ?: return null
            File(base, EXPORT_NAME).writeText(text)
            ExportResult("Android/data/${context.packageName}/files/$EXPORT_NAME", false)
        }.getOrNull()
    }

    private fun exportToDocuments(context: Context, text: String): String? {
        return try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val collection = android.provider.MediaStore.Files.getContentUri("external")
                val relative = "${android.os.Environment.DIRECTORY_DOCUMENTS}/$EXPORT_DIR"
                // Если свой файл от прошлой выгрузки уже есть — перезаписываем его, а не плодим «zenith_log (1).txt».
                var uri: android.net.Uri? = null
                resolver.query(
                    collection, arrayOf(android.provider.MediaStore.MediaColumns._ID),
                    "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${android.provider.MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                    arrayOf(EXPORT_NAME, "$relative%"), null
                )?.use { c ->
                    if (c.moveToFirst()) uri = android.content.ContentUris.withAppendedId(collection, c.getLong(0))
                }
                if (uri == null) {
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, EXPORT_NAME)
                        put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                        put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, relative)
                    }
                    uri = resolver.insert(collection, values)
                }
                val target = uri ?: return null
                resolver.openOutputStream(target, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) } ?: return null
                "$relative/$EXPORT_NAME"
            } else {
                // Android 8–9: общая папка доступна только при разрешении на запись; без него просто уходим в запасной путь.
                val docs = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOCUMENTS)
                val dir = File(docs, EXPORT_DIR)
                if ((dir.isDirectory || dir.mkdirs()) && dir.canWrite()) {
                    File(dir, EXPORT_NAME).writeText(text)
                    "${android.os.Environment.DIRECTORY_DOCUMENTS}/$EXPORT_DIR/$EXPORT_NAME"
                } else null
            }
        } catch (_: Throwable) { null }
    }

    // ---- формат строки: время \t уровень \t тег \t сообщение (переводы строк и обратные слэши экранированы)

    private fun encode(e: Entry): String =
        "${e.time}\t${e.level.mark}\t${e.tag.replace('\t', ' ')}\t${esc(e.message)}"

    private fun decode(line: String): Entry? {
        val p = line.split('\t', limit = 4)
        if (p.size < 4) return null
        val t = p[0].toLongOrNull() ?: return null
        return Entry(t, Level.of(p[1].firstOrNull() ?: 'I'), p[2], unesc(p[3]))
    }

    private fun esc(s: String): String = buildString(s.length + 8) {
        for (c in s) when (c) {
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> {}
            '\t' -> append("\\t")
            else -> append(c)
        }
    }

    private fun unesc(s: String): String {
        if (s.indexOf('\\') < 0) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) { 'n' -> sb.append('\n'); 't' -> sb.append('\t'); else -> sb.append(s[i + 1]) }
                i += 2
            } else { sb.append(c); i++ }
        }
        return sb.toString()
    }

    // ---- маскирование секретов ------------------------------------------------------------------------------------

    private val urlRegex = Regex("""https?://[^\s"'<>()\[\]{}|\\^`]+""", RegexOption.IGNORE_CASE)
    private val secretKeys = setOf(
        "token", "access_token", "password", "pass", "pwd", "passwd", "key", "apikey", "api_key", "auth", "authorization",
        "secret", "username", "user", "login", "sign", "signature", "hash", "session", "sid", "code", "mac", "email", "uid"
    )
    // Сегменты пути, после которых идут логин и пароль Xtream: /live/логин/пароль/id.ts
    private val xtreamSections = setOf("live", "movie", "series", "timeshift", "streaming", "play", "hls", "hlsr", "vod")

    /** Закрывает секреты во всех ссылках внутри произвольного текста. */
    fun maskSecrets(text: String): String =
        if (!text.contains("http", ignoreCase = true)) text else urlRegex.replace(text) { maskUrl(it.value) }

    /** Ссылка без секретов: userinfo, логин/пароль Xtream в пути, токены в query закрыты «***». */
    fun maskUrl(url: String): String {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd < 0) return url
        val scheme = url.substring(0, schemeEnd + 3)
        var rest = url.substring(schemeEnd + 3)
        var fragment = ""
        rest.indexOf('#').let { if (it >= 0) { fragment = "#***"; rest = rest.substring(0, it) } }
        var query = ""
        rest.indexOf('?').let { if (it >= 0) { query = rest.substring(it + 1); rest = rest.substring(0, it) } }
        val slash = rest.indexOf('/')
        var authority = if (slash >= 0) rest.substring(0, slash) else rest
        val path = if (slash >= 0) rest.substring(slash) else ""
        if (authority.contains('@')) authority = "***@" + authority.substringAfterLast('@')

        val segs = path.split('/').toMutableList()   // первый элемент пустой (путь начинается с «/»)
        var i = 1
        while (i < segs.size) {
            val s = segs[i]
            if (s.lowercase() in xtreamSections && i + 3 < segs.size) {
                // два следующих сегмента — логин и пароль, если дальше есть ещё сегмент (id потока)
                segs[i + 1] = "***"; segs[i + 2] = "***"; i += 3; continue
            }
            if (s.length >= 20 && s.all { it.isLetterOrDigit() || it == '_' || it == '-' } && s.any { it.isDigit() }) segs[i] = "***"
            i++
        }
        val maskedQuery = if (query.isEmpty()) "" else "?" + query.split('&').joinToString("&") { kv ->
            val k = kv.substringBefore('=')
            if (kv.contains('=') && (k.lowercase() in secretKeys)) "$k=***" else kv
        }
        return scheme + authority + segs.joinToString("/") + maskedQuery + fragment
    }
}
