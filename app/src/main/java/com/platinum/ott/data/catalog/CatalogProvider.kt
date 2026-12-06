package com.platinum.ott.data.catalog

import com.platinum.ott.domain.model.CatalogPage
import com.platinum.ott.domain.model.Movie
import com.platinum.ott.domain.model.StreamVariant

/**
 * Источник тайтлов для «Веб-архива». Id в ответах — «сырые» (как в самом каталоге: ia_…, yt_…, wf_…);
 * префикс дополнительного каталога («wc2_») добавляет и снимает [CatalogHub].
 */
interface CatalogProvider {
    /** Страница каталога. [genre] — ряд/жанр (если источник умеет), иначе null — всё сразу. */
    suspend fun catalog(page: Int, genre: String?): Result<CatalogPage>
    suspend fun search(query: String): Result<List<Movie>>
    suspend fun movie(rawId: String): Result<Movie>
    suspend fun streams(rawId: String): List<StreamVariant>
}

/** Ответ источника не похож на то, что ожидалось (человекочитаемый текст попадает в «Проверить» и на экран ошибки). */
class CatalogFormatException(message: String) : Exception(message)
