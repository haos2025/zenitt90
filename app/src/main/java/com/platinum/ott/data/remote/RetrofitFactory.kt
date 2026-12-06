package com.platinum.ott.data.remote

import com.platinum.ott.BuildConfig
import com.platinum.ott.core.AuthPreferences
import com.platinum.ott.data.remote.tmdb.TmdbApiService
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

object RetrofitFactory {
    // zenith-backend уже задеплоен на Render (см. zenith-backend/README.md,
    // раздел "Деплой на Render.com") — старый TODO про "заменить после
    // деплоя" был оставлен по инерции уже после того, как это было сделано;
    // прежний "https://zenith.placeholder.api/" был несуществующим доменом,
    // ZenithApiService не мог получить ответ ни на один запрос.
    private const val ZENITH_BASE_URL = "https://zenith-backend-eviu.onrender.com/"

    fun createOkHttpClient(authPrefs: AuthPreferences, vararg extraInterceptors: Interceptor = emptyArray(), timeoutSeconds: Long = 15): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS).readTimeout(timeoutSeconds * 2, TimeUnit.SECONDS).writeTimeout(timeoutSeconds, TimeUnit.SECONDS)
            // RetryInterceptor до логирующего — так HttpLoggingInterceptor
            // логирует каждую отдельную попытку (включая повторы), а не
            // только финальный результат. Раньше сетевого retry не было
            // вообще: любой одиночный таймаут/500 сразу превращался в
            // ошибку на экране, без единой попытки повторить.
            .addInterceptor(RetryInterceptor())
            .addInterceptor(HttpLoggingInterceptor().setLevel(if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BASIC else HttpLoggingInterceptor.Level.NONE))
        extraInterceptors.forEach { builder.addInterceptor(it) }
        return builder.build()
    }
    fun createApi(client: OkHttpClient, baseUrl: String = ZENITH_BASE_URL): ZenithApiService =
        Retrofit.Builder().baseUrl(baseUrl).client(client)
            .addConverterFactory(GsonConverterFactory.create()).build().create(ZenithApiService::class.java)
    fun createFeedApi(client: OkHttpClient): com.platinum.ott.feed.FeedApi =
        Retrofit.Builder().baseUrl("https://api.themoviedb.org/3/").client(client)
            .addConverterFactory(GsonConverterFactory.create()).build().create(com.platinum.ott.feed.FeedApi::class.java)
    fun createTmdbApi(client: OkHttpClient): TmdbApiService =
        Retrofit.Builder().baseUrl("https://api.themoviedb.org/3/").client(client)
            .addConverterFactory(GsonConverterFactory.create()).build().create(TmdbApiService::class.java)
}
