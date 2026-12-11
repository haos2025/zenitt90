package com.platinum.ott.core

import android.content.Context
import com.platinum.ott.core.platform.isTV
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Включён ли каталог фильмов и сериалов (VOD): «Главная», «Поиск», «Сериалы», «Избранное».
 * По умолчанию: на ТВ — ВЫКЛЮЧЕН (упор на каналы, телепрограмму и плеер с субтитрами), на телефоне — включён.
 * Пока пользователь не менял переключатель сам, значение определяется типом устройства.
 * Переключатель есть только в настройках ТВ («Источники»); телефон каталог не прячет.
 */
object CatalogModeStore {
    private val _vodEnabled = MutableStateFlow(true)
    val vodEnabled: StateFlow<Boolean> = _vodEnabled.asStateFlow()
    private var loaded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("zenith_catalog_mode", Context.MODE_PRIVATE)

    /** Читает сохранённое значение один раз. Безопасно вызывать из любого места, в том числе из composable. */
    @Synchronized
    fun ensureLoaded(context: Context) {
        if (loaded) return
        try {
            val p = prefs(context)
            _vodEnabled.value =
                if (p.contains("vod_enabled")) p.getBoolean("vod_enabled", true) else !isTV(context)
        } catch (_: Exception) { /* останется значение по умолчанию */ }
        // Помечаем загруженным только после попытки: при сбое чтения следующий вызов попробует ещё раз.
        loaded = true
    }

    @Synchronized
    fun setVodEnabled(context: Context, enabled: Boolean) {
        ensureLoaded(context)
        _vodEnabled.value = enabled
        try { prefs(context).edit().putBoolean("vod_enabled", enabled).apply() } catch (_: Exception) { }
    }
}
