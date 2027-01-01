package com.platinum.ott.presentation.screens.channels

import com.platinum.ott.presentation.components.focusRingColor

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Opacity
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Stars
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import com.platinum.ott.presentation.components.TvPillButton
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import coil.compose.AsyncImage
import com.platinum.ott.core.platform.safeRequestFocus
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.BorderStroke
import androidx.tv.material3.*
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.data.repository.ChannelNameMatcher
import com.platinum.ott.data.repository.ChannelUiItem
import com.platinum.ott.data.repository.HiddenChannelsStore
import com.platinum.ott.data.repository.SpecialChannelsStore
import com.platinum.ott.presentation.components.TvConfirmDialog
import com.platinum.ott.presentation.components.zenithFocusBorder
import com.platinum.ott.ui.theme.ZenithFocusContainerActive
import com.platinum.ott.ui.theme.CardSection
import com.platinum.ott.ui.theme.CardStyle
import com.platinum.ott.ui.theme.LocalAppearance
import com.platinum.ott.ui.theme.MotionSettings
import com.platinum.ott.ui.theme.ZenithDurationMedium
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithShapeSmall
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val ALL_CATEGORY = "__all__"
private const val FAV_CATEGORY = "__fav__"
private const val RECENT_CATEGORY = "__recent__"
/** Значение [ChannelsBrowseScreen] `startCategory`: открыть сразу на «Недавних» (для кнопки пульта «Недавние каналы»). */
internal const val PANEL_START_RECENT = "__recent__"
private const val SPECIAL_CATEGORY = "__special__"
private const val KEY_RECENT = "recent_ids"
private const val RECENT_LIMIT = 20
private const val PREFS = "tv_channels"
private const val KEY_FAVS = "favorite_ids"
private const val KEY_CATEGORY = "last_category"
private const val KEY_LAYOUT = "layout_mode"
// Последний открытый в плеере канал (пишет PlayerViewModel) — при входе в список фокус ставится на него.
private const val KEY_LAST = "last_channel_id"
// Последний просмотренный канал по каждой категории: {"Новости":"ch_12", …} — для режима «Последний просмотренный».
private const val KEY_CAT_LAST = "category_last_channels"
// Панель категорий свёрнута пользователем (OK/«Вправо» на категории) — при следующем входе на экран остаётся свёрнутой.
private const val KEY_CATS_COLLAPSED = "categories_collapsed"
private fun readCategoryLast(prefs: android.content.SharedPreferences): org.json.JSONObject =
    try { org.json.JSONObject(prefs.getString(KEY_CAT_LAST, null) ?: "{}") } catch (_: Exception) { org.json.JSONObject() }
private fun writeCategoryLast(prefs: android.content.SharedPreferences, category: String, id: String) {
    val o = readCategoryLast(prefs)
    if (o.optString(category, "") == id) return
    o.put(category, id)
    // Не растёт бесконечно: самые старые записи вытесняются.
    while (o.length() > 300) o.remove(o.keys().next())
    prefs.edit().putString(KEY_CAT_LAST, o.toString()).apply()
}
private val NO_CATEGORY = HiddenChannelsStore.NO_CATEGORY

/** Номер канала как на экране «001»: до трёх знаков с нулями, длиннее — как есть. */
private fun fmtNum(n: Int): String = if (n in 0..999) n.toString().padStart(3, '0') else n.toString()

/** Яркий бледно-голубой фокус и тёмный текст на нём — как у эталона. */
private val FocusPale = Color(0xFFCFE0FF)
private val FocusInk = Color(0xFF0E1A2E)

/** Цвет подложки для канала без логотипа: стабильный по названию (у эталона плитки в цветах брендов). */
private fun brandColor(name: String): Color {
    val palette = listOf(0xFF2F5D9E, 0xFF8E3B46, 0xFF2E7D6B, 0xFF6A4C93, 0xFFB5651D, 0xFF3A6EA5, 0xFF7B8D2E, 0xFF9C3D7A)
    return Color(palette[(name.hashCode() and 0x7fffffff) % palette.size])
}

private fun ruMinutes(n: Long): String {
    val m100 = n % 100; val m10 = n % 10
    val word = when { m100 in 11..14 -> "минут"; m10 == 1L -> "минуту"; m10 in 2..4 -> "минуты"; else -> "минут" }
    return "$n $word"
}

private fun leftMinutes(endMs: Long): Long = ((endMs - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0L)

/** Значок категории по названию (как в списке слева у эталона: федеральные, новости, музыка, детские…). */
private fun categoryIcon(name: String): ImageVector {
    val n = name.lowercase()
    return when {
        "федерал" in n -> Icons.Default.Sensors
        "развлек" in n -> Icons.Default.Stars
        "регион" in n || "местн" in n -> Icons.Default.LocationOn
        "новост" in n -> Icons.Default.Article
        "познав" in n || "документ" in n || "образов" in n -> Icons.Default.MenuBook
        "музык" in n -> Icons.Default.MusicNote
        "детск" in n || "мульт" in n -> Icons.Default.ChildCare
        "кино" in n || "сериал" in n || "фильм" in n -> Icons.Default.Movie
        "спорт" in n -> Icons.Default.SportsSoccer
        "магазин" in n || "шоппинг" in n -> Icons.Default.ShoppingCart
        else -> Icons.Default.Tv
    }
}

private fun categoryOf(ch: ChannelUiItem): String = ch.category?.trim()?.ifBlank { null } ?: NO_CATEGORY

/**
 * ТВ: экран «Каналы» — одна раскладка: слева категории, в центре каналы, справа сведения.
 *  • Категория выбирается фокусом (каналы справа меняются сразу); OK или «Вправо» на категории прячет
 *    панель категорий — остаются каналы и сведения; «Влево» у левого края каналов возвращает категории
 *    (фокус — на выбранной категории). Сведения меняются по фокусу: у канала — передача сейчас/далее,
 *    у категории — сводка по ней.
 *  • OK на канале — смотреть; долгое OK на канале или категории — полный редактор. «Переместить»
 *    в редакторе включает режим захвата: канал стрелками двигается прямо в списке (видно, куда он
 *    встаёт), OK — оставить, «Назад» — вернуть на прежнее место.
 *  • «Меню»: проверка источников, программа, правка, источники и вид карточек каналов (плитка / широкая / список).
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun ChannelsBrowseScreen(
    onBackPressed: () -> Unit,
    onPlayChannel: (String) -> Unit,
    // Режим «Править» (план 07, п. 12): показывает скрытые каналы и категории; OK по каналу/категории — редактор.
    editMode: Boolean,
    onEditModeChange: (Boolean) -> Unit,
    // Пустой экран («Каналов пока нет») ведёт к добавлению источника.
    onAddSourceClick: () -> Unit,
    onOpenSources: () -> Unit,
    // Переход в «Телепрограмму» (кнопка «Программа передач» в правой панели).
    onOpenEpg: () -> Unit = {},
    // Режим боковой панели в плеере («Каналы» поверх видео). Это ТОТ ЖЕ экран с теми же возможностями
    // (категории, избранное, недавние, «Особые», поиск, правка, перемещение, меню) — только узкая компоновка:
    // категории строкой чипов сверху, каналы списком, без правой панели сведений. Так возможности панели
    // в оверлее и окна «Каналы» совпадают по построению, а не по копии кода.
    panelMode: Boolean = false,
    // Только для панели в плеере: с какой категории открыться (null — как запомнено), открыть ли сразу поиск
    // и что делает «Вправо» на канале (настройка «Вправо на канале в панели»).
    startCategory: String? = null,
    startSearch: Boolean = false,
    leftAction: com.platinum.ott.core.PanelKeyAction = com.platinum.ott.core.PanelKeyAction.TO_CATEGORIES,
    rightAction: com.platinum.ott.core.PanelKeyAction = com.platinum.ott.core.PanelKeyAction.EPG,
    viewModel: ChannelsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val epgBusy by viewModel.epgBusy.collectAsStateWithLifecycle()
    val epgVersion by viewModel.epgVersion.collectAsStateWithLifecycle()
    val catOrder by viewModel.categoryOrder.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.load() }
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var favorites by remember { mutableStateOf(prefs.getStringSet(KEY_FAVS, emptySet()).orEmpty().toSet()) }
    fun toggleFavorite(id: String) {
        favorites = if (id in favorites) favorites - id else favorites + id
        prefs.edit().putStringSet(KEY_FAVS, favorites).apply()
    }
    // Личный список «Особые» (18+, мода и т. п.): каналы выбирает пользователь.
    val specialStore = remember { SpecialChannelsStore(context) }
    var specialIds by remember { mutableStateOf(specialStore.ids()) }
    fun toggleSpecial(id: String) { specialIds = specialStore.toggle(id) }
    val appearance = LocalAppearance.current
    // Панель категорий: OK/«Вправо» на категории прячет её, «Влево» у левого края каналов — возвращает.
    // Состояние запоминается: раньше при каждом входе на экран (и после возврата из плеера) панель раскрывалась заново,
    // хотя пользователь её свернул. «Влево» у края каналов раскрывает её и это тоже запоминается.
    var categoriesVisible by remember { mutableStateOf(panelMode || !prefs.getBoolean(KEY_CATS_COLLAPSED, false)) }
    // Сворачивание категорий: «Авто» — плавно, пока приставка справляется; два заметных подвисания подряд
    // (кадр дольше 120 мс) — дальше мгновенно. «Анимации: Выкл» всегда мгновенно.
    val ifPrefs = remember { com.platinum.ott.core.InterfacePreferences(context.applicationContext) }
    val catsMode = remember { ifPrefs.catsCollapseMode }
    var catsSlow by remember { mutableStateOf(ifPrefs.catsCollapseSlow) }
    val smoothCats = MotionSettings.mode != MotionSettings.OFF && when (catsMode) { 1 -> true; 2 -> false; else -> !catsSlow }
    var catsFirst by remember { mutableStateOf(true) }
    var catsSlowHits by remember { mutableIntStateOf(0) }
    LaunchedEffect(categoriesVisible) {
        if (catsFirst) { catsFirst = false; return@LaunchedEffect }
        if (panelMode || catsMode != 0 || catsSlow || !smoothCats) return@LaunchedEffect
        var last = withFrameNanos { it }
        val until = last + 450_000_000L
        var worst = 0L
        while (last < until) {
            val t = withFrameNanos { it }
            worst = maxOf(worst, t - last)
            last = t
        }
        if (worst > 120_000_000L) {
            catsSlowHits++
            if (catsSlowHits >= 2) { catsSlow = true; ifPrefs.catsCollapseSlow = true }
        } else catsSlowHits = 0
    }
    var focusCategoriesRequest by remember { mutableIntStateOf(0) }
    val selectedCatRequester = remember { FocusRequester() }
    // Режим «захвата»: канал двигают стрелками; [grabOrigin] — место до захвата (для отмены).
    var grabbedId by remember { mutableStateOf<String?>(null) }
    var grabOrigin by remember { mutableIntStateOf(-1) }
    // Порядок id во время захвата: канал двигается ТОЛЬКО в памяти (мгновенно, без записи в базу и
    // перезагрузки всего списка на каждое нажатие — раньше именно это вызывало «фризы»).
    // В базу порядок пишется один раз — по OK.
    var grabOrder by remember { mutableStateOf<List<String>?>(null) }
    // Режим «захвата» категории: порядок категорий (сохраняется сразу — это дёшево, просто список имён).
    var catGrab by remember { mutableStateOf<String?>(null) }
    var catGrabOrder by remember { mutableStateOf<List<String>>(emptyList()) }
    var catGrabOrigin by remember { mutableStateOf<List<String>>(emptyList()) }
    val catGridState = rememberLazyGridState()
    val chipsState = rememberLazyListState()
    // Плитка, которой нужно вернуть фокус (после начала/конца захвата ключи плиток меняются и фокус теряется).
    val grabRequester = remember { FocusRequester() }
    var focusTileId by remember { mutableStateOf<String?>(null) }
    val gridState = rememberLazyGridState()
    var gridLeftPx by remember { mutableFloatStateOf(0f) }
    var gridWidthPx by remember { mutableIntStateOf(0) }

    val allChannels = remember(uiState) {
        (uiState as? ChannelsUiState.Success)?.channels.orEmpty().sortedBy { it.channelNumber }
    }
    // В обычном режиме — только видимые (не скрытые сами и не в скрытой категории); в «Править» — все,
    // скрытые приглушены и подписаны «скрыт».
    val subscribedChannels = remember(allChannels, editMode) { if (editMode) allChannels else allChannels.filter { it.isVisible } }
    // «Особые» — личный список: показывается и когда основная категория канала скрыта, но не при включённой блокировке.
    val specialChannels = remember(allChannels, specialIds) { allChannels.filter { it.id in specialIds && !it.isHidden && !it.parentalLocked } }
    val isChecking by viewModel.isChecking.collectAsStateWithLifecycle()

    // Окна: показ меню и редакторов. Канал в редакторе хранится по id, чтобы после перемещения показывать свежие данные.
    var menuOpen by remember { mutableStateOf(false) }
    var parentalLocked by remember { mutableStateOf(viewModel.parental.locked) }
    var editorId by remember { mutableStateOf<String?>(null) }
    var categoryEditor by remember { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<ChannelUiItem?>(null) }
    var mergeTarget by remember { mutableStateOf<ChannelUiItem?>(null) }
    var deleteTarget by remember { mutableStateOf<ChannelUiItem?>(null) }
    var positionTarget by remember { mutableStateOf<ChannelUiItem?>(null) }
    var numberTarget by remember { mutableStateOf<ChannelUiItem?>(null) }
    var categoryPickTarget by remember { mutableStateOf<ChannelUiItem?>(null) }
    var newCategoryTarget by remember { mutableStateOf<ChannelUiItem?>(null) }
    var renameCategoryTarget by remember { mutableStateOf<String?>(null) }
    // «Назад» в режиме «Править» сначала выходит из режима.
    BackHandler(enabled = editMode) { onEditModeChange(false) }
    var searchQuery by remember { mutableStateOf("") }
    // Запрос «открыть поиск и начать ввод»: из кнопки пульта «Поиск каналов» (при открытии панели) и из «Вправо» на канале.
    var searchOpenRequest by remember { mutableIntStateOf(if (startSearch) 1 else 0) }
    // Поиск применяется с небольшой задержкой (пока печатают — список не перестраивается на каждую букву),
    // а сам отбор идёт в фоновом потоке: раньше на каждое нажатие все каналы разбирались в главном потоке,
    // и экран «замирал» на несколько секунд.
    var appliedQuery by remember { mutableStateOf("") }
    LaunchedEffect(searchQuery) {
        if (searchQuery.isBlank()) appliedQuery = "" else { kotlinx.coroutines.delay(250); appliedQuery = searchQuery }
    }
    // «Недавние»: последние открытые каналы (новые — первыми); последний просмотренный помечается значком эфира.
    var recents by remember { mutableStateOf(prefs.getString(KEY_RECENT, "").orEmpty().split(',').filter { it.isNotBlank() }) }
    val lastPlayedId = remember { prefs.getString(KEY_LAST, null) }
    fun pushRecent(id: String) {
        recents = (listOf(id) + recents.filter { it != id }).take(RECENT_LIMIT)
        prefs.edit().putString(KEY_RECENT, recents.joinToString(",")).apply()
    }
    // Выбранная категория запоминается (в том числе «Избранные») — после просмотра канала экран возвращается в неё.
    var selectedCategoryRaw by remember { mutableStateOf(startCategory ?: prefs.getString(KEY_CATEGORY, ALL_CATEGORY) ?: ALL_CATEGORY) }
    LaunchedEffect(selectedCategoryRaw) { prefs.edit().putString(KEY_CATEGORY, selectedCategoryRaw).apply() }
    val firstRowRequester = remember { FocusRequester() }
    var initialFocusDone by remember { mutableStateOf(false) }
    // Плитка, на которую встаёт начальный фокус: последний просмотренный канал или первая.
    var startIndex by remember { mutableIntStateOf(-1) }
    var focusedId by remember { mutableStateOf<String?>(null) }
    // В какой категории был этот канал с фокусом (чтобы при возврате «Влево → Вправо» вернуться на тот же канал).
    var focusedChannelCategory by remember { mutableStateOf<String?>(null) }
    // Что было в фокусе на каналах в момент входа в категорию (запоминается до того, как фокус сдвинется).
    var entryBackId by remember { mutableStateOf<String?>(null) }
    var entryBackCategory by remember { mutableStateOf<String?>(null) }
    // Фокус сейчас на категории (в панели сведений — сводка по ней) или на канале (передача сейчас/далее).
    var focusOnCategory by remember { mutableStateOf(false) }

    // Категории: свой порядок (если пользователь его задал), остальные — по числу каналов.
    val categoryCounts = remember(subscribedChannels, catOrder) {
        subscribedChannels.groupBy { categoryOf(it) }
            .map { (name, list) -> Triple(name, list.size, list.all { it.categoryHidden }) }
            .sortedWith(
                compareBy<Triple<String, Int, Boolean>> { t -> catOrder.indexOf(t.first).let { if (it < 0) Int.MAX_VALUE else it } }
                    .thenByDescending { it.second }
            )
    }
    val categoryNames = remember(categoryCounts) { categoryCounts.map { it.first } }
    // Запомненная категория могла исчезнуть (источник удалён, категория скрыта) — тогда «Все каналы».
    // Саму запись не затираем: категория может вернуться.
    val selectedCategory = when {
        selectedCategoryRaw == ALL_CATEGORY -> ALL_CATEGORY
        selectedCategoryRaw == FAV_CATEGORY -> FAV_CATEGORY
        selectedCategoryRaw == RECENT_CATEGORY -> RECENT_CATEGORY
        selectedCategoryRaw == SPECIAL_CATEGORY && specialChannels.isNotEmpty() -> SPECIAL_CATEGORY
        categoryCounts.any { it.first == selectedCategoryRaw } -> selectedCategoryRaw
        else -> ALL_CATEGORY
    }
    // В «Избранном» и «Особых» вместо общего номера показываем место канала в этом списке (1, 2, 3…): в них свой счёт.
    // Считается по полному списку категории (до поиска), чтобы при поиске номера не «прыгали».
    val listPlaces: Map<String, Int>? = remember(subscribedChannels, specialChannels, selectedCategory, favorites) {
        when (selectedCategory) {
            FAV_CATEGORY -> subscribedChannels.filter { it.id in favorites }.mapIndexed { i, c -> c.id to i + 1 }.toMap()
            SPECIAL_CATEGORY -> specialChannels.mapIndexed { i, c -> c.id to i + 1 }.toMap()
            else -> null
        }
    }
    // Список выбранной категории (дёшево — считается сразу).
    val categoryVisible = remember(subscribedChannels, specialChannels, selectedCategory, favorites, recents) {
        (if (selectedCategory == SPECIAL_CATEGORY) specialChannels else subscribedChannels)
            .filter {
                when (selectedCategory) {
                    ALL_CATEGORY, SPECIAL_CATEGORY -> true
                    FAV_CATEGORY -> it.id in favorites
                    RECENT_CATEGORY -> it.id in recents
                    else -> categoryOf(it) == selectedCategory
                }
            }
            .let { list -> if (selectedCategory == RECENT_CATEGORY) list.sortedBy { recents.indexOf(it.id) } else list }
    }
    // Поиск по названию (понимает транслитерацию: «sts» находит «СТС», «матч» — «Match TV») или по номеру канала.
    // Пока считается новый результат — на экране остаётся прежний список (без пустых кадров и зависаний).
    // Результат хранит, для какого списка категории и запроса он посчитан — по этому видно, не «устарел» ли он.
    val searchPair by produceState(initialValue = Triple(categoryVisible, "", categoryVisible), categoryVisible, appliedQuery, listPlaces) {
        val q = appliedQuery.trim()
        if (q.isEmpty()) {
            value = Triple(categoryVisible, q, categoryVisible)
        } else {
            val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val digitsOnly = q.all { c -> c.isDigit() }
                val numPrefix = q.trimStart('0').ifEmpty { "0" }
                categoryVisible.filter {
                    ChannelNameMatcher.matchesQuery(it.canonicalName, q) ||
                        (digitsOnly && (listPlaces?.get(it.id) ?: it.channelNumber).toString().startsWith(numPrefix))
                }
            }
            value = Triple(categoryVisible, q, found)
        }
    }
    val searchResult = searchPair.third
    // Список на экране уже соответствует выбранной категории и запросу (а не прежнему, пока идёт фоновый отбор).
    val listFresh = appliedQuery.isBlank() || (searchPair.first === categoryVisible && searchPair.second == appliedQuery.trim())
    val baseVisible = if (appliedQuery.isBlank()) categoryVisible else searchResult
    // Что рисуем: во время (и сразу после) захвата — порядок из памяти, иначе — порядок из базы.
    val visibleChannels = remember(baseVisible, grabOrder) {
        val order = grabOrder
        if (order == null) baseVisible else {
            val byId = baseVisible.associateBy { it.id }
            order.mapNotNull { byId[it] }
        }
    }

    // Номера на плитках: в «Избранном»/«Особых» — место в списке (во время захвата — по текущему порядку на экране).
    val shownNumbers: Map<String, Int>? =
        if (listPlaces == null) null
        else if (grabOrder != null) visibleChannels.mapIndexed { i, c -> c.id to i + 1 }.toMap()
        else listPlaces

    // Вернуть панель категорий и поставить фокус на ВЫБРАННУЮ категорию (ту, откуда пользователь ушёл к каналам):
    // без этого фокус уходил на ближайшую по положению строку, и список «перескакивал» на чужую категорию.
    val catFixedCountEarly = 3 + (if (specialChannels.isNotEmpty()) 1 else 0)
    val selectedCatIndex = when (selectedCategory) {
        ALL_CATEGORY -> 0
        FAV_CATEGORY -> 1
        RECENT_CATEGORY -> 2
        SPECIAL_CATEGORY -> 3
        else -> catFixedCountEarly + categoryNames.indexOf(selectedCategory).coerceAtLeast(0)
    }
    LaunchedEffect(focusCategoriesRequest) {
        if (focusCategoriesRequest > 0) {
            categoriesVisible = true
            if (!panelMode) prefs.edit().putBoolean(KEY_CATS_COLLAPSED, false).apply()
            withFrameNanos { }
            // Выбранная категория может быть прокручена за экран (ленивый список) — показываем её до запроса фокуса.
            try {
                if (panelMode) chipsState.scrollToItem(selectedCatIndex)
                else catGridState.scrollToItem(selectedCatIndex)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
            repeat(3) { withFrameNanos { } }
            selectedCatRequester.safeRequestFocus()
        }
    }
    // Фокус на каналы после входа в категорию. Куда именно:
    //  1) вернулись в ту же категорию, из которой ушли с каналов («Влево», затем «Вправо») — на тот же канал;
    //  2) режим «Последний просмотренный» (Настройки → Внешний вид) — на канал, который вы смотрели в этой категории;
    //  3) иначе — на первый канал (список показан с начала).
    // Индекс канала, на который встаёт список в режиме «Последний просмотренный»: последний просмотренный вообще
    // (если он в этой категории), иначе последний, который смотрели именно в ней; нет такого — 0 (с начала).
    fun entryTargetIndex(list: List<ChannelUiItem>, category: String): Int {
        val last = prefs.getString(KEY_LAST, null)
        val id = if (last != null && list.any { it.id == last }) last
        else readCategoryLast(prefs).optString(category, "").takeIf { rid -> rid.isNotEmpty() && list.any { it.id == rid } }
        return if (id == null) 0 else list.indexOfFirst { it.id == id }.coerceAtLeast(0)
    }
    var focusChannelsRequest by remember { mutableIntStateOf(0) }
    val visibleNow by rememberUpdatedState(visibleChannels)
    val listFreshNow by rememberUpdatedState(listFresh)
    val selectedCategoryNow by rememberUpdatedState(selectedCategory)
    fun gridKey(i: Int, id: String): String = if (editMode || grabOrder != null) id else "${i}_$id"
    LaunchedEffect(focusChannelsRequest) {
        if (focusChannelsRequest > 0) {
            withFrameNanos { }
            // Ждём факт, а не «несколько кадров»: отбор для новой категории/запроса закончен (не дольше 1,5 с).
            kotlinx.coroutines.withTimeoutOrNull(1_500L) {
                androidx.compose.runtime.snapshotFlow { listFreshNow }.first { it }
            }
            val list = visibleNow
            var target = 0
            if (list.isNotEmpty()) {
                val backId = entryBackId
                val back = if (backId != null && entryBackCategory == selectedCategoryNow) list.indexOfFirst { it.id == backId } else -1
                if (back >= 0) {
                    target = back
                } else if (appliedQuery.isBlank() && com.platinum.ott.core.CategoryEntry.mode(context) == com.platinum.ott.core.CategoryEntry.MODE_LAST) {
                    target = entryTargetIndex(list, selectedCategoryNow)
                }
            }
            startIndex = if (target > 0) target else -1
            if (target > 0) {
                try { gridState.scrollToItem(target) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
            }
            // Сетка показывает нужное место: начало списка либо плитку-цель (не дольше 1,5 с, чтобы не зависнуть).
            kotlinx.coroutines.withTimeoutOrNull(1_500L) {
                androidx.compose.runtime.snapshotFlow {
                    val l = visibleNow
                    val items = gridState.layoutInfo.visibleItemsInfo
                    l.isEmpty() || if (target > 0) {
                        target < l.size && items.any { it.key == gridKey(target, l[target].id) }
                    } else {
                        items.firstOrNull()?.key == gridKey(0, l.first().id)
                    }
                }.first { it }
            }
            repeat(2) { withFrameNanos { } }
            if (visibleNow.isNotEmpty()) firstRowRequester.safeRequestFocus()
        }
    }
    // Смена категории (или поиска) — список показывается с начала, начальный фокус — на первом канале.
    var lastCategorySeen by remember { mutableStateOf(selectedCategory) }
    LaunchedEffect(selectedCategory) {
        if (lastCategorySeen != selectedCategory) {
            lastCategorySeen = selectedCategory
            startIndex = -1
            initialFocusDone = true
            try { gridState.scrollToItem(0) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
        }
    }
    LaunchedEffect(appliedQuery) {
        try { gridState.scrollToItem(0) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
    }
    fun collapseCategories() {
        if (visibleChannels.isNotEmpty()) {
            entryBackId = focusedId
            entryBackCategory = focusedChannelCategory
            firstRowRequester.safeRequestFocus()
            categoriesVisible = false
            if (!panelMode) prefs.edit().putBoolean(KEY_CATS_COLLAPSED, true).apply()
            focusChannelsRequest++
        }
    }
    fun rememberCategoryChannel(id: String) { writeCategoryLast(prefs, selectedCategory, id) }
    val categoryTitle = when (selectedCategory) { ALL_CATEGORY -> "Все каналы"; FAV_CATEGORY -> "Избранное"; RECENT_CATEGORY -> "Недавние"; SPECIAL_CATEGORY -> "Особые"; else -> selectedCategory }
    // Колонок в сетке каналов (та же формула, что у GridCells.Adaptive) — для шага «вверх/вниз» в режиме захвата.
    val chStyleNow = if (panelMode) CardStyle.LIST else appearance.styleOf(CardSection.CHANNELS, true)
    val density = LocalDensity.current
    val gridColumns = run {
        val minCellDp = when (chStyleNow) { CardStyle.WIDE -> 280.dp; CardStyle.LIST -> 340.dp; else -> 150.dp } * appearance.sizeMultiplier
        val minPx = with(density) { minCellDp.toPx() }
        val spPx = with(density) { ZenithDimens.paddingS.toPx() }
        if (chStyleNow == CardStyle.LIST) 1 else maxOf(1, ((gridWidthPx + spPx) / (minPx + spPx)).toInt())
    }
    fun grabStart(id: String) {
        grabOrder = baseVisible.map { it.id }
        grabOrigin = baseVisible.indexOfFirst { it.id == id }
        grabbedId = id
    }
    fun grabMove(delta: Int) {
        val id = grabbedId ?: return
        val order = grabOrder ?: return
        val cur = order.indexOf(id)
        if (cur < 0) return
        val target = (cur + delta).coerceIn(0, order.lastIndex)
        if (target != cur) grabOrder = order.toMutableList().also { it.add(target, it.removeAt(cur)) }
    }
    fun grabEnd() {
        val id = grabbedId
        val order = grabOrder
        if (id != null && order != null) {
            val base = baseVisible.map { it.id }
            val to = order.indexOf(id)
            // Одна запись в базу на всё перемещение. grabOrder остаётся, пока база не вернёт новый порядок
            // (иначе список на миг «прыгнул» бы обратно) — см. LaunchedEffect ниже.
            if (to >= 0 && to != base.indexOf(id)) viewModel.reorder(base, id, to) else grabOrder = null
        }
        focusTileId = id
        grabbedId = null
    }
    fun grabCancel() {
        focusTileId = grabbedId
        grabbedId = null
        grabOrder = null
    }
    LaunchedEffect(baseVisible, grabbedId) {
        if (grabbedId == null && grabOrder != null && baseVisible.map { it.id } == grabOrder) grabOrder = null
    }
    LaunchedEffect(grabbedId, grabOrder) {
        // Страховка: если база по какой-то причине не обновилась — не держим «призрачный» порядок.
        if (grabbedId == null && grabOrder != null) { kotlinx.coroutines.delay(4_000); grabOrder = null }
    }
    LaunchedEffect(grabbedId) {
        // Начало захвата: прячем категории (канал виден целиком) и ставим фокус на перемещаемую плитку.
        if (grabbedId != null) { categoriesVisible = false; focusTileId = grabbedId }
    }
    LaunchedEffect(focusTileId) {
        if (focusTileId != null) {
            repeat(3) { withFrameNanos { } }
            grabRequester.safeRequestFocus()
            focusTileId = null
        }
    }
    BackHandler(enabled = grabbedId != null) { grabCancel() }
    // За перемещаемым каналом прокручиваем список так, чтобы он всегда был виден целиком (с запасом в полряда).
    val grabIndex = grabbedId?.let { id -> visibleChannels.indexOfFirst { it.id == id } } ?: -1
    LaunchedEffect(grabIndex, grabbedId) {
        val id = grabbedId
        if (id != null && grabIndex >= 0) {
            withFrameNanos { }
            ensureGridVisible(gridState, id, grabIndex, gridColumns)
        }
    }

    // ---- Перемещение категорий ----
    fun catGrabStart(name: String) {
        catGrabOrder = categoryNames
        catGrabOrigin = categoryNames
        catGrab = name
        selectedCategoryRaw = name
        categoriesVisible = true
    }
    fun catMove(delta: Int) {
        val name = catGrab ?: return
        val cur = catGrabOrder.indexOf(name)
        if (cur < 0) return
        val to = (cur + delta).coerceIn(0, catGrabOrder.lastIndex)
        if (to == cur) return
        viewModel.moveCategory(catGrabOrder, name, to)
        catGrabOrder = catGrabOrder.toMutableList().also { it.add(to, it.removeAt(cur)) }
    }
    fun catGrabEnd() { catGrab = null }
    fun catGrabCancel() {
        val name = catGrab ?: return
        val back = catGrabOrigin.indexOf(name)
        if (back >= 0) viewModel.moveCategory(catGrabOrder, name, back)
        catGrab = null
    }
    BackHandler(enabled = catGrab != null) { catGrabCancel() }
    val catFixedCount = 3 + (if (specialChannels.isNotEmpty()) 1 else 0)
    val catIndex = catGrab?.let { n -> categoryNames.indexOf(n) } ?: -1
    LaunchedEffect(catGrab) {
        if (catGrab != null) {
            repeat(3) { withFrameNanos { } }
            selectedCatRequester.safeRequestFocus()
        }
    }
    LaunchedEffect(catGrab, catIndex) {
        val n = catGrab
        if (n != null && catIndex >= 0) {
            withFrameNanos { }
            if (panelMode) chipsState.scrollToItem((catFixedCount + catIndex - 1).coerceAtLeast(0))
            else ensureGridVisible(catGridState, "c_$n", catFixedCount + catIndex, 1)
        }
    }

    val hasVisible = visibleChannels.isNotEmpty()
    LaunchedEffect(hasVisible) {
        if (hasVisible && !initialFocusDone) {
            val lastId = prefs.getString(KEY_LAST, null)
            val lastIdx = if (lastId != null) visibleChannels.indexOfFirst { it.id == lastId } else -1
            if (lastIdx > 0) {
                startIndex = lastIdx
                try { gridState.scrollToItem(lastIdx) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
                withFrameNanos { }
            }
            withFrameNanos { }
            if (!startSearch) firstRowRequester.safeRequestFocus()
            initialFocusDone = true
        }
    }

    // Канал, который переключили уже в плеере (не из списка), тоже считается «последним просмотренным» в своей категории.
    LaunchedEffect(subscribedChannels.isNotEmpty()) {
        val last = prefs.getString(KEY_LAST, null) ?: return@LaunchedEffect
        val ch = subscribedChannels.firstOrNull { it.id == last } ?: return@LaunchedEffect
        writeCategoryLast(prefs, categoryOf(ch), last)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (panelMode) Modifier.padding(ZenithDimens.paddingM)
                else Modifier
                    .background(MaterialTheme.colorScheme.background)
                    .padding(start = ZenithDimens.tvOverscanPadding, top = ZenithDimens.paddingXL, end = ZenithDimens.tvOverscanPadding, bottom = ZenithDimens.paddingXL)
            )
            .onPreviewKeyEvent { e ->
                if (catGrab != null) {
                    // Режим захвата категории: вверх/вниз двигают, OK — оставить, «Назад» — отмена (BackHandler).
                    return@onPreviewKeyEvent if (e.type == KeyEventType.KeyDown) {
                        // В панели категории идут строкой — двигаем «влево/вправо», в окне — «вверх/вниз».
                        val backKey = if (panelMode) Key.DirectionLeft else Key.DirectionUp
                        val fwdKey = if (panelMode) Key.DirectionRight else Key.DirectionDown
                        when (e.key) {
                            backKey -> { catMove(-1); true }
                            fwdKey -> { catMove(1); true }
                            Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight -> true
                            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { catGrabEnd(); true }
                            else -> false
                        }
                    } else e.key in setOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown, Key.DirectionCenter, Key.Enter, Key.NumPadEnter)
                }
                if (grabbedId == null) return@onPreviewKeyEvent false
                // Режим захвата: стрелки двигают канал, OK — оставить на месте. «Назад» — BackHandler выше.
                if (e.type == KeyEventType.KeyDown) {
                    when (e.key) {
                        Key.DirectionLeft -> { grabMove(-1); true }
                        Key.DirectionRight -> { grabMove(1); true }
                        Key.DirectionUp -> { grabMove(-gridColumns); true }
                        Key.DirectionDown -> { grabMove(gridColumns); true }
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { grabEnd(); true }
                        else -> false
                    }
                } else e.key in setOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown, Key.DirectionCenter, Key.Enter, Key.NumPadEnter)
            }
    ) {
        if (panelMode) {
            // Верхней строки (название категории, прозрачность, «Избранное», «Меню») в панели нет: прозрачность и сторона —
            // в «Настройки → Воспроизведение», «Избранное» — чип в строке категорий, «Править каналы» — долгое OK на канале.
            // Пока включена правка, показываем одну подсказку, иначе непонятно, почему видны скрытые каналы.
            if (editMode) {
                Text(
                    "Правка · «Назад» — выйти",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = ZenithDimens.paddingXS)
                )
            }
            ChannelSearchField(query = searchQuery, onChange = { searchQuery = it }, modifier = Modifier.fillMaxWidth(), hint = "Канал или номер", openRequest = searchOpenRequest)
        }
        if (!panelMode) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(categoryTitle, style = MaterialTheme.typography.titleLarge, color = ZenithOnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (editMode) {
                Spacer(Modifier.width(ZenithDimens.paddingSM))
                Text("Правка · «Назад» — выйти", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.weight(1f))
            ChannelSearchField(query = searchQuery, onChange = { searchQuery = it }, modifier = Modifier.width(240.dp), hint = "Канал или номер")
            Spacer(Modifier.width(ZenithDimens.paddingS))
            // Быстрый переход «Избранное» ⇄ «Все каналы».
            TvPillButton(
                if (selectedCategory == FAV_CATEGORY) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                { selectedCategoryRaw = if (selectedCategory == FAV_CATEGORY) ALL_CATEGORY else FAV_CATEGORY },
                contentDescription = "Избранное"
            )
            Spacer(Modifier.width(ZenithDimens.paddingS))
            // Быстрый переключатель вида: плитка ⇄ список (то же, что «Меню → Вид карточек»).
            TvPillButton(
                if (chStyleNow == CardStyle.LIST) Icons.Default.GridView else Icons.Default.ViewList,
                { viewModel.setChannelCardStyle(if (chStyleNow == CardStyle.LIST) CardStyle.POSTER else CardStyle.LIST) },
                contentDescription = if (chStyleNow == CardStyle.LIST) "Показать плиткой" else "Показать списком"
            )
            Spacer(Modifier.width(ZenithDimens.paddingS))
            OutlinedButton(scale = OutlinedButtonDefaults.scale(focusedScale = 1f), onClick = { menuOpen = true }) {
                Icon(Icons.Default.Menu, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("Меню")
            }
        }
        Spacer(Modifier.height(ZenithDimens.paddingL))

        if (subscribedChannels.isEmpty() && uiState is ChannelsUiState.Loading) {
            // Список ещё собирается — раньше в это время показывалось «Каналов пока нет — добавьте плейлист».
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text("Загружаю каналы…", color = ZenithOnSurface.copy(alpha = 0.6f), style = MaterialTheme.typography.titleMedium)
            }
        } else if (subscribedChannels.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingM)) {
                    Text(
                        if (allChannels.isEmpty()) "Каналов пока нет — добавьте плейлист или панель" else "Все каналы скрыты — в «Меню» выберите «Править каналы», чтобы показать",
                        color = ZenithOnSurface.copy(alpha = 0.6f)
                    )
                    if (allChannels.isEmpty()) {
                        OutlinedButton(scale = OutlinedButtonDefaults.scale(focusedScale = 1f), onClick = onAddSourceClick) { Text("Добавить источник") }
                    }
                }
            }
        } else {
            fun stepCategory(delta: Int) {
                val raws = buildList {
                    add(ALL_CATEGORY to subscribedChannels.size)
                    add(FAV_CATEGORY to favorites.count { id -> subscribedChannels.any { it.id == id } })
                    add(RECENT_CATEGORY to recents.count { id -> subscribedChannels.any { it.id == id } })
                    if (specialChannels.isNotEmpty()) add(SPECIAL_CATEGORY to specialChannels.size)
                    categoryCounts.forEach { add(it.first to it.second) }
                }
                val n = raws.size
                val at = raws.indexOfFirst { it.first == selectedCategory }.coerceAtLeast(0)
                // Ближайшая непустая категория в нужную сторону по кругу.
                val next = (1 until n).map { raws[((at + delta * it) % n + n) % n] }.firstOrNull { it.second > 0 }
                if (next != null) {
                    selectedCategoryRaw = next.first
                    focusOnCategory = true
                    collapseCategories()
                }
            }
            // Действие кнопки «Влево»/«Вправо» на канале в панели; false — кнопка не обработана (обычный переход фокуса).
            fun runPanelAction(action: com.platinum.ott.core.PanelKeyAction, ch: ChannelUiItem): Boolean {
                when (action) {
                    com.platinum.ott.core.PanelKeyAction.NONE -> return false
                    com.platinum.ott.core.PanelKeyAction.TO_CATEGORIES -> focusCategoriesRequest++
                    com.platinum.ott.core.PanelKeyAction.CHANNEL_MENU -> editorId = ch.id
                    com.platinum.ott.core.PanelKeyAction.NEXT_CATEGORY -> stepCategory(1)
                    com.platinum.ott.core.PanelKeyAction.PREV_CATEGORY -> stepCategory(-1)
                    com.platinum.ott.core.PanelKeyAction.SEARCH -> searchOpenRequest++
                    com.platinum.ott.core.PanelKeyAction.RECENT -> {
                        if (recents.any { id -> subscribedChannels.any { it.id == id } }) {
                            selectedCategoryRaw = RECENT_CATEGORY
                            focusOnCategory = true
                            collapseCategories()
                        }
                    }
                    com.platinum.ott.core.PanelKeyAction.SPECIAL -> toggleSpecial(ch.id)
                    com.platinum.ott.core.PanelKeyAction.FAVORITE -> toggleFavorite(ch.id)
                    com.platinum.ott.core.PanelKeyAction.EPG -> onOpenEpg()
                }
                return true
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                // Ширина панелей — доля экрана в разумных пределах.
                val categoriesWidth = (maxWidth * 0.25f).coerceIn(190.dp, 270.dp)
                val detailsWidth = (maxWidth * 0.36f).coerceIn(260.dp, 440.dp)

                Box(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxSize()) {
                    if (!panelMode) {
                    // Место под категории резервируется сразу (одним пересчётом сетки), а сама панель категорий
                    // выезжает поверх только за счёт смещения и прозрачности — без пересчёта сетки на каждом кадре.
                    Box(Modifier.width(if (categoriesVisible) categoriesWidth + ZenithDimens.paddingL else 56.dp).fillMaxHeight()) {
                    // Свёрнутая панель категорий: узкая колонка значков, выбранная подсвечена; «Влево» у края — развернуть.
                    if (!categoriesVisible) {
                        val railItems = buildList {
                            add(Triple(ALL_CATEGORY, Icons.Default.Apps, "Все каналы"))
                            add(Triple(FAV_CATEGORY, Icons.Default.Star, "Избранное"))
                            add(Triple(RECENT_CATEGORY, Icons.Default.History, "Недавние"))
                            if (specialChannels.isNotEmpty()) add(Triple(SPECIAL_CATEGORY, Icons.Default.Favorite, "Особые"))
                            categoryCounts.forEach { add(Triple(it.first, categoryIcon(it.first), it.first)) }
                        }
                        Column(
                            Modifier.width(56.dp).fillMaxHeight().padding(end = ZenithDimens.paddingS).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            railItems.forEach { (key, icon, label) ->
                                val sel = key == selectedCategory
                                Box(
                                    Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                                        .background(if (sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else Color.Transparent),
                                    Alignment.Center
                                ) {
                                    Icon(icon, contentDescription = label, tint = if (sel) MaterialTheme.colorScheme.primary else ZenithOnSurface.copy(alpha = 0.6f), modifier = Modifier.size(24.dp))
                                }
                            }
                        }
                    }
                    }
                    } // конец «if (!panelMode)»: в панели категории — чипы внутри колонки каналов
                    // 2. Каналы.
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        if (grabbedId != null || catGrab != null) {
                            // Крупная плашка: что двигаем, на каком месте, чем управлять.
                            val bannerText = if (catGrab != null) {
                                "↕ Категория «$catGrab»: место ${catIndex + 1} из ${categoryNames.size}  ·  ${if (panelMode) "←→" else "↑↓"} — двигать, OK — оставить, «Назад» — отмена"
                            } else {
                                val name = visibleChannels.getOrNull(grabIndex)?.canonicalName.orEmpty()
                                "↕ «$name»: место ${grabIndex + 1} из ${visibleChannels.size}  ·  стрелки — двигать, OK — оставить, «Назад» — отменить"
                            }
                            Box(
                                Modifier.fillMaxWidth().padding(bottom = ZenithDimens.paddingS)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f))
                                    .padding(horizontal = ZenithDimens.paddingM, vertical = ZenithDimens.paddingS)
                            ) {
                                Text(
                                    bannerText,
                                    style = MaterialTheme.typography.labelLarge, color = ZenithOnSurface,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (panelMode) {
                            // Категории строкой: OK — выбрать (и перейти к каналам), долгое OK — редактор категории.
                            LazyRow(
                                state = chipsState,
                                horizontalArrangement = Arrangement.spacedBy(ZenithDimens.paddingXS),
                                modifier = Modifier.fillMaxWidth().padding(bottom = ZenithDimens.paddingS)
                            ) {
                                item(key = "all") {
                                    CategoryChip("Все", subscribedChannels.size, selectedCategory == ALL_CATEGORY, requester = if (selectedCategory == ALL_CATEGORY) selectedCatRequester else null,
                                        onClick = { selectedCategoryRaw = ALL_CATEGORY; focusOnCategory = true; collapseCategories() })
                                }
                                item(key = "fav") {
                                    CategoryChip("Избранное", favorites.count { id -> subscribedChannels.any { it.id == id } }, selectedCategory == FAV_CATEGORY, requester = if (selectedCategory == FAV_CATEGORY) selectedCatRequester else null,
                                        onClick = { selectedCategoryRaw = FAV_CATEGORY; focusOnCategory = true; collapseCategories() })
                                }
                                item(key = "recent") {
                                    CategoryChip("Недавние", recents.count { id -> subscribedChannels.any { it.id == id } }, selectedCategory == RECENT_CATEGORY, requester = if (selectedCategory == RECENT_CATEGORY) selectedCatRequester else null,
                                        onClick = { selectedCategoryRaw = RECENT_CATEGORY; focusOnCategory = true; collapseCategories() })
                                }
                                if (specialChannels.isNotEmpty()) item(key = "special") {
                                    CategoryChip("Особые", specialChannels.size, selectedCategory == SPECIAL_CATEGORY, requester = if (selectedCategory == SPECIAL_CATEGORY) selectedCatRequester else null,
                                        onClick = { selectedCategoryRaw = SPECIAL_CATEGORY; focusOnCategory = true; collapseCategories() })
                                }
                                rowItems(categoryCounts, key = { "c_" + it.first }) { (category, count, hidden) ->
                                    CategoryChip(
                                        title = if (editMode && hidden) "$category (скрыта)" else category, count = count, selected = selectedCategory == category,
                                        grabbed = catGrab == category,
                                        requester = if (selectedCategory == category) selectedCatRequester else null,
                                        onClick = if (editMode) { { categoryEditor = category } } else { { selectedCategoryRaw = category; focusOnCategory = true; collapseCategories() } },
                                        onLongClick = { categoryEditor = category }
                                    )
                                }
                            }
                        }
                        if (visibleChannels.isEmpty()) {
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Text(
                                    if (selectedCategory == FAV_CATEGORY && searchQuery.isBlank()) "Избранных каналов пока нет.\nУдерживайте OK на канале и выберите «В избранное»." else "Ничего не найдено",
                                    color = ZenithOnSurface.copy(alpha = 0.6f)
                                )
                            }
                        } else {
                            // Форма — «Меню каналов → Вид карточек»: плитка, широкая плитка или список.
                            val chStyle = chStyleNow
                            val minCell = when (chStyle) {
                                CardStyle.WIDE -> 280.dp
                                CardStyle.LIST -> 340.dp
                                else -> 150.dp
                            } * appearance.sizeMultiplier
                            LazyVerticalGrid(
                                state = gridState,
                                columns = if (chStyle == CardStyle.LIST) GridCells.Fixed(1) else GridCells.Adaptive(minCell),
                                modifier = Modifier.weight(1f).fillMaxWidth()
                                    .onGloballyPositioned { gridLeftPx = it.positionInRoot().x }
                                    .onSizeChanged { gridWidthPx = it.width },
                                verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS),
                                horizontalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS)
                            ) {
                                // Ключ только по id в «Править» и при захвате: порядок меняется на глазах,
                                // а фокус должен оставаться на том же канале.
                                gridItemsIndexed(visibleChannels, key = { i, c -> if (editMode || grabOrder != null) c.id else "${i}_${c.id}" }) { index, ch ->
                                    val leftHolder = remember { FloatArray(1) }
                                    ChannelTileTv(
                                        item = ch,
                                        number = shownNumbers?.get(ch.id) ?: ch.channelNumber,
                                        style = chStyle,
                                        isFavorite = !editMode && ch.id in favorites,
                                        isSpecial = !editMode && ch.id in specialIds,
                                        editMode = editMode,
                                        grabbed = grabbedId == ch.id,
                                        epgVersion = epgVersion,
                                        viewModel = viewModel,
                                        isLast = ch.id == lastPlayedId,
                                        onClick = { if (editMode) editorId = ch.id else { pushRecent(ch.id); rememberCategoryChannel(ch.id); onPlayChannel(ch.id) } },
                                        onLongClick = { editorId = ch.id },
                                        onFocused = { focusedId = ch.id; focusedChannelCategory = selectedCategory; focusOnCategory = false },
                                        modifier = (if (index == (if (startIndex > 0) startIndex else 0)) Modifier.focusRequester(firstRowRequester) else Modifier)
                                            .then(if (ch.id == (grabbedId ?: focusTileId)) Modifier.focusRequester(grabRequester) else Modifier)
                                            .onGloballyPositioned { leftHolder[0] = it.positionInRoot().x }
                                            .onPreviewKeyEvent { e ->
                                                if (e.type != KeyEventType.KeyDown || grabbedId != null) return@onPreviewKeyEvent false
                                                // «Влево» у левого края каналов — на выбранную категорию (и когда панель свёрнута,
                                                // и когда видна: раньше фокус уходил на ближайшую по строке и менял категорию).
                                                if (e.key == Key.DirectionLeft && !panelMode && leftHolder[0] - gridLeftPx < 4f) {
                                                    focusCategoriesRequest++; true
                                                }
                                                // В панели плеера категории — строка чипов над списком: «Вверх» с первого канала — на выбранный чип.
                                                else if (e.key == Key.DirectionUp && panelMode && index == 0) {
                                                    focusCategoriesRequest++; true
                                                }
                                                // «Влево» / «Вправо» на канале в панели — по настройке (общий список действий).
                                                else if (panelMode && e.key == Key.DirectionLeft) runPanelAction(leftAction, ch)
                                                else if (panelMode && e.key == Key.DirectionRight) runPanelAction(rightAction, ch)
                                                else false
                                            }
                                    )
                                }
                            }
                        }
                    }
                    // 3. Сведения о выбранном канале / категории — только в режиме «Список». В плитках (плакат, широкая)
                    // они отнимали ширину у сетки, в боковой панели плеера места тоже нет.
                    if (!panelMode && chStyleNow == CardStyle.LIST) {
                    Spacer(Modifier.width(ZenithDimens.paddingL))
                    if (focusOnCategory) {
                        CategorySummaryPanel(categoryTitle, visibleChannels, favorites, Modifier.width(detailsWidth).fillMaxHeight())
                    } else {
                        val panelChannel = visibleChannels.firstOrNull { it.id == focusedId } ?: visibleChannels.firstOrNull()
                        ChannelPanel(
                            panelChannel, viewModel, epgVersion,
                            onPlay = { panelChannel?.let { pushRecent(it.id); rememberCategoryChannel(it.id); onPlayChannel(it.id) } },
                            onOpenEpg = onOpenEpg,
                            modifier = Modifier.width(detailsWidth).fillMaxHeight()
                        )
                    }
                    }
                }
                if (!panelMode) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = categoriesVisible,
                        modifier = Modifier.zIndex(1f),
                        enter = if (smoothCats) slideInHorizontally(tween(ZenithDurationMedium)) { -it } + fadeIn(tween(ZenithDurationMedium)) else EnterTransition.None,
                        // Уход панели — быстрое затухание без сдвига: иначе она секунду висит поверх списка каналов.
                        exit = if (smoothCats) fadeOut(tween(120)) else ExitTransition.None
                    ) {
                        Box(Modifier.width(categoriesWidth + ZenithDimens.paddingL).fillMaxHeight().padding(end = ZenithDimens.paddingL)) {
                            LazyVerticalGrid(
                                state = catGridState,
                                columns = GridCells.Fixed(1),
                                modifier = Modifier.fillMaxHeight(),
                                verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingXS),
                                horizontalArrangement = Arrangement.spacedBy(ZenithDimens.paddingXS)
                            ) {
                                item(key = "all") {
                                    CategoryRow("Все каналы", subscribedChannels.size, selectedCategory == ALL_CATEGORY, icon = Icons.Default.Apps,
                                        requester = if (selectedCategory == ALL_CATEGORY) selectedCatRequester else null,
                                        onPick = { selectedCategoryRaw = ALL_CATEGORY; focusOnCategory = true; if (it) collapseCategories() })
                                }
                                item(key = "fav") {
                                    CategoryRow("Избранное", favorites.count { id -> subscribedChannels.any { it.id == id } }, selectedCategory == FAV_CATEGORY, icon = Icons.Default.Star,
                                        requester = if (selectedCategory == FAV_CATEGORY) selectedCatRequester else null,
                                        onPick = { selectedCategoryRaw = FAV_CATEGORY; focusOnCategory = true; if (it) collapseCategories() })
                                }
                                item(key = "recent") {
                                    CategoryRow("Недавние", recents.count { id -> subscribedChannels.any { it.id == id } }, selectedCategory == RECENT_CATEGORY, icon = Icons.Default.History,
                                        requester = if (selectedCategory == RECENT_CATEGORY) selectedCatRequester else null,
                                        onPick = { selectedCategoryRaw = RECENT_CATEGORY; focusOnCategory = true; if (it) collapseCategories() })
                                }
                                if (specialChannels.isNotEmpty()) item(key = "special") {
                                    CategoryRow("Особые", specialChannels.size, selectedCategory == SPECIAL_CATEGORY, icon = Icons.Default.Favorite,
                                        requester = if (selectedCategory == SPECIAL_CATEGORY) selectedCatRequester else null,
                                        onPick = { selectedCategoryRaw = SPECIAL_CATEGORY; focusOnCategory = true; if (it) collapseCategories() })
                                }
                                gridItems(categoryCounts, key = { "c_" + it.first }) { (category, count, hidden) ->
                                    // Долгое OK — редактор категории; в «Править» его открывает и обычное OK.
                                    CategoryRow(
                                        title = category, count = count, selected = selectedCategory == category,
                                        icon = categoryIcon(category),
                                        hiddenMark = editMode && hidden,
                                        grabbed = catGrab == category,
                                        requester = if (selectedCategory == category) selectedCatRequester else null,
                                        onClick = if (editMode) { { categoryEditor = category } } else null,
                                        onLongClick = { categoryEditor = category },
                                        onPick = { selectedCategoryRaw = category; focusOnCategory = true; if (it) collapseCategories() }
                                    )
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }

    // ---------- Окна ----------
    val viewIds = visibleChannels.map { it.id }

    if (menuOpen) {
        ChannelsMenuDialog(
            editMode = editMode,
            isChecking = isChecking,
            epgBusy = epgBusy,
            onCheckAll = { viewModel.checkAll() },
            onRefreshEpg = { viewModel.refreshEpg { msg -> android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show() } },
            onToggleEdit = { onEditModeChange(!editMode) },
            onOpenSources = onOpenSources,
            onDismiss = { menuOpen = false },
            showSources = !panelMode,
            parentalLocked = parentalLocked,
            onParental = {
                viewModel.parental.setLocked(!parentalLocked)
                parentalLocked = viewModel.parental.locked
                viewModel.load()
            }
        )
    }

    editorId?.let { id -> allChannels.firstOrNull { it.id == id } }?.let { ch ->
        val pos = visibleChannels.indexOfFirst { it.id == ch.id } + 1
        ChannelEditorDialog(
            channel = ch,
            position = pos,
            total = visibleChannels.size,
            isFavorite = ch.id in favorites,
            isChecking = isChecking,
            onToggleFavorite = { toggleFavorite(ch.id) },
            isSpecial = ch.id in specialIds,
            onToggleSpecial = { toggleSpecial(ch.id) },
            onToggleHidden = { viewModel.setHidden(ch.id, !ch.isHidden) },
            onRename = { renameTarget = ch; editorId = null },
            onCheck = { viewModel.checkOne(ch.id) },
            // Все перемещения идут через видимый режим «захвата»: окно закрывается, канал виден в списке,
            // список прокручивается за ним; дальше — стрелки, OK — оставить, «Назад» — отменить.
            onTop = { editorId = null; grabStart(ch.id); grabMove(-viewIds.size) },
            onBottom = { editorId = null; grabStart(ch.id); grabMove(viewIds.size) },
            onGrab = { editorId = null; grabStart(ch.id) },
            onToPosition = { positionTarget = ch; editorId = null },
            onSetNumber = { numberTarget = ch; editorId = null },
            onCategory = { categoryPickTarget = ch; editorId = null },
            onSimilar = { mergeTarget = ch; editorId = null },
            onDelete = { deleteTarget = ch; editorId = null },
            // В панели меню «Каналы» нет, поэтому «Править каналы» живёт здесь (долгое OK на канале).
            editMode = if (panelMode) editMode else null,
            onToggleEditMode = { onEditModeChange(!editMode); editorId = null },
            onDismiss = { editorId = null }
        )
    }
    categoryEditor?.let { name ->
        val info = categoryCounts.firstOrNull { it.first == name }
        if (info == null) {
            // Категория исчезла (скрыли, переименовали, объединили) — окно закрываем.
            LaunchedEffect(name) { categoryEditor = null }
        } else {
            val pos = categoryNames.indexOf(name) + 1
            CategoryEditorDialog(
                name = name,
                channelCount = info.second,
                isHidden = info.third,
                position = pos,
                total = categoryNames.size,
                onToggleHidden = { viewModel.setCategoryHidden(if (name == NO_CATEGORY) null else name, !info.third) },
                onRename = { renameCategoryTarget = name; categoryEditor = null },
                onGrab = { categoryEditor = null; catGrabStart(name) },
                onTop = { categoryEditor = null; catGrabStart(name); catMove(-categoryNames.size) },
                onBottom = { categoryEditor = null; catGrabStart(name); catMove(categoryNames.size) },
                onDismiss = { categoryEditor = null }
            )
        }
    }
    renameTarget?.let { target ->
        RenameChannelDialog(
            channel = target,
            onConfirm = { name, regionHint -> viewModel.rename(target.id, name, regionHint); renameTarget = null; editorId = target.id },
            onDismiss = { renameTarget = null; editorId = target.id }
        )
    }
    positionTarget?.let { target ->
        TvTextInputDialog(
            title = "На позицию",
            subtitle = "«${target.canonicalName}» — место в списке от 1 до ${viewIds.size}",
            hint = "Номер места",
            initial = (viewIds.indexOf(target.id) + 1).coerceAtLeast(1).toString(),
            numeric = true,
            confirmLabel = "Переместить",
            onConfirm = { text ->
                val n = text.toIntOrNull()
                positionTarget = null
                if (n != null) {
                    // Показываем результат в списке: канал встаёт на место, OK — оставить, «Назад» — отменить.
                    editorId = null
                    grabStart(target.id)
                    grabMove((n - 1) - (grabOrder?.indexOf(target.id) ?: 0))
                } else editorId = target.id
            },
            onDismiss = { positionTarget = null; editorId = target.id }
        )
    }
    numberTarget?.let { target ->
        TvTextInputDialog(
            title = "Номер канала",
            subtitle = "Его набирают на пульте. Если номер занят, каналы поменяются номерами.",
            hint = "Номер",
            initial = target.channelNumber.toString(),
            numeric = true,
            confirmLabel = "Сохранить",
            onConfirm = { text ->
                text.toIntOrNull()?.let { viewModel.setNumber(target.id, it) }
                numberTarget = null; editorId = target.id
            },
            onDismiss = { numberTarget = null; editorId = target.id }
        )
    }
    categoryPickTarget?.let { target ->
        CategoryPickerDialog(
            channelName = target.canonicalName,
            categories = (categoryNames + NO_CATEGORY).distinct(),
            current = categoryOf(target),
            noCategoryName = NO_CATEGORY,
            onPick = { cat -> viewModel.moveToCategory(target.id, cat); categoryPickTarget = null; editorId = target.id },
            onNew = { newCategoryTarget = target; categoryPickTarget = null },
            onDismiss = { categoryPickTarget = null; editorId = target.id }
        )
    }
    newCategoryTarget?.let { target ->
        TvTextInputDialog(
            title = "Новая категория",
            subtitle = "Канал «${target.canonicalName}» будет перенесён в неё",
            hint = "Название категории",
            initial = "",
            numeric = false,
            confirmLabel = "Создать",
            onConfirm = { text ->
                if (text.isNotBlank()) viewModel.moveToCategory(target.id, text.trim())
                newCategoryTarget = null; editorId = target.id
            },
            onDismiss = { newCategoryTarget = null; editorId = target.id }
        )
    }
    renameCategoryTarget?.let { name ->
        TvTextInputDialog(
            title = "Переименовать категорию",
            subtitle = "«$name» — новое имя получат все её каналы",
            hint = "Название категории",
            initial = name,
            numeric = false,
            confirmLabel = "Сохранить",
            onConfirm = { text ->
                if (text.isNotBlank()) {
                    viewModel.renameCategory(name, text.trim())
                    if (selectedCategoryRaw == name) selectedCategoryRaw = text.trim()
                }
                renameCategoryTarget = null
            },
            onDismiss = { renameCategoryTarget = null }
        )
    }
    mergeTarget?.let { target ->
        SimilarChannelsDialog(
            source = target,
            candidates = allChannels.filter { it.id != target.id },
            onSelect = { chosen -> viewModel.merge(target.id, chosen.id); mergeTarget = null },
            onDismiss = { mergeTarget = null; editorId = target.id }
        )
    }
    deleteTarget?.let { target ->
        TvConfirmDialog(
            title = "Удалить канал?",
            text = "«${target.canonicalName}» и все его ссылки от источников будут удалены из списка каналов.",
            confirmLabel = "Удалить",
            onConfirm = { viewModel.delete(target.id); deleteTarget = null },
            onDismiss = { deleteTarget = null; editorId = target.id }
        )
    }
}

@Composable
private fun NumberBadge(n: Int, modifier: Modifier = Modifier) {
    Text(
        fmtNum(n), style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 5.dp, vertical = 1.dp)
    )
}

/** Логотип канала на подложке с номером «001» в углу; без логотипа — цветная плитка с инициалами. */
@Composable
private fun LogoWithBadge(item: ChannelUiItem, number: Int, modifier: Modifier, fraction: Float, onLight: Boolean = false) {
    val bg = if (item.logo == null) brandColor(item.canonicalName).copy(alpha = 0.85f)
    else if (onLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.10f)
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(bg), Alignment.Center) {
        if (item.logo != null) com.platinum.ott.presentation.components.ChannelLogoImage(model = item.logo, name = item.canonicalName, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(fraction))
        else Text(item.canonicalName.take(2).uppercase(), color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        NumberBadge(number, Modifier.align(Alignment.TopStart).padding(4.dp))
    }
}

/** «Название передачи ... Ещё N мин» + (по желанию) полоска прогресса, либо «Прямой эфир», если программы нет. */
@Composable
private fun NowLine(now: ChannelsViewModel.NowShort?, fg: Color = ZenithOnSurface, showBar: Boolean = true) {
    if (now != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(now.title, style = MaterialTheme.typography.bodySmall, color = fg.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("  Ещё ${leftMinutes(now.endMs)} мин", style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.6f), maxLines = 1)
        }
        if (showBar) {
            Spacer(Modifier.height(4.dp))
            ProgressLine(now.progress)
        }
    } else {
        Text("Прямой эфир", style = MaterialTheme.typography.bodySmall, color = fg.copy(alpha = 0.5f), maxLines = 1)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ChannelTileTv(
    item: ChannelUiItem,
    number: Int,
    style: CardStyle,
    isFavorite: Boolean,
    isSpecial: Boolean = false,
    editMode: Boolean,
    grabbed: Boolean = false,
    isLast: Boolean = false,
    epgVersion: Int,
    viewModel: ChannelsViewModel,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Программа грузится только для реально скомпонованных (видимых) плиток, обновление раз в минуту.
    var now by remember(item.id) { mutableStateOf<ChannelsViewModel.NowShort?>(null) }
    LaunchedEffect(item.id, epgVersion) {
        while (true) {
            now = viewModel.nowShort(item.id)
            kotlinx.coroutines.delay(60_000)
        }
    }
    var focused by remember { mutableStateOf(false) }
    val fg = if (focused && !grabbed) FocusInk else ZenithOnSurface
    val tileShape = RoundedCornerShape(14.dp)
    val dim = if (editMode && !item.isVisible) 0.45f else if (item.healthStatus == "dead") 0.5f else 1f
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        shape = ClickableSurfaceDefaults.shape(tileShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (grabbed) accent.copy(alpha = 0.30f) else ZenithOnSurface.copy(alpha = 0.06f),
            focusedContainerColor = if (grabbed) accent.copy(alpha = 0.40f) else FocusPale
        ),
        // Захваченный канал выделен акцентной рамкой и «↕» — видно, что именно двигается.
        border = ClickableSurfaceDefaults.border(
            border = if (grabbed) Border(BorderStroke(3.dp, accent), shape = tileShape) else Border.None,
            // Заметная рамка фокуса: раньше фокус на плитке показывала только светлая заливка.
            focusedBorder = if (grabbed) Border(BorderStroke(3.dp, accent), shape = tileShape) else Border(BorderStroke(2.dp, focusRingColor()), shape = tileShape)
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }
    ) {
        if (style != CardStyle.POSTER) {
            // Широкая плитка / строка списка: логотип с номером слева, название и «сейчас в эфире», справа — значки.
            val list = style == CardStyle.LIST
            Row(Modifier.fillMaxWidth().padding(ZenithDimens.paddingS).alpha(dim), verticalAlignment = Alignment.CenterVertically) {
                LogoWithBadge(item, number, Modifier.width(if (list) 96.dp else 88.dp).height(if (list) 60.dp else 56.dp), 0.78f, onLight = focused && !grabbed)
                Spacer(Modifier.width(ZenithDimens.paddingSM))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Длинное название на плитке с фокусом бежит строкой, без фокуса — обрезается многоточием.
                        Text(
                            item.canonicalName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = fg, maxLines = 1,
                            overflow = if (focused && !grabbed) TextOverflow.Clip else TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false).then(if (focused && !grabbed) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 600) else Modifier)
                        )
                        item.qualities.firstOrNull()?.let { q -> Text("  $q", style = MaterialTheme.typography.labelSmall, color = accent.copy(alpha = 0.85f), maxLines = 1) }
                        if (editMode && !item.isVisible && !grabbed) Text("  скрыт", color = accent, style = MaterialTheme.typography.labelSmall)
                    }
                    NowLine(now, fg)
                }
                Spacer(Modifier.width(ZenithDimens.paddingS))
                if (grabbed) Text("↕", color = accent, style = MaterialTheme.typography.titleSmall)
                else {
                    // «Особый» канал помечен закладкой (как избранный — сердцем); если оба — показываем оба значка.
                    if (isSpecial) Icon(Icons.Default.Bookmark, contentDescription = "В «Особых»", tint = if (focused) fg else accent, modifier = Modifier.size(20.dp))
                    if (isFavorite) Icon(Icons.Default.Favorite, contentDescription = "В избранном", tint = fg, modifier = Modifier.size(20.dp))
                    else if (isLast && !isSpecial) Icon(Icons.Default.Sensors, contentDescription = "Смотрели последним", tint = fg.copy(alpha = 0.7f), modifier = Modifier.size(20.dp))
                }
            }
            return@Surface
        }
        // Плитка: сверху логотип с номером, под ним название, передача и «Ещё N мин».
        Column(Modifier.padding(ZenithDimens.paddingS).alpha(dim)) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(1.6f).clip(RoundedCornerShape(10.dp))
                    .background(if (item.logo == null) brandColor(item.canonicalName).copy(alpha = 0.85f) else if (focused) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.10f)),
                Alignment.Center
            ) {
                if (item.logo != null) com.platinum.ott.presentation.components.ChannelLogoImage(model = item.logo, name = item.canonicalName, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(0.72f))
                else Text(item.canonicalName.take(2).uppercase(), color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                // Полоска прогресса передачи по нижнему краю логотипа.
                now?.let { n -> Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(n.progress.coerceIn(0f, 1f)).height(4.dp).background(accent)) }
                NumberBadge(number, Modifier.align(Alignment.TopStart).padding(6.dp))
                if (grabbed) Text("↕", color = accent, style = MaterialTheme.typography.titleSmall, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
                else if (editMode && !item.isVisible) Text("скрыт", color = accent, style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
                else if (isFavorite || isSpecial) Row(Modifier.align(Alignment.TopEnd).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (isSpecial) Icon(Icons.Default.Bookmark, contentDescription = "В «Особых»", tint = Color.White, modifier = Modifier.size(18.dp))
                    if (isFavorite) Icon(Icons.Default.Favorite, contentDescription = "В избранном", tint = Color.White, modifier = Modifier.size(18.dp))
                }
                else if (isLast) Icon(Icons.Default.Sensors, contentDescription = "Смотрели последним", tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(18.dp))
            }
            Spacer(Modifier.height(ZenithDimens.paddingXS))
            Text(
                item.canonicalName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = fg, maxLines = 1,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                modifier = if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 600) else Modifier
            )
            NowLine(now, fg, showBar = false)
        }
    }
}

/** Кнопка правой панели: тёмная плашка, в фокусе — яркая бледно-голубая с тёмным текстом. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PanelButton(label: String, icon: ImageVector?, primary: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val fg = if (focused) FocusInk else ZenithOnSurface
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.White.copy(alpha = if (primary) 0.16f else 0.08f),
            focusedContainerColor = FocusPale,
            pressedContainerColor = FocusPale
        ),
        border = zenithFocusBorder(RoundedCornerShape(50)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(label, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1)
        }
    }
}

/**
 * Правая панель выбранного канала: большой логотип с номером, дата, «В эфире» с временем, название передачи,
 * «закончится через N минут», прогресс, кнопки «Смотреть эфир» / «Программа передач ›» и список «Далее»
 * (время, название, «до HH:MM · N мин»); если программы нет — «Программа пока недоступна».
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ChannelPanel(
    channel: ChannelUiItem?,
    viewModel: ChannelsViewModel,
    epgVersion: Int,
    onPlay: () -> Unit,
    onOpenEpg: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).background(ZenithOnSurface.copy(alpha = 0.06f)).verticalScroll(rememberScrollState()).padding(ZenithDimens.paddingM),
        verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS)
    ) {
        if (channel == null) return@Column
        var info by remember(channel.id) { mutableStateOf<ChannelsViewModel.NowNext?>(null) }
        var slots by remember(channel.id) { mutableStateOf<List<ChannelsViewModel.Slot>>(emptyList()) }
        var loaded by remember(channel.id) { mutableStateOf(false) }
        var tick by remember { mutableStateOf(0L) }
        LaunchedEffect(channel.id, epgVersion) {
            loaded = false; info = null; slots = emptyList()
            info = viewModel.nowNext(channel.id)
            slots = viewModel.upcoming(channel.id, 6)
            loaded = true
        }
        // Раз в полминуты пересчитываем «закончится через…».
        LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(30_000); tick++ } }
        val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
        val dateFmt = remember { SimpleDateFormat("d MMMM • EEEE", Locale("ru")) }

        Row(verticalAlignment = Alignment.CenterVertically) {
            LogoWithBadge(channel, channel.channelNumber, Modifier.width(112.dp).height(72.dp), 0.78f)
            Spacer(Modifier.width(ZenithDimens.paddingS))
            Column(Modifier.weight(1f)) {
                Text(channel.canonicalName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = ZenithOnSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(dateFmt.format(Date()), style = MaterialTheme.typography.bodySmall, color = ZenithOnSurface.copy(alpha = 0.7f), maxLines = 1)
            }
        }
        val i = info
        if (i == null) {
            if (loaded) Text("Программа пока недоступна", style = MaterialTheme.typography.bodyMedium, color = ZenithOnSurface.copy(alpha = 0.55f))
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF3DDC84)))
                Spacer(Modifier.width(6.dp))
                Text("В эфире", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color(0xFF3DDC84))
                Spacer(Modifier.weight(1f))
                Text("${fmt.format(Date(i.startMs))}–${fmt.format(Date(i.endMs))}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = ZenithOnSurface)
            }
            Text(i.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = ZenithOnSurface, maxLines = 3, overflow = TextOverflow.Ellipsis)
            val left = remember(tick, i.endMs) { leftMinutes(i.endMs) }
            Text("Закончится через ${ruMinutes(left)}", style = MaterialTheme.typography.bodyMedium, color = ZenithOnSurface.copy(alpha = 0.75f))
            ProgressLine(i.progress)
            if (!i.description.isNullOrBlank()) {
                Text(i.description, style = MaterialTheme.typography.bodySmall, color = ZenithOnSurface.copy(alpha = 0.6f), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(ZenithDimens.paddingXS))
        PanelButton("Смотреть эфир", Icons.Default.PlayArrow, primary = true, onClick = onPlay)
        PanelButton("Программа передач  ›", Icons.Default.CalendarMonth, primary = false, onClick = onOpenEpg)
        if (slots.isNotEmpty()) {
            Spacer(Modifier.height(ZenithDimens.paddingXS))
            Text("Далее", style = MaterialTheme.typography.labelLarge, color = ZenithOnSurface.copy(alpha = 0.55f))
            slots.forEach { slot ->
                val mins = ((slot.endMs - slot.startMs) / 60_000L).coerceAtLeast(1L)
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                    Text(fmt.format(Date(slot.startMs)), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = ZenithOnSurface, modifier = Modifier.width(64.dp))
                    Column(Modifier.weight(1f)) {
                        Text(slot.title, style = MaterialTheme.typography.bodyMedium, color = ZenithOnSurface.copy(alpha = 0.92f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("до ${fmt.format(Date(slot.endMs))} · $mins мин", style = MaterialTheme.typography.labelSmall, color = ZenithOnSurface.copy(alpha = 0.5f), maxLines = 1)
                    }
                }
            }
        }
    }
}

/** Сводка по категории: показывается в панели сведений, пока фокус на категории. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun CategorySummaryPanel(title: String, channels: List<ChannelUiItem>, favorites: Set<String>, modifier: Modifier = Modifier) {
    val alive = channels.count { it.healthStatus == "alive" }
    val dead = channels.count { it.healthStatus == "dead" }
    val hidden = channels.count { it.isHidden || it.categoryHidden }
    val favCount = channels.count { it.id in favorites }
    val archive = channels.count { it.catchupDaysAvailable > 0 }
    Column(
        modifier.clip(ZenithShapeSmall).background(ZenithOnSurface.copy(alpha = 0.05f)).verticalScroll(rememberScrollState()).padding(ZenithDimens.paddingSM),
        verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = ZenithOnSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("Каналов: ${channels.size}", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
        if (channels.isNotEmpty()) {
            Text("Работают: $alive", style = MaterialTheme.typography.bodyMedium, color = ZenithOnSurface.copy(alpha = 0.85f))
            if (dead > 0) Text("Не отвечают: $dead", style = MaterialTheme.typography.bodyMedium, color = ZenithOnSurface.copy(alpha = 0.85f))
            Text("Не проверялись: ${channels.size - alive - dead}", style = MaterialTheme.typography.bodyMedium, color = ZenithOnSurface.copy(alpha = 0.6f))
            if (favCount > 0) Text("В избранном: $favCount", style = MaterialTheme.typography.bodyMedium, color = ZenithOnSurface.copy(alpha = 0.85f))
            if (archive > 0) Text("С архивом передач: $archive", style = MaterialTheme.typography.bodyMedium, color = ZenithOnSurface.copy(alpha = 0.85f))
            if (hidden > 0) Text("Скрыто: $hidden", style = MaterialTheme.typography.bodyMedium, color = ZenithOnSurface.copy(alpha = 0.6f))
        }
        Spacer(Modifier.height(ZenithDimens.paddingXS))
        Text("Удерживайте OK на категории — редактор", style = MaterialTheme.typography.bodySmall, color = ZenithOnSurface.copy(alpha = 0.5f))
    }
}

@Composable
private fun ChannelLogo(item: ChannelUiItem, size: androidx.compose.ui.unit.Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(ZenithOnSurface.copy(alpha = 0.08f)), Alignment.Center) {
        if (item.logo != null) com.platinum.ott.presentation.components.ChannelLogoImage(model = item.logo, name = item.canonicalName, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(0.72f))
        else Text(item.canonicalName.take(2).uppercase(), color = ZenithOnSurface.copy(alpha = 0.5f), style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun ProgressLine(fraction: Float) {
    Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(ZenithOnSurface.copy(alpha = 0.15f))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
    }
}

/**
 * Категория выбирается фокусом (быстрый просмотр без лишнего OK): при фокусе вызывается [onPick] с false.
 * OK (или «Вправо») — [onPick] с true: выбрать и спрятать панель категорий, перейти к каналам.
 * Долгое OK — редактор категории ([onLongClick]); в «Править» обычное OK открывает его же ([onClick]).
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun CategoryRow(
    title: String, count: Int, selected: Boolean,
    icon: ImageVector,
    hiddenMark: Boolean = false,
    grabbed: Boolean = false,
    requester: FocusRequester? = null,
    onClick: (() -> Unit)? = null, onLongClick: (() -> Unit)? = null,
    onPick: (confirm: Boolean) -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick ?: { onPick(true) },
        onLongClick = onLongClick,
        shape = ClickableSurfaceDefaults.shape(ZenithShapeSmall),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (grabbed) accent.copy(alpha = 0.30f) else if (selected) ZenithOnSurface.copy(alpha = 0.12f) else Color.Transparent,
            contentColor = ZenithOnSurface,
            focusedContainerColor = if (grabbed) accent.copy(alpha = 0.40f) else ZenithFocusContainerActive,
            focusedContentColor = ZenithOnSurface,
            pressedContainerColor = accent.copy(alpha = 0.30f),
            pressedContentColor = ZenithOnSurface
        ),
        border = ClickableSurfaceDefaults.border(
            border = if (grabbed) Border(BorderStroke(3.dp, accent)) else Border.None,
            focusedBorder = Border(BorderStroke(if (grabbed) 3.dp else 2.dp, if (grabbed) accent else focusRingColor()))
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = Modifier.fillMaxWidth()
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            .onFocusChanged { if (it.isFocused) onPick(false) }
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight) { onPick(true); true } else false
            }
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = ZenithDimens.paddingM, vertical = ZenithDimens.paddingSM),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = if (selected) accent else ZenithOnSurface.copy(alpha = 0.7f), modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(ZenithDimens.paddingS))
            Text(if (hiddenMark) "$title (скрыта)" else title, style = MaterialTheme.typography.bodyMedium, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, color = if (selected) ZenithOnSurface else ZenithOnSurface.copy(alpha = if (hiddenMark) 0.4f else 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (grabbed) Text("↕ ", color = accent, style = MaterialTheme.typography.titleSmall)
            Text("$count", style = MaterialTheme.typography.labelSmall, color = ZenithOnSurface.copy(alpha = 0.5f))
        }
    }
}

/** Чип категории для боковой панели плеера: тот же выбор, что и строка категории в окне «Каналы». */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun CategoryChip(
    title: String, count: Int, selected: Boolean,
    grabbed: Boolean = false,
    requester: FocusRequester? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (grabbed) accent.copy(alpha = 0.30f) else if (selected) accent.copy(alpha = 0.22f) else ZenithOnSurface.copy(alpha = 0.08f),
            contentColor = ZenithOnSurface,
            focusedContainerColor = if (grabbed) accent.copy(alpha = 0.40f) else ZenithFocusContainerActive,
            focusedContentColor = ZenithOnSurface
        ),
        border = ClickableSurfaceDefaults.border(
            border = if (grabbed) Border(BorderStroke(2.dp, accent)) else Border.None,
            focusedBorder = Border(BorderStroke(2.dp, focusRingColor()))
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = (if (requester != null) Modifier.focusRequester(requester) else Modifier)
    ) {
        Row(Modifier.padding(horizontal = ZenithDimens.paddingM, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (grabbed) Text("↕ ", color = accent, style = MaterialTheme.typography.labelLarge)
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1, color = ZenithOnSurface)
            Spacer(Modifier.width(6.dp))
            Text("$count", style = MaterialTheme.typography.labelSmall, color = ZenithOnSurface.copy(alpha = 0.5f))
        }
    }
}

/**
 * Прокручивает сетку так, чтобы элемент с ключом [key] был виден целиком с запасом в полряда.
 * Если его нет среди скомпонованных (ушёл далеко) — прыгает к нему с одним рядом контекста выше.
 */
private suspend fun ensureGridVisible(state: LazyGridState, key: Any, index: Int, columns: Int) {
    val info = state.layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.key == key }
    if (item == null) {
        state.scrollToItem((index - columns).coerceAtLeast(0))
        return
    }
    val h = item.size.height
    val top = item.offset.y
    val bottom = top + h
    val d = when {
        top < info.viewportStartOffset + h / 2 -> top - info.viewportStartOffset - h / 2
        bottom > info.viewportEndOffset - h / 2 -> bottom - info.viewportEndOffset + h / 2
        else -> 0
    }
    if (d != 0) state.scrollBy(d.toFloat())
}

/**
 * Поиск по каналам: в покое — обычная плашка (фокусируется пультом, клавиатура НЕ
 * появляется сама); по OK переходит в режим ввода и показывает клавиатуру.
 * Тот же приём, что в SearchScreen.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun ChannelSearchField(
    query: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, hint: String = "Поиск",
    // Каждое увеличение значения (> 0) сразу включает ввод и показывает клавиатуру — без лишнего нажатия OK на плашке.
    openRequest: Int = 0
) {
    var isEditing by remember { mutableStateOf(false) }
    var gotFocus by remember { mutableStateOf(false) }
    var wasEditing by remember { mutableStateOf(false) }
    val inputRequester = remember { FocusRequester() }
    val idleRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(openRequest) { if (openRequest > 0) { gotFocus = false; wasEditing = true; isEditing = true } }

    LaunchedEffect(isEditing) { if (!isEditing && wasEditing) idleRequester.safeRequestFocus() }

    if (!isEditing) {
        Surface(
            onClick = { gotFocus = false; wasEditing = true; isEditing = true },
            shape = ClickableSurfaceDefaults.shape(ZenithShapeSmall),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = ZenithOnSurface.copy(alpha = 0.08f),
                focusedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
            ),
            border = zenithFocusBorder(ZenithShapeSmall),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            modifier = modifier.focusRequester(idleRequester)
        ) {
            Text(
                if (query.isEmpty()) hint else query,
                style = TextStyle(if (query.isEmpty()) ZenithOnSurface.copy(alpha = 0.4f) else ZenithOnSurface, 16.sp),
                maxLines = 1,
                modifier = Modifier.padding(ZenithDimens.paddingM, ZenithDimens.paddingSM)
            )
        }
    } else {
        LaunchedEffect(Unit) { inputRequester.safeRequestFocus(); keyboard?.show() }
        BasicTextField(
            value = query,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(ZenithOnSurface, 16.sp),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = { isEditing = false; keyboard?.hide() },
                onDone = { isEditing = false; keyboard?.hide() }
            ),
            modifier = modifier
                .focusRequester(inputRequester)
                .background(ZenithOnSurface.copy(alpha = 0.08f), ZenithShapeSmall)
                .padding(ZenithDimens.paddingM, ZenithDimens.paddingSM)
                .onFocusChanged {
                    if (it.isFocused) gotFocus = true
                    else if (gotFocus) { isEditing = false; keyboard?.hide() }
                },
            decorationBox = { inner -> inner() }
        )
    }
}
