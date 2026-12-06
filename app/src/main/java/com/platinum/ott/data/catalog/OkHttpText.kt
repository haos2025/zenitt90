package com.platinum.ott.data.catalog

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** [HttpText] поверх OkHttp. Ответ больше [MAX_BYTES] отклоняется (защита от случайной ссылки на огромный файл). */
class OkHttpText(private val client: OkHttpClient) : HttpText {
    override suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url)
            .header("User-Agent", "ZenithOTT/1.0")
            .header("Accept", "application/json, */*;q=0.5")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw CatalogHttpException(resp.code)
            val body = resp.body ?: throw CatalogFormatException("Пустой ответ")
            val len = body.contentLength()
            if (len > MAX_BYTES) throw CatalogFormatException("Файл слишком большой (${len / 1_000_000} МБ)")
            body.string()
        }
    }

    private companion object { const val MAX_BYTES = 12_000_000L }
}
