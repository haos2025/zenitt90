package com.platinum.ott.data.remote

import com.platinum.ott.data.repository.WebCatalogStore
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Подменяет адрес сервера ТОЛЬКО для запросов каталога (catalog, search, movie, stream) — когда в настройках
 * «Веб-архива» указан свой сервер. Синхронизация, субтитры и распознавание речи (тот же интерфейс ZenithApiService)
 * продолжают ходить на основной сервер: эти запросы не затрагиваются.
 * Пока адрес стандартный, запрос проходит без изменений.
 */
class WebCatalogUrlInterceptor(private val store: WebCatalogStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val cfg = store.get()
        // Подмена адреса — только когда главный каталог работает через сервер Zenith по своему адресу.
        if (cfg.type != com.platinum.ott.data.repository.CatalogType.ZENITH || cfg.isDefaultUrl) return chain.proceed(request)
        val orig = request.url
        if (orig.host != DEFAULT_HOST) return chain.proceed(request)
        val first = orig.pathSegments.firstOrNull() ?: return chain.proceed(request)
        if (first !in CATALOG_SEGMENTS) return chain.proceed(request)
        val base = cfg.url.toHttpUrlOrNull() ?: return chain.proceed(request)
        val rewritten = HttpUrl.Builder().scheme(base.scheme).host(base.host).port(base.port).apply {
            base.pathSegments.filter { it.isNotEmpty() }.forEach { addPathSegment(it) }
            orig.pathSegments.filter { it.isNotEmpty() }.forEach { addPathSegment(it) }
            encodedQuery(orig.encodedQuery)
        }.build()
        return chain.proceed(request.newBuilder().url(rewritten).build())
    }

    private companion object {
        val DEFAULT_HOST: String = WebCatalogStore.DEFAULT_URL.toHttpUrlOrNull()?.host ?: "zenith-backend-eviu.onrender.com"
        val CATALOG_SEGMENTS = setOf("catalog", "search", "movie", "stream")
    }
}
