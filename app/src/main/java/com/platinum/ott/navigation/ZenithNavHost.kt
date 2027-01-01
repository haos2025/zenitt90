package com.platinum.ott.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.platinum.ott.presentation.screens.home.HomeScreen
import com.platinum.ott.presentation.components.TvSidebarOverlay
import com.platinum.ott.presentation.components.TvWithSidebar
import com.platinum.ott.presentation.phone.screens.PhoneWithBottomBar
import com.platinum.ott.presentation.screens.detail.DetailScreen
import com.platinum.ott.presentation.screens.person.PersonDetailScreen
import com.platinum.ott.presentation.screens.player.PlayerScreen
import com.platinum.ott.presentation.screens.sources.SourceFilter
import com.platinum.ott.presentation.screens.epg.EpgSettingsScreen
import com.platinum.ott.presentation.phone.screens.PhoneEpgSettingsScreen
import com.platinum.ott.presentation.screens.sources.SourcesScreen
import com.platinum.ott.presentation.screens.sources.SourceHomeSettingsScreen
import com.platinum.ott.presentation.phone.screens.PhoneSourceHomeSettingsScreen
import com.platinum.ott.presentation.screens.sources.AddSourceScreen
import com.platinum.ott.presentation.screens.favorites.FavoritesScreen
import com.platinum.ott.presentation.screens.history.HistoryScreen
import com.platinum.ott.presentation.screens.settings.SettingsScreen
import com.platinum.ott.presentation.screens.cache.CacheManagementScreen
import com.platinum.ott.presentation.screens.sync.SyncPairingScreen
import com.platinum.ott.presentation.screens.plugins.PluginCatalogScreen
import com.platinum.ott.presentation.screens.plugins.PluginDetailScreen
import com.platinum.ott.presentation.screens.channels.ChannelsBrowseScreen
import com.platinum.ott.presentation.screens.channels.ChannelsHubScreen
import com.platinum.ott.presentation.screens.epg.EpgGridScreen
import com.platinum.ott.presentation.phone.screens.PhoneChannelsBrowseScreen
import com.platinum.ott.presentation.phone.screens.PhoneEpgGridScreen
import com.platinum.ott.presentation.phone.screens.PhoneHomeScreen
import com.platinum.ott.presentation.phone.screens.PhoneDetailScreen
import com.platinum.ott.presentation.phone.screens.PhoneFavoritesScreen
import com.platinum.ott.presentation.phone.screens.PhoneHistoryScreen
import com.platinum.ott.presentation.phone.screens.PhoneSettingsScreen
import com.platinum.ott.presentation.phone.screens.PhoneSettingsCategoryScreen
import com.platinum.ott.presentation.phone.screens.PhonePlayerScreen
import com.platinum.ott.presentation.phone.screens.PhonePluginCatalogScreen
import com.platinum.ott.presentation.phone.screens.PhonePluginDetailScreen
import com.platinum.ott.presentation.phone.screens.PhoneSearchScreen
import com.platinum.ott.presentation.phone.screens.PhoneSeriesListScreen
import com.platinum.ott.presentation.phone.screens.PhoneSeriesEpisodesScreen
import com.platinum.ott.presentation.phone.screens.PhoneCacheManagementScreen
import com.platinum.ott.presentation.phone.screens.PhoneSourcesScreen
import com.platinum.ott.presentation.phone.screens.PhoneAddSourceScreen
import com.platinum.ott.presentation.phone.screens.PhonePersonDetailScreen
import com.platinum.ott.presentation.screens.feed.FeedCategoryScreen

@Composable
fun ZenithNavHost(startDestination: String, isTV: Boolean, modifier: Modifier = Modifier, navController: NavHostController = rememberNavController()) {
    // На ТВ экраны меняются мгновенно: стандартное затухание 700 мс держит в композиции ОБА экрана сразу, и на
    // слабой приставке («Xiaomi TV Stick») переходы — между списком каналов и плеером, между разделами — выглядят
    // как тормоза. На телефоне — прежнее поведение (то же затухание, что было по умолчанию).
    // Для отчёта об аварии: на каком экране были.
    androidx.compose.runtime.DisposableEffect(navController) {
        val listener = androidx.navigation.NavController.OnDestinationChangedListener { _, d, _ -> com.platinum.ott.core.CrashContext.route = d.route }
        navController.addOnDestinationChangedListener(listener)
        onDispose { navController.removeOnDestinationChangedListener(listener) }
    }
    NavHost(
        navController = navController, startDestination = startDestination, modifier = modifier,
        enterTransition = { if (isTV) EnterTransition.None else fadeIn(animationSpec = tween(700)) },
        exitTransition = { if (isTV) ExitTransition.None else fadeOut(animationSpec = tween(700)) },
        popEnterTransition = { if (isTV) EnterTransition.None else fadeIn(animationSpec = tween(700)) },
        popExitTransition = { if (isTV) ExitTransition.None else fadeOut(animationSpec = tween(700)) }
    ) {
        // Заменяет прежний "setup" (одноразовая настройка одного источника,
        // тупиковый route без нормальной навигации) — PROMPT_SOURCES_SCREEN.md.
        // "sources" достижим из Настроек в любой момент, не только при
        // первом запуске (startDestination всегда "home", см. MainActivity.kt
        // и комментарий у "home" ниже про NAVIGATION_SIDEBAR).
        composable("sources") {
            // Все источники одним списком (каналы и фильмы/сериалы). Вкладка «Источники» в «Каналах» убрана.
            TvMenu(isTV, navController) {
                if (isTV) SourcesScreen(
                    onBackPressed = { navController.popBackStack() },
                    onAddSourceClick = { navController.navigate("add_source") },
                    onOpenHomeSettings = { id -> navController.navigate("source_home?sourceId=$id") },
                    onOpenWebCatalog = { navController.navigate("web_catalog_settings") },
                    onOpenWebCatalogs = { navController.navigate("web_catalogs") }
                )
                else PhoneSourcesScreen(navController, onAddSourceClick = { navController.navigate("add_source") })
            }
        }
        // «Источники → Веб-архив»: каталог с сервера Zenith — включение, адрес сервера, ряды, фильтры, скрытые тайтлы.
        // catalogId не задан — главный каталог; «wc2», «wc3»… — дополнительные.
        composable(
            route = "web_catalog_settings?catalogId={catalogId}",
            arguments = listOf(navArgument("catalogId") { type = NavType.StringType; nullable = true; defaultValue = null })
        ) {
            TvMenu(isTV, navController) {
                if (isTV) com.platinum.ott.presentation.screens.sources.WebCatalogSettingsScreen(onBack = { navController.popBackStack() })
                else com.platinum.ott.presentation.phone.screens.PhoneWebCatalogSettingsScreen(navController)
            }
        }
        // «Источники → Дополнительные каталоги»: список, добавление, порядок.
        composable("web_catalogs") {
            TvMenu(isTV, navController) {
                if (isTV) com.platinum.ott.presentation.screens.sources.WebCatalogsScreen(
                    onBack = { navController.popBackStack() },
                    onOpen = { id -> navController.navigate("web_catalog_settings?catalogId=$id") }
                )
                else com.platinum.ott.presentation.phone.screens.PhoneWebCatalogsScreen(navController)
            }
        }
        // «Мой плейлист → Настройки на главной» (из меню «⋮» источника): показ источника, ряды, группы.
        composable(
            route = "source_home?sourceId={sourceId}",
            arguments = listOf(navArgument("sourceId") { type = NavType.StringType; nullable = true; defaultValue = null })
        ) {
            TvMenu(isTV, navController) {
                if (isTV) SourceHomeSettingsScreen(onBack = { navController.popBackStack() })
                else PhoneSourceHomeSettingsScreen(navController)
            }
        }
        // «Настройки → Обслуживание → Журнал ошибок»: сбои плеера/сети/аварии, читаются прямо на экране.
        composable("error_log") {
            TvMenu(isTV, navController) {
                if (isTV) com.platinum.ott.presentation.screens.logs.ErrorLogScreen(onBack = { navController.popBackStack() })
                else com.platinum.ott.presentation.phone.screens.PhoneErrorLogScreen(navController)
            }
        }
        // «Настройки → Воспроизведение → Назначение кнопок» (только ТВ).
        composable("remote_keys") {
            TvMenu(isTV, navController) { com.platinum.ott.presentation.screens.settings.RemoteKeysScreen() }
        }
        // «Настройки → Телепрограмма (EPG)»: статус загрузки, журнал, «Обновить сейчас».
        composable("epg_settings") {
            TvMenu(isTV, navController) { if (isTV) EpgSettingsScreen() else PhoneEpgSettingsScreen(navController) }
        }
        composable(
            route = "add_source?hint={hint}",
            arguments = listOf(navArgument("hint") { type = NavType.StringType; nullable = true; defaultValue = null })
        ) { entry ->
            TvMenu(isTV, navController) {
                if (isTV) AddSourceScreen(onDone = { navController.popBackStack() }, entryHint = entry.arguments?.getString("hint"))
                else PhoneAddSourceScreen(navController, onDone = { navController.popBackStack() }, entryHint = entry.arguments?.getString("hint"))
            }
        }
        // PROMPT_IPTV_FOUNDATION.md, подзадача "UI слияния каналов" — тот
        // же уровень вложенности, что и "add_source" выше: достижим из
        // Настроек (см. SettingsScreen.kt), не из NavSidebar/PhoneBottomBar
        // (те же соображения, что и у "sources" — нишевая функция, не
        // основная навигация).
        // РЕДИЗАЙН (разбор IPTV с нуля, вариант B — просмотр отдельно от
        // управления): "channels" теперь ведёт на ChannelsBrowseScreen —
        // это основной путь "посмотреть телевизор" (сетка логотипов по
        // категориям), а не нишевая функция из Настроек, как раньше.
        // Административная часть (переименовать/слить/удалить/подписка) —
        // отдельный route "channels_manage", туда ведёт кнопка "Управление"
        // прямо с этого экрана, а также SettingsScreen.kt.
        composable(
            "channels?tab={tab}&edit={edit}",
            arguments = listOf(
                navArgument("tab") { type = NavType.StringType; defaultValue = "watch" },
                navArgument("edit") { type = NavType.BoolType; defaultValue = false }
            )
        ) { entry ->
            // Одна боковая панель: меню разделов НЕ занимает места рядом с панелями каналов (категории/сведения),
            // а появляется поверх по «Влево» от самой левой панели — иначе две панели конкурировали за «Влево/Назад».
            if (isTV) TvSidebarOverlay(navController) {
                ChannelsHubScreen(
                    initialTab = "watch",
                    initialEdit = entry.arguments?.getBoolean("edit") ?: false,
                    onBackPressed = { navController.popBackStack() },
                    onPlayChannel = { navController.navigate("player/$it") },
                    onAddSourceClick = { navController.navigate("add_source") },
                    onOpenSources = { navController.navigate("sources") },
                    onOpenEpg = { navController.navigate("epg_grid") }
                )
            }
            else PhoneWithBottomBar(navController) {
                PhoneChannelsBrowseScreen(
                    onBackPressed = { navController.popBackStack() },
                    onPlayChannel = { navController.navigate("player/$it") },
                    onOpenEpgGrid = { navController.navigate("epg_grid") },
                    onAddSourceClick = { navController.navigate("add_source") },
                    onOpenSources = { navController.navigate("sources") },
                    initialEdit = entry.arguments?.getBoolean("edit") ?: false
                )
            }
        }
        composable("channels_manage") {
            // «Управление» заменено режимом «Править» внутри «Каналы» (ТВ — этап 2, телефон — этап 5).
            RedirectOnce(navController, from = "channels_manage", to = "channels?tab=watch&edit=true")
        }
        // PROMPT_EPG.md, подзадача 4 — тот же уровень вложенности, что и
        // "channels" выше (обычная кнопка "Назад", достижим из ChannelsBrowseScreen,
        // не из NavSidebar/PhoneBottomBar — та же логика "нишевый экран",
        // что и у "channels"/"sources").
        composable("epg_grid") {
            val onPlayCatchup: (String, Long, Long) -> Unit = { channelId, start, end ->
                navController.navigate("player/$channelId?catchupStart=$start&catchupEnd=$end")
            }
            if (isTV) TvWithSidebar(navController) { EpgGridScreen(onBackPressed = { navController.popBackStack() }, onPlayChannel = { navController.navigate("player/$it") }, onPlayCatchup = onPlayCatchup) }
            else PhoneWithBottomBar(navController) { PhoneEpgGridScreen(onBackPressed = { navController.popBackStack() }, onPlayChannel = { navController.navigate("player/$it") }, onPlayCatchup = onPlayCatchup) }
        }
        // PROMPT_NAVIGATION_SIDEBAR.md — HomeScreen (TV) больше не получает
        // отдельные onSettingsClick/onFavoritesClick/onHistoryClick/
        // onSearchClick/onSeriesClick: локальный ряд кнопок убран целиком,
        // навигацию по вкладкам берёт на себя постоянный сайдбар
        // (NavSidebar.kt), которому нужен сам navController. "Сериалы" как
        // отдельный переход с Home не переехал в сайдбар — эту роль теперь
        // играет вкладка-фильтр внутри ленты (см. HomeScreen.kt).
        composable("home") { if (isTV) HomeScreen(navController = navController, onMovieClick = { navController.navigate("detail/$it") }) else PhoneHomeScreen(navController) }
        // Лента подборок на TMDB (как плагин SURS для Lampa): ряды, плитки стримингов/жанров/студий.
        // Отдельной ленты больше нет — она стала главной. Маршрут оставлен как перенаправление (старые ссылки/ярлыки).
        // «Ещё ›» у ряда каталога/плейлиста: все карточки ряда отдельным экраном.
        composable("catalog_row") {
            TvMenu(isTV, navController) { com.platinum.ott.presentation.screens.home.CatalogRowScreen(navController, isTV) }
        }
        composable("feed") {
            androidx.compose.runtime.LaunchedEffect(Unit) {
                navController.navigate("home") { popUpTo("feed") { inclusive = true }; launchSingleTop = true }
            }
        }
        composable(
            "feed_category?title={title}&types={types}&filter={filter}&votes={votes}",
            arguments = listOf(
                navArgument("title") { type = NavType.StringType; defaultValue = "" },
                navArgument("types") { type = NavType.StringType; defaultValue = "movie,tv" },
                navArgument("filter") { type = NavType.StringType; defaultValue = "" },
                navArgument("votes") { type = NavType.IntType; defaultValue = 0 }
            )
        ) {
            TvMenu(isTV, navController) { FeedCategoryScreen(navController, isTv = isTV) }
        }
        composable("detail/{movieId}", arguments = listOf(navArgument("movieId") { type = NavType.StringType })) { entry ->
            val id = entry.arguments?.getString("movieId") ?: return@composable
            // Живой канал ("ch_") не имеет карточки фильма (бэкенд отвечает 404) —
            // записи истории/«Продолжить просмотр» ведут сюда же, поэтому одним
            // перехватом уводим сразу в плеер, не рисуя карточку.
            // Записи внешнего плеера («exth_…») тоже без карточки: у них есть только ссылка и позиция.
            if (id.startsWith("ch_") || id.startsWith("exth_")) {
                LaunchedEffect(id) { navController.navigate("player/$id") { popUpTo("detail/{movieId}") { inclusive = true } } }
                return@composable
            }
            TvMenu(isTV, navController) {
            if (isTV) DetailScreen(
                movieId = id,
                onPlayClick = { navController.navigate("player/$id") },
                onBackPressed = { navController.popBackStack() },
                // Эпизод сериала — см. DetailViewModel.load()/DetailScreen.kt.
                // popUpTo убирает саму карточку-редирект из бэкстека — иначе
                // "Назад" с экрана сериала вернул бы на пустой промежуточный шаг.
                onNavigateToSeries = { seriesId -> navController.navigate("series/$seriesId") { popUpTo("detail/{movieId}") { inclusive = true } } },
                // "Смотрите также" — переход на найденную по названию карточку
                // (см. DetailViewModel.findInCatalog()/RecommendationsRow.kt).
                onNavigateToMovie = { foundId -> navController.navigateContent("detail/$foundId") },
                // Экран актёра (подзадача 4) — CastRow.kt был осознанно
                // некликабельным ("актёр никуда не ведёт"), теперь ведёт сюда.
                onNavigateToPerson = { personId -> navController.navigateContent("person/$personId") },
                onNavigateToTmdb = { tid, isTv -> navController.navigateContent("tmdb/${if (isTv) "tv" else "movie"}/$tid") }
            ) else PhoneDetailScreen(id, navController)
            }
        }
        // Фильм/сериал из «Смотрите также», которого нет в каталоге: карточка из TMDB, воспроизведение неактивно.
        composable("tmdb/{kind}/{tmdbId}", arguments = listOf(
            navArgument("kind") { type = NavType.StringType },
            navArgument("tmdbId") { type = NavType.IntType }
        )) { entry ->
            val isTvKind = entry.arguments?.getString("kind") == "tv"
            val tid = entry.arguments?.getInt("tmdbId") ?: return@composable
            val key = "tmdb_${if (isTvKind) "tv" else "movie"}_$tid"
            TvMenu(isTV, navController) {
                if (isTV) com.platinum.ott.presentation.screens.detail.DetailScreen(
                    movieId = key,
                    tmdbId = tid,
                    tmdbIsTv = isTvKind,
                    onPlayClick = {},
                    onBackPressed = { navController.popBackStack() },
                    onNavigateToMovie = { foundId -> navController.navigateContent("detail/$foundId") },
                    onNavigateToPerson = { personId -> navController.navigateContent("person/$personId") },
                    onNavigateToTmdb = { t, tv -> navController.navigateContent("tmdb/${if (tv) "tv" else "movie"}/$t") }
                ) else PhoneDetailScreen(movieId = key, navController = navController, tmdbId = tid, tmdbIsTv = isTvKind)
            }
        }
        composable("person/{personId}", arguments = listOf(navArgument("personId") { type = NavType.IntType })) { entry ->
            val personId = entry.arguments?.getInt("personId") ?: return@composable
            TvMenu(isTV, navController) {
                if (isTV) PersonDetailScreen(
                    personId = personId,
                    onBackPressed = { navController.popBackStack() },
                    onNavigateToMovie = { foundId -> navController.navigateContent("detail/$foundId") },
                    onNavigateToTmdb = { tid, isTv -> navController.navigateContent("tmdb/${if (isTv) "tv" else "movie"}/$tid") }
                ) else PhonePersonDetailScreen(personId, navController)
            }
        }
        composable(
            "player/{movieId}?variantUrl={variantUrl}&catchupStart={catchupStart}&catchupEnd={catchupEnd}",
            arguments = listOf(
                navArgument("movieId") { type = NavType.StringType },
                // Выбор озвучки/варианта в едином окне сериала (см.
                // SeriesEpisodesScreen.kt) — если у эпизода несколько
                // StreamVariant'ов, пользователь выбирает один ДО того, как
                // откроется плеер, а не после (плеер и так умеет
                // переключать качество/озвучку в процессе, но тут выбор
                // делается заранее, до старта воспроизведения). Пустая
                // строка вместо null — NavType.StringType в этой версии
                // Navigation Compose не поддерживает nullable по умолчанию
                // без доп. NavType, а пустая строка как "нет
                // предпочтения" не пересекается с реальными URL.
                navArgument("variantUrl") { type = NavType.StringType; defaultValue = "" },
                // PROMPT_EPG.md, подзадача 5 — оба приходят ВМЕСТЕ (см.
                // EpgGridScreen.kt/PhoneEpgGridScreen.kt, единственный
                // источник этого перехода) или не приходят вообще; та же
                // причина пустой строки вместо null, что и у variantUrl —
                // millis всегда положительны, пустая строка с ними не
                // пересекается.
                navArgument("catchupStart") { type = NavType.StringType; defaultValue = "" },
                navArgument("catchupEnd") { type = NavType.StringType; defaultValue = "" }
            )
        ) { entry ->
            val id = entry.arguments?.getString("movieId") ?: return@composable
            val variantUrl = entry.arguments?.getString("variantUrl")?.ifBlank { null }
            val catchupStart = entry.arguments?.getString("catchupStart")?.toLongOrNull()
            val catchupEnd = entry.arguments?.getString("catchupEnd")?.toLongOrNull()
            if (isTV) PlayerScreen(movieId = id, preferredVariantUrl = variantUrl, catchupStartMillis = catchupStart, catchupEndMillis = catchupEnd, onOpenEpg = { navController.navigate("epg_grid") }, onBackPressed = { navController.popBackStack() })
            else PhonePlayerScreen(id, navController, preferredVariantUrl = variantUrl, catchupStartMillis = catchupStart, catchupEndMillis = catchupEnd)
        }
        composable("settings") { if (isTV) SettingsScreen(navController = navController, onCacheManagementClick = { navController.navigate("cache_management") }, onForceOtaUpdateClick = {}, onPluginsClick = { navController.navigate("plugins") }, onSyncClick = { navController.navigate("sync_pairing") }, onSourcesClick = { navController.navigate("sources") }, onEpgClick = { navController.navigate("epg_settings") }, onErrorLogClick = { navController.navigate("error_log") }, onRemoteKeysClick = { navController.navigate("remote_keys") }) else PhoneSettingsScreen(navController) }
        // PROMPT_CACHE_MANAGEMENT.md — заменяет прежнюю единственную кнопку
        // "Очистить кэш" на TV (её вообще не было на телефоне). Один и тот
        // же CacheManagementViewModel под обеими версиями UI.
        composable("cache_management") { TvMenu(isTV, navController) { if (isTV) CacheManagementScreen(onBackPressed = { navController.popBackStack() }) else PhoneCacheManagementScreen(navController) } }
        composable("sync_pairing") {
            TvMenu(isTV, navController) {
                SyncPairingScreen(onBackPressed = { navController.popBackStack() })
            }
        }
        composable("favorites") { if (isTV) FavoritesScreen(navController = navController, onItemClick = { fav -> if (fav.contentType == "SERIES") navController.navigate("series/${fav.contentId}") else navController.navigate("detail/${fav.contentId}") }) else PhoneFavoritesScreen(navController) }
        composable("history") { if (isTV) HistoryScreen(navController = navController, onMovieClick = { navController.navigate("detail/$it") }) else PhoneHistoryScreen(navController) }
        // Plugin screens
        composable("settings_page/{cat}") { entry -> PhoneSettingsCategoryScreen(navController, entry.arguments?.getString("cat")) }
        composable("plugins") { TvMenu(isTV, navController) { if (isTV) PluginCatalogScreen(onBackPressed = { navController.popBackStack() }, onPluginClick = { navController.navigate("plugin/$it") }) else PhonePluginCatalogScreen(navController) } }
        composable("search?q={q}", arguments = listOf(navArgument("q") { type = NavType.StringType; defaultValue = "" })) { entry ->
            val q = entry.arguments?.getString("q") ?: ""
            if (isTV) com.platinum.ott.presentation.screens.search.SearchScreen(navController = navController, onBackPressed = { navController.popBackStack() }, onMovieClick = { navController.navigate("detail/$it") }, initialQuery = q)
            else PhoneSearchScreen(navController, initialQuery = q)
        }
        composable("series") {
            if (isTV) TvWithSidebar(navController) { com.platinum.ott.presentation.screens.series.SeriesListScreen(onBackPressed = { navController.popBackStack() }, onSeriesClick = { navController.navigate("series/$it") }) }
            else PhoneWithBottomBar(navController) { PhoneSeriesListScreen(navController) }
        }
        composable("series/{seriesId}", arguments = listOf(navArgument("seriesId") { type = NavType.StringType })) { entry ->
            val seriesId = entry.arguments?.getString("seriesId") ?: return@composable
            // navigateToPlayer — общий для TV/телефона способ собрать
            // "player/{id}?variantUrl=..." с корректным кодированием URL
            // (сам variantUrl может содержать "&"/"?" и т.д.).
            val navigateToPlayer: (String, String?) -> Unit = { episodeId, variantUrl ->
                val route = if (variantUrl != null) "player/$episodeId?variantUrl=${android.net.Uri.encode(variantUrl)}" else "player/$episodeId"
                navController.navigate(route)
            }
            TvMenu(isTV, navController) {
                // ТВ: сериал открывается в едином окне «Деталь» (шапка + серии), отдельный экран серий не используется.
                if (isTV) com.platinum.ott.presentation.screens.detail.DetailScreen(
                    movieId = seriesId,
                    seriesId = seriesId,
                    onPlayClick = {},
                    onBackPressed = { navController.popBackStack() },
                    onNavigateToMovie = { foundId -> navController.navigateContent("detail/$foundId") },
                    onNavigateToPerson = { personId -> navController.navigateContent("person/$personId") },
                    onNavigateToTmdb = { tid, isTv -> navController.navigateContent("tmdb/${if (isTv) "tv" else "movie"}/$tid") },
                    onPlayEpisode = navigateToPlayer
                )
                else PhoneDetailScreen(movieId = seriesId, navController = navController, seriesId = seriesId)
            }
        }
        composable("plugin/{pluginId}", arguments = listOf(navArgument("pluginId") { type = NavType.StringType })) { entry ->
            val id = entry.arguments?.getString("pluginId") ?: return@composable
            TvMenu(isTV, navController) { if (isTV) PluginDetailScreen(pluginId = id, onBackPressed = { navController.popBackStack() }) else PhonePluginDetailScreen(id, navController) }
        }
    }
}

/** Одноразовое перенаправление со старого маршрута; сам старый экран из стека убирается. */
@Composable
private fun RedirectOnce(navController: NavHostController, from: String, to: String) {
    LaunchedEffect(Unit) {
        navController.navigate(to) {
            popUpTo(from) { inclusive = true }
            launchSingleTop = true
        }
    }
}

/** На ТВ даёт экрану без своей боковой панели вызов меню стрелкой влево (см. TvSidebarOverlay); на телефоне — без изменений. */
@Composable
private fun TvMenu(isTV: Boolean, navController: NavHostController, content: @Composable () -> Unit) {
    if (isTV) TvSidebarOverlay(navController, content) else content()
}
