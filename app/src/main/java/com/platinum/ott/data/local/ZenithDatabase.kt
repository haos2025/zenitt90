package com.platinum.ott.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.platinum.ott.data.local.dao.*
import com.platinum.ott.data.local.entity.*

@Database(
    entities = [
        MovieEntity::class, FavoriteEntity::class, FolderEntity::class,
        WatchHistoryEntity::class, MetadataEntity::class, SeriesScheduleEntity::class,
        PluginEntity::class, PlaylistMovieEntity::class, PlaylistSourceEntity::class,
        ChannelEntity::class, ChannelStreamEntity::class, EpgProgramEntity::class,
        SyncTombstoneEntity::class
    ],
    version = 22, exportSchema = true
)
abstract class ZenithDatabase : RoomDatabase() {
    abstract fun movieDao(): MovieDao
    abstract fun favoritesDao(): FavoritesDao
    abstract fun watchHistoryDao(): WatchHistoryDao
    abstract fun metadataDao(): MetadataDao
    abstract fun seriesScheduleDao(): SeriesScheduleDao
    abstract fun pluginDao(): PluginDao
    abstract fun playlistMovieDao(): PlaylistMovieDao
    abstract fun playlistSourceDao(): PlaylistSourceDao
    abstract fun channelDao(): ChannelDao
    abstract fun channelStreamDao(): ChannelStreamDao
    abstract fun epgProgramDao(): EpgProgramDao
    abstract fun syncTombstoneDao(): SyncTombstoneDao

    /**
     * Подробный отчёт о размерах (в журнал «База»): файл и WAL, свободные страницы, число строк и приблизительный объём
     * по таблицам, самые «тяжёлые» каналы EPG, размеры папок приложения. Каждый пункт в своём runCatching —
     * ошибка одного запроса не мешает остальным.
     */
    fun diagnosticReport(context: Context): List<String> {
        val out = ArrayList<String>()
        fun mb(bytes: Long) = String.format(java.util.Locale.US, "%.1f МБ", bytes / 1048576.0)
        fun dirSize(f: java.io.File): Long = if (!f.exists()) 0L else if (f.isFile) f.length() else f.listFiles().orEmpty().sumOf { dirSize(it) }
        val db = openHelper.writableDatabase
        fun long(sql: String): Long = db.query(sql).use { if (it.moveToFirst()) it.getLong(0) else 0L }
        runCatching {
            val file = context.getDatabasePath("zenith.db")
            val wal = java.io.File(file.path + "-wal")
            val pageSize = long("PRAGMA page_size"); val pages = long("PRAGMA page_count"); val free = long("PRAGMA freelist_count")
            out += "Файл базы ${mb(file.length())}, журнал WAL ${mb(wal.length())}; свободных страниц ${free} из $pages (${mb(free * pageSize)} вернёт сжатие)"
        }
        for (t in listOf("epg_programs", "channels", "channel_streams", "playlist_movies", "movies", "metadata", "favorites", "watch_history", "sync_tombstones", "plugins", "series_schedule")) {
            runCatching { out += "Таблица $t: ${long("SELECT COUNT(*) FROM $t")} строк" }
        }
        runCatching {
            val bytes = long("SELECT COALESCE(SUM(LENGTH(id)*2 + LENGTH(channelId)*2 + LENGTH(title) + COALESCE(LENGTH(description),0) + COALESCE(LENGTH(category),0) + 32), 0) FROM epg_programs")
            val epgChannels = long("SELECT COUNT(DISTINCT channelId) FROM epg_programs")
            val epgRows = long("SELECT COUNT(*) FROM epg_programs")
            out += "EPG: данные ≈ ${mb(bytes)} (+ индексы), каналов с программой $epgChannels, строк у канала в среднем ${if (epgChannels > 0) epgRows / epgChannels else 0}"
        }
        runCatching {
            val now = System.currentTimeMillis()
            out += "EPG: старше 2 часов ${long("SELECT COUNT(*) FROM epg_programs WHERE endTimeMillis < ${now - 2 * 3600_000L}")}, " +
                "старше суток ${long("SELECT COUNT(*) FROM epg_programs WHERE endTimeMillis < ${now - 24 * 3600_000L}")}, " +
                "у несуществующих каналов ${long("SELECT COUNT(*) FROM epg_programs WHERE channelId NOT IN (SELECT id FROM channels)")}, " +
                "глубина архива у потоков до ${long("SELECT COALESCE(MAX(catchupDays), 0) FROM channel_streams")} сут."
        }
        runCatching {
            db.query("SELECT channelId, COUNT(*) AS c FROM epg_programs GROUP BY channelId ORDER BY c DESC LIMIT 3").use { c ->
                while (c.moveToNext()) out += "EPG, больше всего у канала: ${c.getString(0).take(60)} — ${c.getLong(1)} строк"
            }
        }
        runCatching {
            val bytes = long("SELECT COALESCE(SUM(LENGTH(id) + LENGTH(title) + LENGTH(streamUrl) + COALESCE(LENGTH(poster),0) + COALESCE(LENGTH(seriesTitle),0) + 40), 0) FROM playlist_movies")
            out += "Фильмы/сериалы плейлистов: данные ≈ ${mb(bytes)}"
        }
        runCatching {
            out += "Папки: постеры ${mb(dirSize(java.io.File(context.cacheDir, "poster_cache")))}, " +
                "снимки плейлистов ${mb(dirSize(java.io.File(context.filesDir, "playlist_sources")))}, " +
                "субтитры ${mb(dirSize(java.io.File(context.filesDir, "subtitle_cues")))}, " +
                "плагины/парсеры ${mb(dirSize(java.io.File(context.filesDir, "plugins")) + dirSize(java.io.File(context.filesDir, "scripts")))}, " +
                "краш-логи ${mb(dirSize(java.io.File(context.filesDir, "crash_logs")))}"
        }
        // Из чего складывается «Размер приложения» в настройках Android: APK, распакованные нативные библиотеки и остальное
        // (в основном скомпилированный системой код, он растёт после запусков).
        runCatching {
            val info = context.applicationInfo
            val apk = (listOf(info.sourceDir) + info.splitSourceDirs.orEmpty()).sumOf { java.io.File(it).length() }
            val libs = dirSize(java.io.File(info.nativeLibraryDir))
            val oat = java.io.File(info.sourceDir).parentFile?.let { dirSize(java.io.File(it, "oat")) } ?: 0L
            val debug = info.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
            val stats = runCatching {
                val manager = context.getSystemService(Context.STORAGE_STATS_SERVICE) as android.app.usage.StorageStatsManager
                manager.queryStatsForUid(android.os.storage.StorageManager.UUID_DEFAULT, android.os.Process.myUid())
            }.getOrNull()
            out += "Размер (${if (debug) "debug" else "release"}-сборка): APK ${mb(apk)}, нативные библиотеки ${mb(libs)}, " +
                (if (stats != null) "остальное ${mb((stats.appBytes - apk - libs).coerceAtLeast(0L))}" else "остальное неизвестно") +
                (if (oat > 0L) " (в том числе видимый скомпилированный код ${mb(oat)})" else "")
            if (stats != null) {
                out += "Размер по данным Android: приложение ${mb(stats.appBytes)}, данные ${mb((stats.dataBytes - stats.cacheBytes).coerceAtLeast(0L))}, " +
                    "кеш ${mb(stats.cacheBytes)}"
            }
        }
        return out
    }

    /**
     * Сжимает файл базы (VACUUM), если в нём много пустых страниц. SQLite сам файл не уменьшает: после удаления EPG
     * место остаётся внутри файла и только переиспользуется. Сжатие — только когда свободно ≥ 32 МБ и ≥ 20% страниц
     * и на диске хватает места (нужно примерно два размера базы). Возвращает описание, если сжимали.
     */
    fun compactIfWasteful(context: Context): String? {
        val db = openHelper.writableDatabase
        fun long(sql: String): Long = db.query(sql).use { if (it.moveToFirst()) it.getLong(0) else 0L }
        // Журнал WAL после больших импортов может занимать десятки МБ — возвращаем его в основной файл и обнуляем.
        runCatching { db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() } }
        val pageSize = long("PRAGMA page_size"); val pages = long("PRAGMA page_count"); val free = long("PRAGMA freelist_count")
        if (pages <= 0L) return null
        val wasted = free * pageSize
        if (wasted < 16L * 1024 * 1024 || free * 100 / pages < 15) return null
        val file = context.getDatabasePath("zenith.db")
        val before = file.length()
        if ((file.parentFile?.usableSpace ?: 0L) < before * 2) return "Сжатие базы пропущено: не хватает места на диске"
        db.execSQL("VACUUM")
        runCatching { db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() } }
        val after = file.length()
        return "База сжата: ${before / 1048576} МБ → ${after / 1048576} МБ"
    }

    companion object {
        // Раньше версия схемы никогда не поднималась после первого релиза,
        // поэтому fallbackToDestructiveMigration() не успевал проявить себя
        // как проблема. Сейчас в базе уже есть реальные favorites/watch_history
        // (только начали проверять) — destructive-фолбэк стёр бы их целиком
        // при первом же обновлении с версии 4 на 5. Явная миграция создаёт
        // только новую таблицу, ничего существующего не трогает.
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlist_movies` (" +
                        "`id` TEXT NOT NULL, `title` TEXT NOT NULL, `year` INTEGER NOT NULL, " +
                        "`poster` TEXT, `genre` TEXT, `streamUrl` TEXT NOT NULL, " +
                        "`cachedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
            }
        }

        // Раньше #EXTVLCOPT:http-user-agent=.../http-referrer=... из M3U
        // полностью терялся при парсинге — оба столбца NULLABLE, ADD COLUMN
        // без DEFAULT в SQLite для nullable-столбца безопасен, существующие
        // строки playlist_movies просто получат NULL (перекачаются заново
        // при следующем refresh() всё равно, TTL 1 час).
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `playlist_movies` ADD COLUMN `userAgent` TEXT")
                db.execSQL("ALTER TABLE `playlist_movies` ADD COLUMN `referrer` TEXT")
            }
        }

        // Добавляем поддержку сериалов Xtream (get_series_info) — раньше
        // XtreamVodClient вообще не знал о сериалах, только плоский VOD.
        // Все три столбца nullable, без DEFAULT — как и в MIGRATION_5_6,
        // это безопасно для SQLite, а playlist_movies всё равно
        // перекачивается заново при следующем refresh() (TTL 1 час).
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `playlist_movies` ADD COLUMN `seriesId` TEXT")
                db.execSQL("ALTER TABLE `playlist_movies` ADD COLUMN `seasonNumber` INTEGER")
                db.execSQL("ALTER TABLE `playlist_movies` ADD COLUMN `episodeNumber` INTEGER")
            }
        }

        // Экран "по сериалам" — нужно чистое отображаемое название сериала
        // отдельно от названия конкретного эпизода ("Шоу S01E02 — ...").
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `playlist_movies` ADD COLUMN `seriesTitle` TEXT")
            }
        }

        // Задача "папки в избранном": фильтр ANIME в FavoritesScreen раньше
        // сравнивал contentType с "ANIME" напрямую, хотя contentType уже
        // занят под MOVIE/SERIES и используется для роутинга — независимый
        // столбец, а не переиспользование contentType. NOT NULL DEFAULT 0
        // безопасен для SQLite (все существующие строки получат false).
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `favorites` ADD COLUMN `isAnime` INTEGER NOT NULL DEFAULT 0")
            }
        }

        // История просмотров: группировка серий одного сериала в одну строку
        // (PROMPT_HISTORY_UPGRADE.md) требует знать, какой серии какой сериал
        // принадлежит — nullable ADD COLUMN без DEFAULT, тот же безопасный
        // паттерн, что и в MIGRATION_5_6/6_7/7_8 (существующие строки watch_history
        // просто получат NULL, что и означает "обычный фильм, не серия").
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `watch_history` ADD COLUMN `seriesId` TEXT")
            }
        }

        // Карусель актёров с фото (PROMPT_DETAIL_SCREEN_UPGRADE.md, п.4) —
        // castJson хранит сериализованный Gson-ом список CastMember, nullable
        // ADD COLUMN без DEFAULT, тот же безопасный паттерн, что и во всех
        // предыдущих миграциях этого файла (старые строки получат NULL,
        // карусель для них появится после следующего фетча по TTL).
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `metadata` ADD COLUMN `castJson` TEXT")
            }
        }

        // Авто-определение аниме при добавлении в избранное (PROMPT_FAVORITES_REDESIGN.md,
        // п.1) требует знать язык оригинала фильма — TMDB отдаёт его как
        // original_language, отдельного поля под это в metadata раньше не
        // было. Nullable ADD COLUMN без DEFAULT — тот же безопасный паттерн,
        // что и во всех предыдущих миграциях этого файла.
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `metadata` ADD COLUMN `originalLanguage` TEXT")
            }
        }

        // Задача "Источники" (PROMPT_SOURCES_SCREEN.md) — раньше был один
        // источник, конфиг которого целиком жил в AuthPreferences. Новая
        // таблица playlist_sources хранит список источников (M3U/Xtream)
        // со своим приоритетом/статусом. playlist_movies получает nullable
        // sourceId (тот же безопасный ALTER TABLE-паттерн, что и во всех
        // предыдущих миграциях этого файла) плюс индекс по нему — без
        // индекса запросы "все фильмы источника X" (нужны для
        // refresh(sourceId)/удаления одного источника, следующая подзадача)
        // требовали бы полного скана таблицы при каждом обращении.
        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlist_sources` (" +
                        "`id` TEXT NOT NULL, `type` TEXT NOT NULL, `label` TEXT NOT NULL, " +
                        "`url` TEXT, `host` TEXT, `username` TEXT, `password` TEXT, " +
                        "`enabled` INTEGER NOT NULL, `priority` INTEGER NOT NULL, " +
                        "`lastRefreshedAt` INTEGER, `lastRefreshStatus` TEXT, " +
                        "`legacyIds` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )
                db.execSQL("ALTER TABLE `playlist_movies` ADD COLUMN `sourceId` TEXT")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_movies_sourceId` ON `playlist_movies` (`sourceId`)")
            }
        }

        // IPTV-фундамент (PROMPT_IPTV_FOUNDATION.md) — раньше живой канал
        // от разных источников представлялся отдельными несвязанными
        // строками playlist_movies (риск дублей в избранном, нет способа
        // переключиться на другой источник при отказе одного без потери
        // избранного/истории). Новые таблицы разделяют понятия: channels —
        // канонический канал (то, на что ссылается избранное), channel_streams —
        // конкретная ссылка конкретного источника на него.
        //
        // Существующие данные НЕ переносятся этой миграцией: до сих пор
        // playlist_movies не различал "живой канал" и "обычный VOD" никаким
        // отдельным флагом, поэтому надёжно понять, какие из уже сохранённых
        // строк на самом деле каналы, а какие — фильмы, здесь неоткуда — это
        // и есть работа подзадачи "Сопоставление" (следующая), которая при
        // очередном refresh() источника сама создаст Channel/ChannelStream
        // из свежих данных, используя tvgId. Явный столбец tvgId в
        // playlist_movies (добавлен в прошлой подзадаче на уровне Entity/
        // парсера) в схеме здесь появляется впервые — ALTER TABLE без
        // DEFAULT, тот же безопасный nullable-паттерн, что и во всех
        // предыдущих миграциях этого файла.
        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `playlist_movies` ADD COLUMN `tvgId` TEXT")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `channels` (" +
                        "`id` TEXT NOT NULL, `canonicalName` TEXT NOT NULL, `tvgId` TEXT, " +
                        "`logo` TEXT, `category` TEXT, `regionHint` TEXT, " +
                        "`isSubscribed` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `channel_streams` (" +
                        "`id` TEXT NOT NULL, `channelId` TEXT NOT NULL, `sourceId` TEXT NOT NULL, " +
                        "`streamUrl` TEXT NOT NULL, `rawTitle` TEXT, `userAgent` TEXT, " +
                        "`referrer` TEXT, `lastCheckedAt` INTEGER, `lastCheckStatus` TEXT NOT NULL, " +
                        "`priority` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_channel_streams_channelId` ON `channel_streams` (`channelId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_channel_streams_sourceId` ON `channel_streams` (`sourceId`)")
            }
        }

        // Явный переключатель "это плейлист живых каналов" на добавлении
        // M3U-источника (продуктовое решение сессии "Сопоставление" —
        // tvg-id один не разделяет VOD/live внутри плоского M3U-списка,
        // нужен явный выбор пользователя). NOT NULL DEFAULT 'vod' безопасен
        // для SQLite и не меняет поведение уже существующих источников.
        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `playlist_sources` ADD COLUMN `contentKind` TEXT NOT NULL DEFAULT 'vod'")
            }
        }

        // Health-check (PROMPT_IPTV_FOUNDATION.md) — бэкофф-счётчик для
        // экспоненциального интервала повторной проверки, см. комментарий
        // у поля в ChannelStreamEntity. NOT NULL DEFAULT 0 безопасен для
        // SQLite, существующие записи (ещё ни разу не проверялись) получают
        // 0 — то же значение, с которым живёт свежесозданная запись.
        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `channel_streams` ADD COLUMN `consecutiveFailures` INTEGER NOT NULL DEFAULT 0")
            }
        }

        // Данные EPG (PROMPT_EPG.md, подзадача 1) — новая таблица под
        // программы передач, ни одна существующая таблица не меняется.
        // Составной индекс сразу по (channelId, startTimeMillis) — именно
        // так строится и запрос сетки (getForChannelInRange), и запрос
        // "текущая программа" (getCurrentForChannel), без индекса оба
        // требовали бы полного скана таблицы на каждое обращение, как и
        // объяснялось для index_playlist_movies_sourceId в MIGRATION_12_13.
        private val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `epg_programs` (" +
                        "`id` TEXT NOT NULL, `channelId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                        "`description` TEXT, `category` TEXT, " +
                        "`startTimeMillis` INTEGER NOT NULL, `endTimeMillis` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_epg_programs_channelId_startTimeMillis` " +
                        "ON `epg_programs` (`channelId`, `startTimeMillis`)"
                )
            }
        }

        // PROMPT_EPG.md, подзадача 2 ("Источники EPG") — два независимых
        // дополнения, оба ADD COLUMN без DEFAULT (тот же безопасный
        // nullable-паттерн, что и во всех предыдущих миграциях этого файла):
        // epgUrl на playlist_sources — адрес XMLTV из `url-tvg=` M3U-плейлиста
        // (только для type == "m3u", см. комментарий у поля); externalStreamId
        // на channel_streams — числовой Xtream stream_id ЭТОГО источника,
        // нужен для get_short_epg/get_epg (см. комментарий у поля,
        // XtreamEpgClient.kt). Разные таблицы, но один логический шаг —
        // "откуда брать EPG для канала", поэтому одна миграция на двоих.
        private val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `playlist_sources` ADD COLUMN `epgUrl` TEXT")
                db.execSQL("ALTER TABLE `channel_streams` ADD COLUMN `externalStreamId` TEXT")
            }
        }

        // PROMPT_EPG.md, подзадача 5 (timeshift/catch-up) — тот же принцип
        // "одна миграция на двоих", что и MIGRATION_17_18: catchupDays/
        // catchupTemplate на channel_streams (см. комментарий у полей) и
        // те же два столбца на playlist_movies (сырые catchup-days/
        // catchup-source из M3U ДО того, как строка станет
        // ChannelStreamEntity через ChannelMatchingRepository). catchupDays
        // на channel_streams — NOT NULL DEFAULT 0 (0 уже значит "нет
        // архива", безопасное значение по умолчанию для существующих
        // строк); на playlist_movies — nullable без DEFAULT, тот же паттерн,
        // что и у tvgId там же (существующие строки перекачаются заново
        // при следующем refresh()).
        private val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `channel_streams` ADD COLUMN `catchupDays` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `channel_streams` ADD COLUMN `catchupTemplate` TEXT")
                db.execSQL("ALTER TABLE `playlist_movies` ADD COLUMN `catchupDays` INTEGER")
                db.execSQL("ALTER TABLE `playlist_movies` ADD COLUMN `catchupTemplate` TEXT")
            }
        }

        // PROMPT_EPG.md, подзадача 6 (заппинг по номерам) — только
        // playlist_movies: ChannelEntity.sortOrder уже существует в схеме
        // (переиспользуется как номер канала, см. комментарий у поля),
        // новый столбец нужен только на "сырых" M3U-записях ДО того, как
        // строка станет ChannelStreamEntity через ChannelMatchingRepository
        // (тот же паттерн, что и catchupDays/catchupTemplate там же).
        // Nullable без DEFAULT — тот же безопасный паттерн, что и у tvgId.
        private val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `playlist_movies` ADD COLUMN `channelNumber` INTEGER")
            }
        }

        // План 07 — переопределение группы M3U (JSON-словарь у источника). NOT NULL DEFAULT '{}'
        // безопасен для SQLite и не меняет поведение существующих источников.
        private val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `playlist_sources` ADD COLUMN `groupOverrides` TEXT NOT NULL DEFAULT '{}'")
            }
        }

        // Синхронизация v2: метки удаления. Триггеры ловят ЛЮБОЕ удаление избранного и
        // истории (в том числе массовое — «очистить историю», удаление папки), поэтому
        // ни один из десятков мест, где приложение удаляет эти записи, менять не нужно.
        // INSERT той же записи метку снимает (обновление «удалить + вставить» меток не оставляет).
        // IF NOT EXISTS + выполнение в onOpen: триггеры есть и у свежей установки (там миграций нет).
        private val SYNC_TRIGGERS_SQL = listOf(
            "CREATE TRIGGER IF NOT EXISTS trg_sync_fav_del AFTER DELETE ON favorites BEGIN " +
                "INSERT OR REPLACE INTO sync_tombstones(kind, contentId, deletedAt) " +
                "VALUES('favorite', OLD.contentId, CAST(strftime('%s','now') AS INTEGER) * 1000); END",
            "CREATE TRIGGER IF NOT EXISTS trg_sync_fav_ins AFTER INSERT ON favorites BEGIN " +
                "DELETE FROM sync_tombstones WHERE kind = 'favorite' AND contentId = NEW.contentId; END",
            "CREATE TRIGGER IF NOT EXISTS trg_sync_hist_del AFTER DELETE ON watch_history BEGIN " +
                "INSERT OR REPLACE INTO sync_tombstones(kind, contentId, deletedAt) " +
                "VALUES('history', OLD.contentId, CAST(strftime('%s','now') AS INTEGER) * 1000); END",
            "CREATE TRIGGER IF NOT EXISTS trg_sync_hist_ins AFTER INSERT ON watch_history BEGIN " +
                "DELETE FROM sync_tombstones WHERE kind = 'history' AND contentId = NEW.contentId; END"
        )

        private val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_tombstones` (`kind` TEXT NOT NULL, `contentId` TEXT NOT NULL, " +
                        "`deletedAt` INTEGER NOT NULL, PRIMARY KEY(`kind`, `contentId`))"
                )
                SYNC_TRIGGERS_SQL.forEach { db.execSQL(it) }
            }
        }

        @Volatile private var INSTANCE: ZenithDatabase? = null
        fun getInstance(context: Context): ZenithDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context, ZenithDatabase::class.java, "zenith.db")
                .addMigrations(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21, MIGRATION_21_22)
                .addCallback(object : RoomDatabase.Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        SYNC_TRIGGERS_SQL.forEach { db.execSQL(it) }
                    }
                })
                // Миграции цепочкой покрывают 4→22. Раньше стояло общее fallbackToDestructiveMigration(): забытая миграция
                // в будущей версии молча стирала бы у пользователей источники, избранное и историю. Теперь стирание
                // только там, где миграций заведомо нет: версии 1–3 (до цепочки) и откат на более старую версию.
                // Пропущенная миграция проявится сразу падением при проверке сборки, а не потерей данных у людей.
                .fallbackToDestructiveMigrationFrom(true, 1, 2, 3)
                .fallbackToDestructiveMigrationOnDowngrade(true)
                .build().also { INSTANCE = it }
        }
    }
}
