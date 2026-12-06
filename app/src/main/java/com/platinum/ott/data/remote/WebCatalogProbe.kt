package com.platinum.ott.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import retrofit2.HttpException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** Итог проверки адреса каталога: сколько тайтлов на первой странице, примеры названий, сколько ждали. */
data class WebCatalogProbeResult(val count: Int, val pages: Int, val titles: List<String>, val millis: Long, val details: List<String> = emptyList())

/**
 * «Проверить» адрес каталога до сохранения: загружает первую страницу напрямую (минуя подмену адреса и кэш)
 * и честно говорит, что получилось. Сервер на бесплатном Render может просыпаться до минуты — таймаут 60 секунд.
 */
object WebCatalogProbe {
    suspend fun run(baseUrl: String): Result<WebCatalogProbeResult> = withContext(Dispatchers.IO) {
        try {
            val client = OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
            val api = RetrofitFactory.createApi(client, baseUrl)
            val t0 = System.currentTimeMillis()
            val resp = api.getCatalog(1, null)
            Result.success(WebCatalogProbeResult(resp.items.size, resp.totalPages, resp.items.take(3).map { it.title }, System.currentTimeMillis() - t0))
        } catch (e: Exception) {
            Result.failure(Exception(describe(e), e))
        }
    }

    fun describe(e: Throwable): String = when (e) {
        is HttpException -> "Сервер ответил HTTP ${e.code()} — похоже, это не каталог Zenith"
        is SocketTimeoutException -> "Сервер не ответил за 60 секунд"
        is UnknownHostException -> "Адрес не найден — проверьте, что он введён верно"
        is com.google.gson.JsonParseException, is IllegalStateException -> "Ответ не похож на каталог Zenith (ожидается JSON с полем items)"
        else -> e.message?.takeIf { it.isNotBlank() } ?: "Не удалось подключиться"
    }
}
