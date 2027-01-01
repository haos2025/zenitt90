package com.platinum.ott.core

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.core.content.pm.PackageInfoCompat
import com.platinum.ott.core.platform.isTV

/**
 * Что знать об аварии, кроме стека: версия, устройство, на каком экране были, сколько работало приложение, сколько памяти.
 * Попадает в файл аварии, в журнал и в окно «Прошлый запуск закончился аварией» (его видно и на ТВ без настроек).
 */
object CrashContext {
    /** Текущий экран навигации (обновляет ZenithNavHost). */
    @Volatile var route: String? = null

    /** Отчёт о свежей аварии для окна при запуске; показывается один раз. */
    @Volatile var pendingReport: String? = null

    fun header(context: Context): String = buildString {
        val version = runCatching {
            val p = context.packageManager.getPackageInfo(context.packageName, 0)
            "${p.versionName} (${PackageInfoCompat.getLongVersionCode(p)})"
        }.getOrDefault("?")
        append("Версия: ").append(version).append(if (runCatching { isTV(context) }.getOrDefault(false)) ", ТВ" else ", телефон").append('\n')
        append("Устройство: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            .append(", Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        append("Экран: ").append(route ?: "неизвестно").append('\n')
        val up = (SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()) / 1000
        val rt = Runtime.getRuntime()
        append("Работало: ").append(up).append(" с, куча ").append((rt.totalMemory() - rt.freeMemory()) / 1048576)
            .append(" из ").append(rt.maxMemory() / 1048576).append(" МБ\n")
    }

    /** Короткая выжимка для окна: заголовок, исключение и первые строки стека. */
    fun summarize(fileText: String): String {
        val lines = fileText.lines()
        val head = lines.takeWhile { !it.startsWith("Thread:") && !it.startsWith("---") }.take(6)
        val trace = lines.dropWhile { !it.startsWith("---") }.drop(1).filter { it.isNotBlank() }.take(14)
        return (head + trace).joinToString("\n").take(1800)
    }
}
