package com.platinum.ott.data.repository

import android.content.Context
import java.util.concurrent.TimeUnit

/**
 * Окно хранения EPG (настраивается в «Настройки → Телепрограмма (EPG)»).
 *
 * Вперёд — [futureHours] часов (по умолчанию [DEFAULT_FUTURE_H]: фоновое обновление идёт раз в 12 ч, а при входе
 * в каналы — если данным больше 6 ч, поэтому суток вперёд хватает, чтобы «Далее» не пропадало между обновлениями).
 *
 * Назад — не глубже [pastDaysCap] суток (по умолчанию 0 — только 2 часа у всех каналов; список прошедших передач
 * для архива шире, если выбрать 1–3 суток; тогда у канала с архивом хранится его глубина, но не больше выбранного).
 */
object EpgWindow {
    /** Верхний предел настройки «назад», суток. */
    const val MAX_PAST_DAYS = 3
    val FUTURE_OPTIONS_H: IntArray = intArrayOf(12, 24, 36, 48)
    const val DEFAULT_FUTURE_H = 24
    const val DEFAULT_PAST_DAYS = 0

    private const val PREFS = "epg_state"
    private const val KEY_FUTURE_H = "window_future_h"
    private const val KEY_PAST_DAYS = "window_past_days"

    @Volatile var futureHours: Int = DEFAULT_FUTURE_H; private set
    @Volatile var pastDaysCap: Int = DEFAULT_PAST_DAYS; private set

    val FUTURE_MS: Long get() = TimeUnit.HOURS.toMillis(futureHours.toLong())
    private val DEFAULT_PAST_MS: Long = TimeUnit.HOURS.toMillis(2)

    /** Читает сохранённые значения (вызывается при старте приложения). */
    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        futureHours = p.getInt(KEY_FUTURE_H, DEFAULT_FUTURE_H).let { if (it in FUTURE_OPTIONS_H) it else DEFAULT_FUTURE_H }
        pastDaysCap = p.getInt(KEY_PAST_DAYS, DEFAULT_PAST_DAYS).coerceIn(0, MAX_PAST_DAYS)
    }

    fun setFutureHours(context: Context, hours: Int) {
        futureHours = if (hours in FUTURE_OPTIONS_H) hours else DEFAULT_FUTURE_H
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_FUTURE_H, futureHours).apply()
    }

    fun setPastDaysCap(context: Context, days: Int) {
        pastDaysCap = days.coerceIn(0, MAX_PAST_DAYS)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_PAST_DAYS, pastDaysCap).apply()
    }

    // Предельные длины текстов программы при записи в базу: описание — самая тяжёлая часть строки, а на экране
    // хватает первых строк. Больше не храним (длинные синопсисы раздували базу в разы).
    const val MAX_TITLE_CHARS = 150
    const val MAX_DESC_CHARS = 300
    const val MAX_CATEGORY_CHARS = 40

    fun clampTitle(s: String): String = if (s.length <= MAX_TITLE_CHARS) s else s.take(MAX_TITLE_CHARS - 1).trimEnd() + "…"
    fun clampDescription(s: String?): String? = when {
        s == null -> null
        s.length <= MAX_DESC_CHARS -> s
        else -> s.take(MAX_DESC_CHARS - 1).trimEnd() + "…"
    }
    fun clampCategory(s: String?): String? = s?.let { if (it.length <= MAX_CATEGORY_CHARS) it else it.take(MAX_CATEGORY_CHARS) }

    /** Сколько прошлого хранить для канала с архивом [maxCatchupDays] суток (0 — без архива): 2 часа или глубина архива в рамках настройки. */
    fun pastMillis(maxCatchupDays: Int): Long {
        val days = maxCatchupDays.coerceAtMost(pastDaysCap)
        return if (days <= 0) DEFAULT_PAST_MS else TimeUnit.DAYS.toMillis(days.toLong())
    }
}
