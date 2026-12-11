package com.platinum.ott.data.repository

import android.content.Context
import android.content.SharedPreferences

/**
 * Блокировка каналов 18+ и личного списка «Особые» — простой переключатель «включена / выключена», без PIN.
 *
 * Пока блокировка включена, каналы из «взрослых» категорий и все каналы из «Особых» не видны нигде
 * (списки, программа, переключение, поиск) и не воспроизводятся. Выключили — всё снова показывается.
 * По умолчанию блокировка включена. Состояние хранится между запусками.
 *
 * Прежний PIN убран: если он был задан раньше, при первом запуске он стирается, а блокировка остаётся включённой.
 */
class ParentalControl(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("parental", Context.MODE_PRIVATE)
    private val specialPrefs = appContext.getSharedPreferences(SpecialChannelsStore.FILE, Context.MODE_PRIVATE)

    @Volatile var locked: Boolean = true
        private set

    // Список «Особых» держим в памяти: проверка идёт по каждому каналу, читать настройки каждый раз дорого.
    @Volatile private var specialIds: Set<String> = specialPrefs.getStringSet(SpecialChannelsStore.KEY, emptySet()).orEmpty().toSet()
    // Слушатель хранится в поле: SharedPreferences держит на него только слабую ссылку.
    private val specialListener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
        if (key == SpecialChannelsStore.KEY) specialIds = sp.getStringSet(SpecialChannelsStore.KEY, emptySet()).orEmpty().toSet()
    }

    init {
        specialPrefs.registerOnSharedPreferenceChangeListener(specialListener)
        // Миграция: старый PIN больше не нужен. Блокировка после миграции остаётся включённой.
        if (prefs.contains(KEY_HASH) || prefs.contains(KEY_SALT)) {
            prefs.edit().remove(KEY_HASH).remove(KEY_SALT).putBoolean(KEY_LOCKED, true).apply()
        }
        locked = prefs.getBoolean(KEY_LOCKED, true)
    }

    /** Включить или выключить блокировку. */
    fun setLocked(value: Boolean) {
        locked = value
        prefs.edit().putBoolean(KEY_LOCKED, value).apply()
    }

    /** Закрыта ли эта категория сейчас: блокировка включена и категория взрослая. */
    fun isLockedAdult(category: String?): Boolean = locked && ChannelCategorizer.isAdultCategory(category)

    /** Закрыт ли канал: блокировка включена и он либо из взрослой категории, либо в списке «Особые». */
    fun isLockedChannel(channelId: String, category: String?): Boolean =
        locked && (ChannelCategorizer.isAdultCategory(category) || channelId in specialIds)

    private companion object {
        const val KEY_SALT = "salt"
        const val KEY_HASH = "hash"
        const val KEY_LOCKED = "locked"
    }
}
