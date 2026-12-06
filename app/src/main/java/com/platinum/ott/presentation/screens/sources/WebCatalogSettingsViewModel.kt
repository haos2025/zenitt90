package com.platinum.ott.presentation.screens.sources

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.platinum.ott.core.SessionGraph
import com.platinum.ott.data.repository.ArchiveRow
import com.platinum.ott.data.repository.CatalogType
import com.platinum.ott.data.repository.WebCatalogConfig
import com.platinum.ott.data.repository.WebCatalogStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Итог проверки каталога для показа на экране. */
data class WebCatalogProbeUi(val running: Boolean = false, val ok: Boolean? = null, val message: String = "")

/**
 * Настройки одного каталога («Источники → Веб-архив» и дополнительные каталоги; ТВ и телефон). Какой каталог — берётся из
 * аргумента навигации «catalogId»; без аргумента — главный. Карточки на экране «Источники» работают с главным каталогом.
 */
@HiltViewModel
class WebCatalogSettingsViewModel @Inject constructor(
    private val sessionGraph: SessionGraph,
    savedState: SavedStateHandle
) : ViewModel() {
    private val store = sessionGraph.webCatalogStore
    private val hub = sessionGraph.catalogHub
    val catalogId: String = savedState.get<String>("catalogId")?.takeIf { it.isNotBlank() } ?: WebCatalogStore.DEFAULT_ID

    val config: StateFlow<WebCatalogConfig> = store.catalogs
        .map { list -> list.firstOrNull { it.id == catalogId } ?: WebCatalogConfig(id = catalogId) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, store.catalog(catalogId) ?: WebCatalogConfig(id = catalogId))

    /** Каталог удалён (на этот экран больше не нужно оставаться). */
    val exists: StateFlow<Boolean> = store.catalogs
        .map { list -> list.any { it.id == catalogId } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    private val _probe = MutableStateFlow(WebCatalogProbeUi())
    val probe: StateFlow<WebCatalogProbeUi> = _probe.asStateFlow()

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()
    fun toastShown() { _toast.value = null }

    fun update(change: (WebCatalogConfig) -> WebCatalogConfig) = store.updateCatalog(catalogId, change)

    // ---- название, тип
    fun rename(name: String) { val n = name.trim(); if (n.isNotEmpty()) update { it.copy(name = n.take(40)) } }

    /** Меняет тип каталога. Настройки рядов и фильтров сохраняются; для Archive.org без рядов подставляются готовые наборы. */
    fun setType(type: CatalogType) {
        val cur = config.value
        if (cur.type == type) return
        viewModelScope.launch {
            if (cur.isMain) sessionGraph.movieRepository.clearCatalogCache()
            update {
                it.copy(
                    type = type,
                    rows = if (type == CatalogType.ARCHIVE && it.rows.isEmpty()) ArchiveRow.PRESETS.take(3) else it.rows,
                    // Жанры прежнего источника не подходят новому — список накопится заново.
                    knownGenres = emptyList(), genreOrder = emptyList(), hiddenGenres = emptySet()
                )
            }
            clearProbe()
            _toast.value = "Тип каталога: ${type.title}"
        }
    }

    // ---- жанры
    fun toggleGenre(name: String) = update { c ->
        c.copy(hiddenGenres = if (name in c.hiddenGenres) c.hiddenGenres - name else c.hiddenGenres + name)
    }

    fun moveGenre(name: String, delta: Int) = update { c ->
        val list = c.orderedGenres().toMutableList()
        val i = list.indexOf(name)
        val j = i + delta
        if (i < 0 || j !in list.indices) return@update c
        java.util.Collections.swap(list, i, j)
        c.copy(genreOrder = list)
    }

    // ---- скрытые тайтлы
    fun restoreTitle(id: String) = store.restoreTitle(id)
    fun restoreAllTitles() = store.restoreAllTitles(catalogId)

    // ---- ряды Archive.org
    fun addRow(row: ArchiveRow) = update { it.copy(rows = it.rows + row) }
    fun addPresets(list: List<ArchiveRow>) = update { c -> c.copy(rows = c.rows + list.filter { p -> c.rows.none { it.title == p.title } }) }
    fun replaceRow(index: Int, row: ArchiveRow) = update { c -> if (index in c.rows.indices) c.copy(rows = c.rows.toMutableList().also { it[index] = row }) else c }
    fun removeRow(index: Int) = update { c -> if (index in c.rows.indices) c.copy(rows = c.rows.filterIndexed { i, _ -> i != index }) else c }
    fun moveRow(index: Int, delta: Int) = update { c ->
        val j = index + delta
        if (index !in c.rows.indices || j !in c.rows.indices) c
        else c.copy(rows = c.rows.toMutableList().also { java.util.Collections.swap(it, index, j) })
    }

    // ---- адрес / ссылка
    private fun normalized(raw: String, type: CatalogType): String? =
        if (type == CatalogType.FEED) WebCatalogStore.normalizeLink(raw) else WebCatalogStore.normalizeUrl(raw)

    fun badAddressText(type: CatalogType) =
        if (type == CatalogType.FEED) "Введите ссылку вида https://сайт.example/movies.json" else "Введите адрес вида https://сервер.example/"

    /** Проверяет каталог по введённому адресу (либо по текущим настройкам, если адрес не передан) — ничего не сохраняет. */
    fun check(rawAddress: String? = null) {
        val cur = config.value
        var cfg = cur
        if (rawAddress != null) {
            val a = normalized(rawAddress, cur.type)
            if (a == null) { _probe.value = WebCatalogProbeUi(false, false, badAddressText(cur.type)); return }
            cfg = if (cur.type == CatalogType.FEED) cur.copy(feedUrl = a) else cur.copy(url = a)
        }
        if (!cfg.isConfigured) { _probe.value = WebCatalogProbeUi(false, false, "Сначала задайте ${if (cfg.type == CatalogType.ARCHIVE) "хотя бы один ряд" else "адрес"}"); return }
        if (_probe.value.running) return
        _probe.value = WebCatalogProbeUi(running = true, message = "Проверяю… сервер на бесплатном хостинге может просыпаться до минуты")
        viewModelScope.launch {
            hub.probe(cfg)
                .onSuccess { r ->
                    val head = if (r.count == 0) null
                    else "Работает: ${r.count} тайтлов" + (if (r.pages > 1) ", страниц ${r.pages}" else "") + ", ответ за ${"%.1f".format(r.millis / 1000.0)} с." +
                        (if (r.titles.isNotEmpty()) " Например: " + r.titles.joinToString(" · ") else "")
                    _probe.value = if (head == null) WebCatalogProbeUi(false, false, "Каталог отвечает, но пуст")
                    else WebCatalogProbeUi(false, true, (listOf(head) + r.details).joinToString("\n"))
                }
                .onFailure { _probe.value = WebCatalogProbeUi(false, false, it.message ?: "Не удалось подключиться") }
        }
    }

    fun clearProbe() { _probe.value = WebCatalogProbeUi() }

    /** Сохраняет новый адрес/ссылку; возвращает текст ошибки или null. Кэш старого каталога сбрасывается, главная перезагрузится сама. */
    fun applyAddress(rawAddress: String): String? {
        val cur = config.value
        val a = normalized(rawAddress, cur.type) ?: return badAddressText(cur.type)
        if (a == (if (cur.type == CatalogType.FEED) cur.feedUrl else cur.url)) return null
        viewModelScope.launch {
            if (cur.isMain) sessionGraph.movieRepository.clearCatalogCache()
            update { if (it.type == CatalogType.FEED) it.copy(feedUrl = a) else it.copy(url = a) }
            _toast.value = if (cur.type == CatalogType.FEED) "Лента сохранена" else "Каталог переключён на новый сервер"
        }
        return null
    }

    /** «Вернуть стандартный каталог» — только у главного. */
    fun resetCatalog() {
        viewModelScope.launch {
            sessionGraph.movieRepository.clearCatalogCache()
            store.resetCatalog()
            _toast.value = "Возвращён стандартный каталог"
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            sessionGraph.movieRepository.clearCatalogCache()
            _toast.value = "Кэш веб-архива очищен"
        }
    }

    /** Удаляет дополнительный каталог (избранное и история на его тайтлы останутся, но не откроются). */
    fun deleteCatalog() {
        if (catalogId == WebCatalogStore.DEFAULT_ID) return
        store.remove(catalogId)
    }
}

/** Адрес для краткого показа: «host» или «host/путь». */
fun shortUrl(url: String): String = url.removePrefix("https://").removePrefix("http://").trimEnd('/')
