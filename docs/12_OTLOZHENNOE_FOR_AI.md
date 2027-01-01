# 12. Отложенное (решение владельца, 2026-10-24)

Раздел для документов проекта: то, что сознательно отложено и сейчас не нужно.

## Автотесты — отложены на потом

Решение: тесты, добавленные при работе над планами 09 и 11, **удалены из проекта**. Сейчас не нужны, к ним вернёмся позже. Сборка APK (`assembleDebug`) тесты не запускает и от них не зависит.

### Что было сделано и убрано
- `app/src/test/java/com/platinum/ott/navigation/NavigationRoutesTest.kt` — сверка всех `navigate(...)`/`navigateToTab(...)` и пунктов боковой/нижней панелей с маршрутами из `ZenithNavHost`. Ловит опечатки вроде `catalog_sources` (из-за неё на ТВ вылетала кнопка «Все источники»).
- `app/src/test/java/com/platinum/ott/ui/theme/AppearanceSettingsTest.kt` — умолчания и запасные значения настроек «Внешний вид».
- `app/src/test/java/com/platinum/ott/presentation/settings/SettingsCategoryTest.kt` — порядок и id категорий настроек.
- `.github/workflows/tests.yml` — отдельный workflow `./gradlew testDebugUnitTest` с выгрузкой отчёта. Раньше CI собирал только APK и тесты не запускал вообще.

### Что осталось в проекте от этой работы
- Правка старого `GetPlayableUrlUseCaseTest.kt`: конструктор `GetPlayableUrlUseCase` получил `channelDao`, `channelStreamDao`, `playlistSourceDao`, тест без них не компилировался. Теперь компилируется.

### Что известно про старые тесты (при первом запуске в CI: 61 тест, 3 упали)
1. `GetPlayableUrlUseCaseTest > yt prefix returns backend variants when no plugins are enabled` — `ClassCastException` на строке 169 `GetPlayableUrlUseCase.kt`. Причина: relaxed-мок `GetMovieByIdUseCase.execute` возвращает `kotlin.Result` (value class) не того типа. Лечится явной заглушкой в `setup()`: `coEvery { getMovie.execute(any()) } returns Result.failure(...)`.
2. `SeriesTrackerUseCaseTest > upserts and returns the entity when the next episode date actually changed` и 3. `... upserts when there is no existing schedule row yet` — `updateSchedule()` теперь пропускает всё, что не контент бэкенда (`ContentIdKind.isZenithBackendContent`), а тесты используют id `s1`/`s2`. Лечится id вида `yt_s1`/`yt_s2` (+ полезно добавить тест на пропуск плейлистового id).

### Когда вернёмся к тестам — план
1. Поправить три старых теста (см. выше) и снова включить `tests.yml`.
2. Вернуть `NavigationRoutesTest` (дешёвый, чистая JVM, без зависимостей): проверка маршрутов по исходникам. Самый полезный из всех.
3. Вернуть тесты настроек (`AppearanceSettingsTest`, тест категорий; число категорий теперь 8 — «Плагины» ушли в «Источники»).
4. Compose UI-тесты (Robolectric + `ui-test-junit4`): экран открывается, D-pad ходит между панелями настроек, карточки меняют форму. Нужны зависимости в `build.gradle.kts` (`testImplementation` compose BOM, `ui-test-junit4`, `robolectric`; `debugImplementation` `ui-test-manifest`; `testOptions.unitTests.isIncludeAndroidResources = true`) — делать отдельным шагом, чтобы не рисковать зелёной сборкой.
5. Скриншот-тесты (Roborazzi/Paparazzi) — для «внешнего вида», настройка тяжелее, в самом конце.

## Прочее принятое в этот день
- Режим стрелок пульта в прямом эфире по умолчанию — «Классика» (Вверх — список каналов, Вниз — оверлей, Влево/Вправо ничего не делают). У тех, кто уже выбрал режим в настройках, выбор сохраняется.
- Переключение каналов (стрелки в режимах с переключением, CH+/CH−) идёт только внутри категории, выбранной на экране «Каналы»; ввод номера цифрами — по любому каналу.
- «Плагины» перенесены из отдельной категории настроек в «Источники».

- Плагины перенесены из отдельной категории в «Источники»; на ТВ переключение каналов стрелками идёт только внутри выбранной категории (по номеру — без ограничения).
- Сборка после этих правок упала на дубле `SettingsCategory.kt` (старая копия в `presentation/screens/settings/`), после удаления копии — зелёная.
