package com.platinum.ott

import android.Manifest
import android.app.SearchManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import com.platinum.ott.core.platform.DpadKeyTracker
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.platinum.ott.core.di.ThemeManager
import com.platinum.ott.core.platform.isTV
import com.platinum.ott.navigation.ZenithNavHost
import com.platinum.ott.ui.theme.ZenithBackground
import com.platinum.ott.ui.theme.ZenithTheme
import com.platinum.ott.ui.theme.ZenithTvTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    // Activity — field injection, не конструктор: Hilt заполняет это
    // поле в super.onCreate() ДО того, как выполнится остальной код
    // onCreate() ниже (стандартная гарантия @AndroidEntryPoint).
    @Inject lateinit var themeManager: ThemeManager
    @Inject lateinit var interfacePreferences: com.platinum.ott.core.InterfacePreferences

    // На Android 13+ (TIRAMISU) POST_NOTIFICATIONS — runtime-разрешение,
    // без явного запроса уведомления о новых сериях не показывались бы
    // никогда, даже с настроенным NotificationChannel и рабочим воркером.
    private val notificationPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // Запоминаем время последней стрелки пульта — см. DpadKeyTracker/NavSidebar.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN ->
                    DpadKeyTracker.lastDirectionalKeyMs = SystemClock.uptimeMillis()
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val context = this
        val isTv = isTV(context)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ActivityCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        // Раньше ориентация была зашита в AndroidManifest.xml как
        // android:screenOrientation="landscape" — статически, для ВСЕХ
        // устройств разом. Манифест не может различить ТВ и телефон на
        // этапе сборки — поэтому приложение всегда открывалось в landscape
        // на смартфоне тоже, хотя ZenithNavHost уже правильно выбирает
        // Phone-экраны (PhoneHomeScreen и т.д., портретный Material3) через
        // тот же isTV(). Единственное место, которое реально знает тип
        // устройства — рантайм, поэтому ориентация теперь выставляется здесь.
        requestedOrientation = if (isTv) {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        val intentUri = intent?.data
        val deepLinkMovieId = if (intentUri?.scheme == "zenith" && intentUri.host == "player")
            intentUri.getQueryParameter("id") else null
        val deepLinkDetailId = if (intentUri?.scheme == "zenith" && intentUri.host == "detail")
            intentUri.getQueryParameter("id") else null
        // zenith://series?id=... — раньше уведомление о новой серии просто
        // открывало главный экран без деталей (диплинка на сериал не
        // существовало). Теперь есть SeriesEpisodesScreen — ведём сразу туда.
        val deepLinkSeriesId = if (intentUri?.scheme == "zenith" && intentUri.host == "series")
            intentUri.getQueryParameter("id") else null
        // Раньше ACTION_SEARCH долетал сюда, но дальше никуда не вёл — в
        // приложении не было ни одного экрана поиска, чтобы передать
        // введённый текст. Теперь есть SearchScreen/PhoneSearchScreen.
        val searchQuery = if (intent?.action == Intent.ACTION_SEARCH)
            intent.getStringExtra(SearchManager.QUERY) else null
        // Раньше здесь была проверка ServiceLocator.checkAuthUseCase.execute()
        // (= есть ли сохранённый M3U/Xtream) — при её отсутствии всегда вело
        // на "setup", и попасть на home было нельзя, пока не введён плейлист.
        // Это не учитывало, что бэкенд-каталог ("архив") — независимый
        // источник контента, не требующий вообще никакой авторизации, и
        // HomeViewModel уже готов работать без плейлиста (getPlaylistCatalog
        // просто возвращает пустой список, если M3U/Xtream не настроены —
        // см. HomeViewModel.kt). Раз есть что показать без входа, "setup" не
        // должен быть обязательным шагом — экран настройки source'а по
        // прежнему доступен из Настроек (SettingsScreen → "Подключить
        // источник") для тех, кто хочет добавить свой M3U/Xtream поверх.
        val startDestination = when {
            deepLinkMovieId != null -> "player/$deepLinkMovieId"
            deepLinkDetailId != null -> "detail/$deepLinkDetailId"
            deepLinkSeriesId != null -> "series/$deepLinkSeriesId"
            !searchQuery.isNullOrBlank() -> "search?q=${java.net.URLEncoder.encode(searchQuery, "UTF-8")}"
            else -> if (com.platinum.ott.feed.FeedPreferences(this).startOnFeed) "feed" else "home"
        }
        setContent {
            // Раньше ZenithTheme брал только системную тему, пользовательский
            // переключатель в настройках ни на что не влиял. Раньше поток брался
            // из ServiceLocator.darkThemeFlow — теперь темой владеет Hilt-синглтон
            // ThemeManager (core/di/ThemeManager.kt), SettingsViewModel пишет и
            // читает тот же инстанс, мост-дублирование через ServiceLocator убран.
            // Светлую тему убрали — приложение только тёмное (см. Color.kt).
            val appearance by interfacePreferences.appearance.collectAsState()
            androidx.compose.runtime.CompositionLocalProvider(com.platinum.ott.ui.theme.LocalAppearance provides appearance) {
            ZenithTheme(isTv = isTv, accent = appearance.accent) {
                // ИСПРАВЛЕНО: ZenithTvTheme() существовала в Theme.kt, но
                // никогда и нигде не вызывалась во всём проекте — TV-экраны
                // (androidx.tv.material3.MaterialTheme.colorScheme.xxx)
                // без неё получали встроенную дефолтную схему библиотеки
                // tv-material3, а не Zenith-тему и уж тем более не
                // пользовательский переключатель. compose.material3-виджеты,
                // которые тоже встречаются на TV-экранах (AlertDialog,
                // CircularProgressIndicator) — уже получают тему от внешнего
                // ZenithTheme{}, им отдельная обёртка не нужна.
                if (isTv) {
                    ZenithTvTheme(accent = appearance.accent) {
                        ZenithNavHost(
                            startDestination = startDestination,
                            isTV = isTv,
                            modifier = Modifier.fillMaxSize().background(ZenithBackground)
                        )
                    }
                } else {
                    ZenithNavHost(
                        startDestination = startDestination,
                        isTV = isTv,
                        modifier = Modifier.fillMaxSize().background(ZenithBackground)
                    )
                }
            }
            }
        }
    }
}
