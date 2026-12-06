package com.platinum.ott.domain

/**
 * ФИКС (аудит): один и тот же класс бага уже чинился по отдельности —
 * GetPlayableUrlUseCase.kt (диспетчеризация по префиксу), HomeViewModel.
 * resolvePosterIfNeeded() (см. её же комментарий: "TMDB-поиск по названиям
 * плейлиста часто это имена IPTV-каналов, не фильмов — случайные неверные
 * совпадения"). Аудит нашёл ещё два места, где этой же защиты не было —
 * DetailViewModel.load() и SeriesTrackerUseCase.updateSchedule() — из-за
 * чего детальная карточка и уведомления о новых сериях для собственных
 * IPTV-каналов/фильмов могли получить постер/расписание совершенно
 * другого тайтла, случайно попавшего под текстовый поиск TMDB, и это
 * закэшировалось бы на 24 часа. Единая точка проверки, чтобы больше не
 * чинить один и тот же баг в пятый раз в новом месте.
 */
object ContentIdKind {
    private val ZENITH_BACKEND_PREFIXES = setOf("yt", "ia")

    /**
     * true только для контента, который пришёл с zenith-backend — там id
     * содержит настоящий внешний идентификатор (TMDB-каталог курирует сам
     * бэкенд), и текстовый поиск по названию для подбора метаданных
     * оправдан. Для собственных источников пользователя (m3u_/xt_/ch_ —
     * всё, что НЕ yt_/ia_) название — это то, что ввёл провайдер плейлиста
     * (часто название канала, обрезанное/грязное название файла и т.п.),
     * и слепой TMDB-поиск по нему давал бы случайные неверные совпадения.
     */
    fun isZenithBackendContent(id: String): Boolean =
        !EXTRA_CATALOG.containsMatchIn(id) && ZENITH_BACKEND_PREFIXES.any { id.startsWith("${it}_") || id.contains("_${it}_") }

    // Дополнительные каталоги («Источники → Веб-архив → Каталоги»): id вида «wc2_<id в каталоге>».
    // Подбор метаданных TMDB по названию для них не делается — это чужие каталоги, как и свои плейлисты.
    private val EXTRA_CATALOG = Regex("^(wc\\d+)_")
    /** Идентификатор главного каталога (в нём id без префикса: ia_…, yt_…, wf_…). */
    const val MAIN_CATALOG_ID = "web_archive"

    /**
     * Какому каталогу принадлежит запись: «wc2» — дополнительному (по префиксу), «web_archive» — главному
     * (ia_/yt_ с сервера или Archive.org, wf_ из JSON-ленты), null — не запись каталога (плейлист, канал, TMDB).
     */
    fun webCatalogIdOf(id: String): String? {
        EXTRA_CATALOG.find(id)?.let { return it.groupValues[1] }
        return if (id.startsWith("wf_") || isZenithBackendContent(id)) MAIN_CATALOG_ID else null
    }

    fun isWebCatalogContent(id: String): Boolean = webCatalogIdOf(id) != null

    /** Убирает префикс дополнительного каталога: «wc2_ia_x» → «ia_x» (для главного каталога id не меняется). */
    fun rawCatalogId(id: String): String = EXTRA_CATALOG.find(id)?.let { id.substring(it.value.length) } ?: id
}
