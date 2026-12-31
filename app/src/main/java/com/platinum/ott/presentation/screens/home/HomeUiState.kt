package com.platinum.ott.presentation.screens.home

import com.platinum.ott.domain.model.Movie

sealed interface HomeUiState {
    object Loading : HomeUiState
    data class Success(
        val movies: List<Movie>,
        val page: Int,
        val totalPages: Int,
        val isOffline: Boolean = false,
        val isLoadingMore: Boolean = false,
        // PROMPT_HOME_LOADING_FIX.md, п.1 — true в промежуточном состоянии
        // "плейлист уже показан, backend-каталог (Render free tier, может
        // "спать" 15-60с) ещё грузится". HomeScreen/PhoneHomeScreen рисуют по
        // этому флагу лёгкий индикатор поверх уже видимого списка, а не
        // полноэкранный Loading — сам список должен остаться на месте.
        val isBackendLoading: Boolean = false
    ) : HomeUiState
    data class Error(val message: String) : HomeUiState
}

// Решение 5 (вкладки-фильтры Всё/Фильмы/Сериалы/Каналы) — фильтр по уже
// известному на клиенте типу контента, ничего нового не считаем и не
// запрашиваем повторно с сервера.
enum class HomeContentFilter(val label: String) {
    ALL("Всё"), MOVIES("Фильмы"), SERIES("Сериалы"), CHANNELS("Каналы"), PLAYLIST("Мой плейлист")
}

// Сериал определяем по самому содержимому, а не только по seriesId: у записей каталога Zenith и у части
// плейлистов seriesId нет, но видно по номеру сезона/серии, по шаблону S01E02 / «2 сезон» / «серия 5» в названии
// или по жанру «Сериал». Если сервер ничего такого не сообщил — запись остаётся фильмом.
private val SERIES_TITLE_RE = Regex(
    "(?i)(?<![a-z])s\\d{1,2}\\s?e\\d{1,3}(?!\\d)|\\d{1,2}\\s*-?\\s*(сезон|серия|сер\\.)|(сезон|серия|season|episode)\\s*\\d"
)

val Movie.isSeriesContent: Boolean
    get() = seriesId != null || seasonNumber != null || episodeNumber != null ||
        genre.contains("сериал", ignoreCase = true) || SERIES_TITLE_RE.containsMatchIn(title)

fun Movie.matchesFilter(filter: HomeContentFilter): Boolean = when (filter) {
    HomeContentFilter.ALL -> true
    // seriesId заполняется только для эпизодов из Xtream/M3U (см. комментарий
    // в Movie.kt) — для backend-фильмов всегда null, поэтому "не эпизод"
    // здесь и есть практическое определение "Фильмы".
    HomeContentFilter.MOVIES -> !isSeriesContent
    HomeContentFilter.SERIES -> isSeriesContent
    // ФИКС (аудит): Channel/ChannelStream теперь реализованы, но это не
    // Movie — засовывать канал в фильтр этого списка means either false
    // (было раньше, вкладка гарантированно пустая) либо неверная эвристика.
    // Правильное решение — HomeScreen.kt перехватывает клик по этой вкладке
    // ДО того, как selectedFilter вообще станет CHANNELS, и ведёт на
    // отдельный экран "channels" с настоящими данными. Эта ветка поэтому
    // недостижима в обычном потоке — оставлена как safe-default на случай,
    // если кто-то выставит фильтр в этот кейс в обход HomeScreen.kt.
    HomeContentFilter.CHANNELS -> false
    // «Мой плейлист» — только то, что пришло из собственных источников (m3u/Xtream).
    HomeContentFilter.PLAYLIST -> isPlaylistSourced
}

// Решение 4 ("Мой плейлист" визуально отличается) — тот же признак, что уже
// разводит источники в GetPlayableUrlUseCase.PLAYLIST_PREFIXES (private там,
// дублируем здесь по той же причине, что и tmdbEligiblePrefixes в
// HomeViewModel — вынести в общее место при следующей структурной правке).
//
// Тот же баг, что уже нашёлся и починен в GetPlayableUrlUseCase.kt/
// MovieRepositoryImpl.kt: id собственного плейлиста теперь имеет вид
// "<UUID источника>_m3u_N" — substringBefore('_') на UUID возвращал сам
// UUID, не совпадал с "m3u"/"xt", и плейлист-контент переставал получать
// метку "Мой плейлист". Проверяем подстрокой, а не только первым сегментом.
val Movie.isPlaylistSourced: Boolean
    get() = id.startsWith("m3u_") || id.contains("_m3u_") || id.startsWith("xt_") || id.contains("_xt_")
