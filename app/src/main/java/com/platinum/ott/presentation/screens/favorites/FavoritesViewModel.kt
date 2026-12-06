package com.platinum.ott.presentation.screens.favorites

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.platinum.ott.core.SessionGraph
import com.platinum.ott.data.local.entity.FolderEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class FavoritesViewModel @Inject constructor(
    private val sessionGraph: SessionGraph
) : ViewModel() {
    // Записи веб-архива скрыты, пока он (или его часть: Archive.org / YouTube) выключен в настройках.
    // Каталог удалён из настроек — записи остаются видны (их можно убрать из избранного вручную).
    val favorites = combine(sessionGraph.favoritesUseCase.getAllFavorites(), sessionGraph.webCatalogStore.catalogs) { list, catalogs ->
        list.filter { f ->
            val cid = com.platinum.ott.domain.ContentIdKind.webCatalogIdOf(f.contentId) ?: return@filter true
            val cfg = catalogs.firstOrNull { it.id == cid } ?: return@filter true
            cfg.enabled && cfg.allowsKind(f.contentId)
        }
    }
    val folders = sessionGraph.favoritesUseCase.getAllFolders()

    // Постеры для СТАРЫХ записей, сохранённых с пустым poster: берём из кэша метаданных TMDB
    // (getMetadata сначала смотрит в Room, в сеть идёт только при промахе). Только для backend-контента —
    // по названию плейлистных каналов TMDB даёт случайные совпадения (см. ContentIdKind).
    private val _posterFallbacks = MutableStateFlow<Map<String, String>>(emptyMap())
    val posterFallbacks: StateFlow<Map<String, String>> = _posterFallbacks
    private val resolvingPosters = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            sessionGraph.favoritesUseCase.getAllFavorites().collect { list ->
                for (fav in list) {
                    if (!fav.poster.isNullOrBlank()) continue
                    if (!com.platinum.ott.domain.ContentIdKind.isZenithBackendContent(fav.contentId)) continue
                    if (fav.contentId in _posterFallbacks.value || !resolvingPosters.add(fav.contentId)) continue
                    launch {
                        val path = sessionGraph.tmdbRepository.getMetadata(fav.contentId, fav.title).getOrNull()?.posterPath
                        val url = com.platinum.ott.core.platform.TmdbImage.posterUrl(path, 400)
                        if (url != null) _posterFallbacks.value = _posterFallbacks.value + (fav.contentId to url)
                    }
                }
            }
        }
    }

    fun createFolder(name: String, color: String) {
        if (name.isBlank()) return
        viewModelScope.launch { sessionGraph.favoritesUseCase.createFolder(FolderEntity(name = name.trim(), color = color)) }
    }

    fun setFolderColor(folder: FolderEntity, color: String) {
        viewModelScope.launch { sessionGraph.favoritesUseCase.setFolderColor(folder.id, color) }
    }

    /**
     * Меняет местами элемент и его соседа по ТЕКУЩЕМУ отображаемому списку
     * (с учётом фильтров) и перенумеровывает весь список избранного — так
     * порядок остаётся целостным и для скрытых фильтром элементов.
     */
    fun moveFavorite(contentId: String, neighborContentId: String) {
        viewModelScope.launch {
            val list = sessionGraph.favoritesUseCase.getAllFavorites().first().toMutableList()
            val a = list.indexOfFirst { it.contentId == contentId }
            val b = list.indexOfFirst { it.contentId == neighborContentId }
            if (a < 0 || b < 0) return@launch
            java.util.Collections.swap(list, a, b)
            sessionGraph.favoritesUseCase.reorder(list.map { it.id })
        }
    }

    // Решено с пользователем: удаление папки удаляет и содержимое папки
    // целиком (не переносит фильмы/сериалы в "без папки").
    fun deleteFolder(folder: FolderEntity) {
        viewModelScope.launch { sessionGraph.favoritesUseCase.deleteFolder(folder) }
    }

    fun moveToFolder(contentId: String, folderId: Long?) {
        viewModelScope.launch { sessionGraph.favoritesUseCase.moveToFolder(contentId, folderId) }
    }

    fun setAnime(contentId: String, isAnime: Boolean) {
        viewModelScope.launch { sessionGraph.favoritesUseCase.setAnime(contentId, isAnime) }
    }

    // Единое меню на карточке в FavoritesScreen/PhoneFavoritesScreen
    // (PROMPT_FAVORITES_REDESIGN.md, п.3) — "Убрать из избранного", без
    // диалога подтверждения (симметрично с тем, как снятие с избранного уже
    // устроено на DetailScreen/SeriesEpisodesScreen).
    fun removeFavorite(contentId: String) {
        viewModelScope.launch { sessionGraph.favoritesUseCase.remove(contentId) }
    }
}
