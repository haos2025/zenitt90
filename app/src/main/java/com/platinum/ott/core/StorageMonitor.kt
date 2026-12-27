package com.platinum.ott.core

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Единое место, где видно, из чего складывается «Размер приложения» в настройках Android и почему он растёт.
 *
 * Зачем отдельно от журнала: журнал — кольцевой буфер на ~1000 записей, и строки размера вытеснялись другими записями.
 * Здесь история замеров лежит в своём маленьком файле (filesDir/app_log/size_history.tsv, последние [MAX_HISTORY] строк)
 * и ВСЕГДА попадает в шапку выгруженного журнала ([headerText]), что бы ни происходило в самом журнале.
 *
 * Что меряем (всё, из чего Android складывает размер):
 *  — по данным Android (StorageStats): «приложение» (APK + скомпилированный системой код), «данные», «кеш»;
 *  — APK, нативные библиотеки, папка oat (код, который система компилирует САМА после перезагрузок и обновлений —
 *    это главная причина «растёт после перезагрузки стика», приложение на неё не влияет);
 *  — база и её журнал WAL, files/, cache/, code_cache/, внешние папки приложения;
 *  — самые тяжёлые файлы и подпапки.
 * Замеры пишутся при запуске, при уходе в фон и по расписанию (раз в 6 ч из фоновой очистки). Каждый замер сравнивается
 * с предыдущим, и рост от 1 МБ записывается в журнал одной строкой «Рост размера» с указанием, ЧТО выросло.
 */
object StorageMonitor {
    private const val HISTORY_FILE = "size_history.tsv"
    private const val MAX_HISTORY = 80
    private const val MIN_GAP_MS = 10 * 60 * 1000L   // не чаще раза в 10 минут (кроме запуска)
    private const val CACHE_SOFT_LIMIT = 96L * 1024 * 1024   // cache/ без постеров (их ограничивает Coil)

    @Volatile private var lastRecordAt = 0L

    private class Row(
        val time: Long, val trigger: String,
        val app: Long, val data: Long, val cache: Long,       // по данным Android; -1 — недоступно
        val apk: Long, val libs: Long, val oat: Long,
        val db: Long, val wal: Long, val files: Long, val cacheDir: Long, val codeCache: Long, val external: Long
    ) {
        fun encode() = listOf(time, trigger, app, data, cache, apk, libs, oat, db, wal, files, cacheDir, codeCache, external)
            .joinToString("\t")

        companion object {
            fun decode(line: String): Row? {
                val p = line.split('\t')
                if (p.size < 14) return null
                val n = LongArray(14)
                for (i in 0 until 14) {
                    if (i == 1) continue
                    n[i] = p[i].toLongOrNull() ?: return null
                }
                return Row(n[0], p[1], n[2], n[3], n[4], n[5], n[6], n[7], n[8], n[9], n[10], n[11], n[12], n[13])
            }
        }
    }

    private fun mb(bytes: Long): String =
        if (bytes < 0) "?" else String.format(Locale.US, "%.1f МБ", bytes / 1048576.0)

    private fun signedMb(bytes: Long): String =
        (if (bytes >= 0) "+" else "−") + String.format(Locale.US, "%.1f МБ", kotlin.math.abs(bytes) / 1048576.0)

    private fun dirSize(f: File): Long {
        if (!f.exists()) return 0L
        if (f.isFile) return f.length()
        var sum = 0L
        for (c in f.listFiles().orEmpty()) {
            // Символические ссылки не обходим: иначе можно уйти в чужую папку или зациклиться.
            if (runCatching { java.nio.file.Files.isSymbolicLink(c.toPath()) }.getOrDefault(false)) continue
            sum += dirSize(c)
        }
        return sum
    }

    private fun historyFile(context: Context) = File(File(context.filesDir, "app_log").also { it.mkdirs() }, HISTORY_FILE)

    private fun androidStats(context: Context): android.app.usage.StorageStats? = runCatching {
        val manager = context.getSystemService(Context.STORAGE_STATS_SERVICE) as android.app.usage.StorageStatsManager
        manager.queryStatsForUid(android.os.storage.StorageManager.UUID_DEFAULT, android.os.Process.myUid())
    }.getOrNull()

    private fun measure(context: Context, trigger: String): Row {
        val info = context.applicationInfo
        val apk = (listOf(info.sourceDir) + info.splitSourceDirs.orEmpty()).sumOf { File(it).length() }
        val libs = dirSize(File(info.nativeLibraryDir))
        val oat = File(info.sourceDir).parentFile?.let { dirSize(File(it, "oat")) } ?: 0L
        val stats = androidStats(context)
        val dbFile = context.getDatabasePath("zenith.db")
        val db = dbFile.length()
        // WAL и SHM — отдельные файлы рядом с базой.
        val wal = File(dbFile.path + "-wal").length() + File(dbFile.path + "-shm").length()
        val external = dirSize(context.getExternalFilesDir(null) ?: File("/nonexistent")) +
            dirSize(context.externalCacheDir ?: File("/nonexistent"))
        return Row(
            time = System.currentTimeMillis(), trigger = trigger,
            app = stats?.appBytes ?: -1L,
            data = stats?.let { (it.dataBytes - it.cacheBytes).coerceAtLeast(0L) } ?: -1L,
            cache = stats?.cacheBytes ?: -1L,
            apk = apk, libs = libs, oat = oat,
            db = db, wal = wal,
            files = dirSize(context.filesDir), cacheDir = dirSize(context.cacheDir),
            codeCache = dirSize(context.codeCacheDir), external = external
        )
    }

    private fun readHistory(context: Context): List<Row> = runCatching {
        historyFile(context).readLines().mapNotNull { Row.decode(it) }
    }.getOrDefault(emptyList())

    private fun writeHistory(context: Context, rows: List<Row>) {
        runCatching { historyFile(context).writeText(rows.takeLast(MAX_HISTORY).joinToString("\n") { it.encode() } + "\n") }
    }

    /**
     * Делает замер, дописывает в историю и, если размер вырос, пишет в журнал, что именно. Вызывать не из главного потока.
     * [force] — игнорировать ограничение «не чаще раза в 10 минут» (запуск приложения).
     */
    @Synchronized
    fun record(context: Context, trigger: String, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastRecordAt < MIN_GAP_MS) return
        lastRecordAt = now
        runCatching {
            val row = measure(context, trigger)
            val history = readHistory(context)
            val prev = history.lastOrNull()
            writeHistory(context, history + row)
            if (prev == null) {
                AppLog.i("Размер", "Первый замер ($trigger): приложение ${mb(row.app)}, данные ${mb(row.data)}, кеш ${mb(row.cache)}")
            } else {
                growthLine(prev, row)?.let { (isBig, text) -> if (isBig) AppLog.w("Размер", text) else AppLog.i("Размер", text) }
            }
        }
    }

    /** Строка о росте: пара (крупный ли рост, текст) или null, если изменение меньше 1 МБ. */
    private fun growthLine(prev: Row, cur: Row): Pair<Boolean, String>? {
        if (prev.app < 0 || cur.app < 0) return null
        val total = (cur.app + cur.data + cur.cache) - (prev.app + prev.data + prev.cache)
        if (kotlin.math.abs(total) < 1024 * 1024L) return null
        val parts = ArrayList<String>()
        fun add(name: String, d: Long) { if (kotlin.math.abs(d) >= 512 * 1024L) parts += "$name ${signedMb(d)}" }
        // «Приложение» по Android растёт без изменения APK и библиотек только за счёт кода, скомпилированного системой.
        val dApp = cur.app - prev.app
        val dCode = dApp - (cur.apk - prev.apk) - (cur.libs - prev.libs)
        add("код, скомпилированный системой (oat)", if (cur.oat != prev.oat) cur.oat - prev.oat else dCode)
        add("данные приложения", cur.data - prev.data)
        add("кеш", cur.cache - prev.cache)
        add("база", cur.db - prev.db)
        add("журнал WAL", cur.wal - prev.wal)
        add("папка files", cur.files - prev.files)
        add("папка cache", cur.cacheDir - prev.cacheDir)
        add("внешние папки", cur.external - prev.external)
        val minutes = ((cur.time - prev.time) / 60_000L).coerceAtLeast(1L)
        val systemOnly = dCode > 1024 * 1024L && cur.data - prev.data < 1024 * 1024L && cur.cache - prev.cache < 1024 * 1024L
        val tail = if (systemOnly) " — растёт только код, который система компилирует сама (данные не менялись)" else ""
        return (kotlin.math.abs(total) >= 20L * 1024 * 1024) to
            "Рост размера за $minutes мин (${prev.trigger} → ${cur.trigger}): всего ${signedMb(total)}; ${parts.joinToString(", ").ifEmpty { "изменения мелкие" }}$tail"
    }

    // ---- шапка выгруженного журнала --------------------------------------------------------------------------------

    /** Текст для верха файла журнала: размер сейчас, карта папок, самые тяжёлые файлы и история замеров. Не из главного потока. */
    fun headerText(context: Context): String = runCatching {
        val fmt = SimpleDateFormat("dd.MM HH:mm", Locale.US)
        val sb = StringBuilder()
        val now = measure(context, "сейчас")
        sb.append("=== РАЗМЕР ПРИЛОЖЕНИЯ СЕЙЧАС ===\n")
        sb.append("По данным Android: приложение ${mb(now.app)} (APK ${mb(now.apk)}, нативные библиотеки ${mb(now.libs)}, " +
            "код, скомпилированный системой, oat ${mb(now.oat)}), данные ${mb(now.data)}, кеш ${mb(now.cache)}\n")
        sb.append("Данные по папкам: база ${mb(now.db)}, WAL ${mb(now.wal)}, files ${mb(now.files)}, cache ${mb(now.cacheDir)}, " +
            "code_cache ${mb(now.codeCache)}, внешние ${mb(now.external)}\n")
        runCatching {
            val top = ArrayList<Pair<String, Long>>()
            fun scan(root: File, rel: String, depth: Int) {
                for (c in root.listFiles().orEmpty()) {
                    if (runCatching { java.nio.file.Files.isSymbolicLink(c.toPath()) }.getOrDefault(false)) continue
                    val name = if (rel.isEmpty()) c.name else "$rel/${c.name}"
                    if (c.isDirectory) { if (depth > 0) scan(c, name, depth - 1) else top += name + "/" to dirSize(c) }
                    else top += name to c.length()
                }
            }
            scan(context.dataDir, "", 2)
            top.sortByDescending { it.second }
            sb.append("Самое тяжёлое в данных приложения: " +
                top.take(8).joinToString("; ") { "${it.first} ${mb(it.second)}" } + "\n")
        }
        val history = readHistory(context)
        if (history.isNotEmpty()) {
            sb.append("\n=== ИСТОРИЯ РАЗМЕРА (замеры при запуске, уходе в фон и раз в 6 ч; в журнал не входит и не вытесняется) ===\n")
            var prev: Row? = null
            for (r in history.takeLast(40)) {
                val delta = prev?.let { p -> if (p.app >= 0 && r.app >= 0) (r.app + r.data + r.cache) - (p.app + p.data + p.cache) else null }
                sb.append("${fmt.format(Date(r.time))} ${r.trigger}: приложение ${mb(r.app)} (oat ${mb(r.oat)}), данные ${mb(r.data)}, кеш ${mb(r.cache)}, " +
                    "база ${mb(r.db)}+WAL ${mb(r.wal)}, files ${mb(r.files)}, cache ${mb(r.cacheDir)}" +
                    (delta?.takeIf { kotlin.math.abs(it) >= 512 * 1024L }?.let { " [${signedMb(it)}]" } ?: "") + "\n")
                prev = r
            }
        }
        sb.append("\n=== ЖУРНАЛ ===\n")
        sb.toString()
    }.getOrDefault("")

    // ---- автоочистка того, что принадлежит приложению ---------------------------------------------------------------

    /**
     * Убирает то, что приложение само оставляет и что не нужно: временные файлы распознавания речи (бывают
     * брошены после аварий), и если папка cache/ (без постеров, их ограничивает Coil) разрослась больше
     * [CACHE_SOFT_LIMIT] — удаляет самые старые файлы, пока не уложится. Возвращает описание, если что-то сделано.
     * Данные пользователя (источники, избранное, история, настройки) не трогает.
     */
    fun trim(context: Context): String? = runCatching {
        var freed = 0L
        val now = System.currentTimeMillis()
        val cache = context.cacheDir
        // 1. Брошенные временные файлы старше 30 минут.
        for (f in cache.listFiles().orEmpty()) {
            if (!f.isFile) continue
            val temp = f.name.startsWith("subs_audio_") || f.name.startsWith("stt_segment") || f.name.endsWith(".tmp")
            if (temp && now - f.lastModified() > 30 * 60_000L) { val len = f.length(); if (f.delete()) freed += len }
        }
        // 2. Мягкий потолок папки cache без постеров.
        val others = cache.listFiles().orEmpty().filter { it.name != "poster_cache" }
        val total = others.sumOf { dirSize(it) }
        if (total > CACHE_SOFT_LIMIT) {
            var over = total - CACHE_SOFT_LIMIT
            val files = ArrayList<File>()
            fun collect(d: File) { for (c in d.listFiles().orEmpty()) if (c.isDirectory) collect(c) else files += c }
            others.forEach { if (it.isDirectory) collect(it) else files += it }
            for (f in files.sortedBy { it.lastModified() }) {
                if (over <= 0) break
                val len = f.length()
                if (f.delete()) { over -= len; freed += len }
            }
        }
        // 3. Журнал WAL: большой остаток возвращаем в основной файл базы.
        val wal = File(context.getDatabasePath("zenith.db").path + "-wal")
        if (wal.length() > 8L * 1024 * 1024) {
            val before = wal.length()
            runCatching {
                com.platinum.ott.data.local.ZenithDatabase.getInstance(context).openHelper.writableDatabase
                    .query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
                freed += (before - wal.length()).coerceAtLeast(0L)
            }
        }
        if (freed > 0) "Автоочистка: освобождено ${mb(freed)} (временные файлы и лишнее в cache/)" else null
    }.getOrNull()
}
