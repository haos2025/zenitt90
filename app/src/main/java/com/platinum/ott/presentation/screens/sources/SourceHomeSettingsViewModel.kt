package com.platinum.ott.presentation.screens.sources

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.platinum.ott.core.SessionGraph
import com.platinum.ott.data.local.entity.PlaylistSourceEntity
import com.platinum.ott.data.repository.HomeSourceStore
import com.platinum.ott.data.repository.SourceHomeSettings
import com.platinum.ott.domain.model.Movie
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Группа плейлиста (group-title) в списке «Группы на главной». */
data class HomeGroupItem(val name: String, val count: Int, val enabled: Boolean)

data class SourceHomeUi(
    val loading: Boolean = true,
    /** Источники с каталогом (id, имя) — для переключателя вверху экрана. */
    val sources: List<Pair<String, String>> = emptyList(),
    val selectedId: String? = null,
    val settings: SourceHomeSettings = SourceHomeSettings(),
    val groups: List<HomeGroupItem> = emptyList(),
    val stats: String = "",
    val lastRefreshedAt: Long? = null,
    val refreshing: Boolean = false
)

/** «Мой плейлист → Настройки на главной»: настройки одного выбранного источника и список его групп. */
@HiltViewModel
class SourceHomeSettingsViewModel @Inject constructor(
    private val sessionGraph: SessionGraph,
    savedStateHandle: SavedStateHandle
) : ViewModel() {
    private val store: HomeSourceStore get() = sessionGraph.homeSourceStore
    private val repo get() = sessionGraph.playlistSourceRepository

    private val _ui = MutableStateFlow(SourceHomeUi())
    val ui: StateFlow<SourceHomeUi> = _ui.asStateFlow()

    private var movies: List<Movie> = emptyList()
    private var sources: List<PlaylistSourceEntity> = emptyList()
    private var selectedId: String? = savedStateHandle.get<String>("sourceId")?.takeIf { it.isNotBlank() }

    init {
        load()
        viewModelScope.launch { store.state.collect { rebuild() } }
    }

    private fun load() {
        viewModelScope.launch {
            val all = try { repo.getAll() } catch (_: Exception) { emptyList() }
            val withCatalog = all.filter { (try { repo.getContentCount(it.id) } catch (_: Exception) { 0 }) > 0 }
            sources = withCatalog
            movies = try { sessionGraph.getPlaylistCatalogUseCase.executeGroupedBySeries() } catch (_: Exception) { emptyList() }
            if (selectedId == null || sources.none { it.id == selectedId }) selectedId = sources.firstOrNull()?.id
            rebuild(loading = false)
        }
    }

    private fun displayedGroups(id: String, st: SourceHomeSettings): List<HomeGroupItem> {
        val counts = movies.filter { it.sourceId == id }.groupingBy { it.genre.ifBlank { "Мой плейлист" } }.eachCount()
        val ordered = st.groupOrder.filter { it in counts } +
            counts.entries.filter { it.key !in st.groupOrder }.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key }
        return ordered.map { HomeGroupItem(it, counts[it] ?: 0, it in st.enabledGroups) }
    }

    private fun rebuild(loading: Boolean = _ui.value.loading) {
        val id = selectedId
        val st = store.get(id)
        val groups = if (id == null) emptyList() else displayedGroups(id, st)
        val mine = if (id == null) emptyList() else movies.filter { it.sourceId == id }
        val series = mine.count { it.seriesId != null }
        val src = sources.firstOrNull { it.id == id }
        _ui.value = _ui.value.copy(
            loading = loading,
            sources = sources.map { it.id to it.label },
            selectedId = id,
            settings = st,
            groups = groups,
            stats = "${mine.size - series} фильмов · $series сериалов",
            lastRefreshedAt = src?.lastRefreshedAt
        )
    }

    fun select(id: String) { selectedId = id; rebuild() }

    private fun change(f: (SourceHomeSettings) -> SourceHomeSettings) {
        val id = selectedId ?: return
        store.update(id, f)
    }

    fun setShowOnHome(v: Boolean) = change { it.copy(showOnHome = v) }
    fun setContinueRow(v: Boolean) = change { it.copy(continueRow = v) }
    fun setHideWatched(v: Boolean) = change { it.copy(hideWatched = v) }
    fun cycleShape() = change { it.copy(shape = it.shape.next()) }
    fun cycleSort() = change { it.copy(sort = it.sort.next()) }
    fun cyclePerRow() = change { it.copy(perRow = it.nextPerRow()) }

    fun toggleGroup(name: String) = change { st ->
        st.copy(enabledGroups = if (name in st.enabledGroups) st.enabledGroups - name else st.enabledGroups + name)
    }

    /** Сдвигает группу выше (-1) или ниже (+1); сохраняется весь показанный порядок. */
    fun moveGroup(name: String, delta: Int) {
        val id = selectedId ?: return
        val names = displayedGroups(id, store.get(id)).map { it.name }.toMutableList()
        val i = names.indexOf(name)
        val j = i + delta
        if (i < 0 || j < 0 || j >= names.size) return
        names[i] = names[j].also { names[j] = names[i] }
        store.update(id) { it.copy(groupOrder = names) }
    }

    fun refreshNow() {
        val id = selectedId ?: return
        if (_ui.value.refreshing) return
        viewModelScope.launch {
            _ui.value = _ui.value.copy(refreshing = true)
            try { repo.refresh(id, forceRefresh = true) } catch (_: Exception) { }
            val all = try { repo.getAll() } catch (_: Exception) { emptyList() }
            sources = all.filter { s -> sources.any { it.id == s.id } }
            movies = try { sessionGraph.getPlaylistCatalogUseCase.executeGroupedBySeries() } catch (_: Exception) { movies }
            _ui.value = _ui.value.copy(refreshing = false)
            rebuild()
        }
    }
}
