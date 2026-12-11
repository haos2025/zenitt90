package com.platinum.ott.core.proxy

import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route

/**
 * Подключает [node] к клиенту: сам прокси и, для собственного HTTP-прокси с логином, ответ на «407». Пароль
 * отправляется только этому прокси и только после его запроса; повторять один и тот же отказ клиент не будет.
 */
internal fun OkHttpClient.Builder.useProxy(node: ProxyNode): OkHttpClient.Builder {
    proxy(node.toJavaProxy())
    if (node.kind == ProxyKind.HTTP && node.hasCredentials) {
        val credential = Credentials.basic(node.login.orEmpty(), node.password.orEmpty())
        proxyAuthenticator(object : Authenticator {
            override fun authenticate(route: Route?, response: Response): Request? {
                if (response.request.header("Proxy-Authorization") != null) return null
                return response.request.newBuilder().header("Proxy-Authorization", credential).build()
            }
        })
    }
    return this
}
