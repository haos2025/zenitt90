package com.platinum.ott.core

/**
 * Не занимать лишние подключения к провайдеру, пока идёт просмотр. Многие IPTV-панели пускают одно-два соединения
 * сразу: фоновая проверка каналов открывала ещё одно к тому же серверу, и поток, который смотрит пользователь, мог
 * отвалиться. Пока смотрят прямой эфир с единственным источником — или недавно сервер отвечал отказом (403/429/509),
 * похожим на лимит подключений, — фоновые проверки потоков откладываются (воркер повторит их позже).
 * Ручная кнопка «Проверить» в «Каналах» работает как раньше.
 */
object PlaybackGate {
    private const val LIMIT_SIGNAL_WINDOW_MS = 10 * 60_000L

    @Volatile private var watchingLive = false
    @Volatile private var singleSource = false
    @Volatile private var limitSignalAt = 0L

    fun setWatching(live: Boolean, singleSourceChannel: Boolean) {
        watchingLive = live
        singleSource = live && singleSourceChannel
    }

    fun clear() { watchingLive = false; singleSource = false }

    /** Сервер ответил отказом, похожим на лимит подключений. */
    fun noteLimitSignal() { limitSignalAt = System.currentTimeMillis() }

    fun shouldPauseBackgroundProbes(): Boolean =
        watchingLive && (singleSource || System.currentTimeMillis() - limitSignalAt < LIMIT_SIGNAL_WINDOW_MS)
}
