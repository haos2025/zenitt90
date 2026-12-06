package com.platinum.ott.presentation.screens.sources

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.platinum.ott.core.SessionGraph
import com.platinum.ott.data.repository.CatalogType
import com.platinum.ott.data.repository.WebCatalogConfig
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/** Список дополнительных каталогов («Источники → Дополнительные каталоги»): добавить, порядок. Настройки каждого — на его экране. */
@HiltViewModel
class WebCatalogsViewModel @Inject constructor(sessionGraph: SessionGraph) : ViewModel() {
    private val store = sessionGraph.webCatalogStore

    val extras: StateFlow<List<WebCatalogConfig>> = store.catalogs
        .map { it.drop(1) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), store.extras())

    /** Добавляет новый каталог (выключенным, пока не настроен) и возвращает его id. */
    fun add(type: CatalogType): String = store.add(type).id

    fun move(id: String, delta: Int) = store.move(id, delta)
}

/** Подпись состояния каталога для списка. */
fun catalogStatus(c: WebCatalogConfig): String = when {
    !c.isConfigured -> "Не настроен"
    c.enabled -> "Включён"
    else -> "Выключен"
}
