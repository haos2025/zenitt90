package com.platinum.ott.data.catalog

import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Загрузка текста по ссылке. Отдельный интерфейс, чтобы разбор ответов проверялся без сети. */
fun interface HttpText {
    suspend fun get(url: String): String
}

/** Сервер ответил кодом ошибки. */
class CatalogHttpException(val code: Int) : Exception("HTTP $code")

object CatalogErrors {
    /** Понятное описание сбоя для экрана настроек и «Проверить». */
    fun describe(e: Throwable): String = when (e) {
        is CatalogFormatException -> e.message ?: "Ответ не похож на каталог"
        is CatalogHttpException -> when (e.code) {
            404 -> "Страница не найдена (HTTP 404) — проверьте ссылку"
            401, 403 -> "Доступ закрыт (HTTP ${e.code})"
            429 -> "Слишком много запросов (HTTP 429) — повторите позже"
            in 500..599 -> "Сервер сейчас не работает (HTTP ${e.code})"
            else -> "Сервер ответил HTTP ${e.code}"
        }
        is SocketTimeoutException -> "Сервер не ответил вовремя"
        is UnknownHostException -> "Адрес не найден — проверьте, что он введён верно"
        is SSLException -> "Не удалось установить защищённое соединение (HTTPS)"
        is com.google.gson.JsonParseException, is IllegalStateException -> "Ответ не похож на каталог (ожидается JSON)"
        else -> e.message?.takeIf { it.isNotBlank() } ?: "Не удалось подключиться"
    }
}
