package com.platinum.ott.navigation

import androidx.navigation.NavHostController
import androidx.navigation.NavGraph.Companion.findStartDestination

// Раньше ВСЕ 49 вызовов navigate() в проекте (нижняя панель на телефоне,
// верхняя на TV) были простым navController.navigate("home") без каких-либо
// опций. Для табов (Главная/Избранное/История/Настройки/Поиск/Сериалы) это
// баг: каждый тап создавал НОВЫЙ экземпляр экрана поверх старого в back
// stack вместо того, чтобы вернуться к уже существующему — старый экземпляр
// (со своим ViewModel, со своими загруженными данными) никуда не девался,
// стек только рос. Подтверждено дампом памяти: 11 живых HomeViewModel у
// пользователя, который просто попереключался между вкладками.
//
// launchSingleTop — не плодить дубликат текущего экрана, если он уже сверху.
// popUpTo(startDestination) { saveState = true } — при уходе на другую вкладку
// схлопывать historyстек до начального экрана, а не копить бесконечно.
// restoreState = true — при возврате на вкладку восстанавливать её прежнее
// состояние (скролл и т.п.), а не пересоздавать с нуля.
//
// НЕ применять к "детальной" навигации (detail/{id}, player/{id},
// series/{id}, plugin/{id}) — там каждый переход должен быть отдельной
// записью в стеке, чтобы кнопка "назад" вела на предыдущий фильм/эпизод,
// а не терялась.
fun NavHostController.navigateToTab(route: String) {
    // Корень стека — самый нижний экран, который в нём реально есть. Обычно это стартовый «home», но на ТВ при
    // выключенном каталоге «home» сразу заменяется на «Каналы» (см. NavSidebar) и в стеке его уже нет: popUpTo по
    // стартовому экрану тогда ничего не делал, и переходы «Каналы → Настройки → Каналы → Настройки» копились в стеке,
    // а «Назад» гонял по кругу через те же экраны.
    val root = currentBackStack.value.firstOrNull { it.destination !is androidx.navigation.NavGraph }?.destination?.id
        ?: graph.findStartDestination().id
    navigate(route) {
        popUpTo(root) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

// Цепочка карточек «фильм → актёр → другой фильм → …»: каждый шаг — отдельный экран в стеке, и «Назад» приходилось
// нажимать столько же раз. Теперь в цепочке не больше [maxChain] карточек подряд: на следующем шаге вся цепочка
// сворачивается, и «Назад» выходит на экран, с которого её начали.
private val CONTENT_ROUTES = setOf("detail/{movieId}", "tmdb/{kind}/{tmdbId}", "person/{personId}", "series/{seriesId}")

fun NavHostController.navigateContent(route: String, maxChain: Int = 3) {
    val entries = currentBackStack.value.filter { it.destination !is androidx.navigation.NavGraph }
    var chain = 0
    for (e in entries.asReversed()) { if (e.destination.route in CONTENT_ROUTES) chain++ else break }
    val preChain = entries.getOrNull(entries.size - chain - 1)
    navigate(route) {
        if (chain >= maxChain && preChain != null) popUpTo(preChain.destination.id) { inclusive = false }
    }
}
