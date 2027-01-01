# Zenith OTT — кодек AC-3 (и другие) + обновление Media3: план

Дата: 17.10.2026. Обновлено: 13.11.2026. Документ для отдельного чата.

## 0. СТАТУС НА 2026-11-13 (читать первым)

**Принятое решение:** вариант B на ТЕКУЩЕЙ Media3 **1.4.0**, без обновления Media3. Причина: FFmpeg-расширение — только аудио-рендерер, видео-путь (качество картинки, VOD/OTT) не меняется; обновление Media3 меняет весь плеер и откладывается отдельным необязательным шагом. Раздел 6 («Куда обновляться») и порядок в разделе 7 в этой части **superseded** — см. 0.3.

### 0.1. Проверено (по исходникам тега 1.4.0 и коду проекта `zenitt90-main_30.zip`)
- Тег `1.4.0` репозитория `androidx/media` содержит `libraries/decoder_ffmpeg`; README: FFmpeg **release/6.0**, NDK **r26b**, режимы `EXTENSION_RENDERER_MODE_ON/PREFER`.
- Gradle-модуль называется `:lib-decoder-ffmpeg`; сборка 1.4.0 использует AGP 8.3.2, Gradle 8.4, compileSdk 34, JDK 17.
- `FfmpegLibrary` в 1.4.0 знает форматы AC-3, E-AC-3 (+JOC), MP2, TrueHD, DTS (`dca`).
- `build_ffmpeg.sh` не содержит `--enable-gpl` / `--enable-nonfree` (сборка LGPL-совместимая; статические либы входят в `.so` расширения — условия LGPL проверить при публичной раздаче).
- В проекте: Media3 1.4.0, `DefaultRenderersFactory` с `EXTENSION_RENDERER_MODE_PREFER` (расширения нет — эффекта 0), `setEnableDecoderFallback(true)`, плашка `audioIssue`, proguard `-keep class androidx.media3.decoder.** { *; }`, abiFilters arm64-v8a + armeabi-v7a, minSdk 26.

### 0.2. Сделано
- Добавлен workflow `.github/workflows/build-ffmpeg-aar.yml` (ручной запуск, `workflow_dispatch`): клонирует Media3 1.4.0 и FFmpeg release/6.0, собирает `ac3 eac3 mp2` для 4 ABI, `:lib-decoder-ffmpeg:assembleRelease`, выкладывает артефакт `ffmpeg-decoder-aar` (`decoder_ffmpeg-1.4.0-release.aar`, `aar-contents.txt`, `BUILD-INFO.txt`, лицензия). Приложение не затрагивает.
- **Сборка workflow зелёная** (сообщение Shadow 2026-11-13). Содержимое AAR (наличие `jni/armeabi-v7a` и `jni/arm64-v8a`, `libffmpegJNI.so`, размер) мной **не просматривалось** — проверить по `aar-contents.txt`.

### 0.3. Дальнейшие шаги (новый порядок)
1. Проверить `aar-contents.txt`: есть `jni/armeabi-v7a/*.so` и `jni/arm64-v8a/*.so`, записать размеры.
2. Положить AAR в проект (напр. `app/libs/decoder_ffmpeg-1.4.0-release.aar`), в `app/build.gradle.kts`: `implementation(files("libs/decoder_ffmpeg-1.4.0-release.aar"))`. Транзитивные `media3-decoder`/`exoplayer` 1.4.0 уже есть через exoplayer.
3. `PlayerViewModel.kt`: `EXTENSION_RENDERER_MODE_PREFER` → **`EXTENSION_RENDERER_MODE_ON`** (FFmpeg только если штатный декодер не поддерживает формат; AAC и прочее остаются на железе).
4. Проверить release (R8): расширение грузится по имени класса `androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer`; при необходимости добавить правила из `libraries/decoder_ffmpeg/proguard-rules.txt` (keep native-методов и `growOutputBuffer`). **Не проверено в сборке.**
5. Тест на Xiaomi TV Stick 4K (armeabi-v7a): каналы AC-3/E-AC-3/MP2 со звуком, плашка `audioIssue` не появляется, A/V-синхронизация, нагрев/CPU, время старта, размер APK; регрессия: VOD/HLS/DASH, переключение дорожек, автосубтитры (экстрактор), качество картинки — без изменений.
6. Шаг 0 диагностики (раздел 3) остаётся актуальным: список кодеков с проблемных каналов (текст плашки `audioIssue`) — от него зависит, нужны ли `dca`/`truehd` (пересборка workflow с другим входом `decoders`).
7. Обновление Media3 (1.9.4 / 1.11.1) — только отдельным шагом и по необходимости; для пересборки AAR поменять `MEDIA_TAG` в workflow (README/Gradle нужного тега проверить заново).

### 0.4. Открыто
- Лицензионное/патентное решение по AC-3/E-AC-3 при публичной раздаче — за Shadow.
- Влияние на размер APK и CPU на armeabi-v7a — не измерено.

---
 Код проекта здесь не менялся, кроме двух уже сделанных мелочей (раздел 2).
Всё, что помечено **«не проверено»**, нужно подтвердить в реальной сборке (GitHub Actions) или на устройстве.

---

## 1. Задача и почему она возникла

- Часть IPTV-каналов играет без звука и без ошибки: звук закодирован в AC-3 / E-AC-3 (Dolby Digital) или другом кодеке, которого нет
  у платформенного `MediaCodec` на устройстве (тест: Xiaomi TV Stick 4K).
- Пожелание Shadow: «пускай работают все типы и виды кодеков аудио и видео».
- «Все кодеки» без внешнего декодера невозможны: Media3 из Maven Central умеет только то, что есть в самом Android-устройстве.
  Программные декодеры (FFmpeg) в Maven Central от Google **не публикуются** — их собирают самостоятельно.
- Media3 в проекте — **1.4.0**. Актуальная стабильная — **1.11.1** (10.09.2026); ветка 1.9 — до 1.9.4 (16.05.2026).

## 2. Что уже есть в коде (проверено по архиву `zenitt90-main_18.zip` + правки от 16.10)

- `PlayerViewModel.kt`: `DefaultRenderersFactory(application).setExtensionRendererMode(EXTENSION_RENDERER_MODE_PREFER)` — режим «предпочитать
  расширение», **но самого расширения в проекте нет**, поэтому эффекта пока ноль.
- Добавлено 16.10: `.setEnableDecoderFallback(true)` (если основной декодер не создался — пробовать следующий) и
  `audioIssue` (`PlayerViewModel.audioIssue` → плашка вверху плеера «Звук не воспроизводится: кодек AC3 не поддерживается устройством»,
  когда в потоке есть аудиодорожки, но ни одна не поддерживается).
- Media3-модули: `exoplayer`, `exoplayer-hls`, `exoplayer-dash`, `ui`, `datasource-okhttp`, `transformer` (все 1.4.0, версия — `media3` в
  `gradle/libs.versions.toml`).
- Файлы, где используется Media3: `PlayerViewModel.kt`, `PlayerScreen.kt`, `PhonePlayerScreen.kt`, `SessionGraph.kt`,
  `core/subtitles/StreamAudioExtractor.kt`, `res/layout/player_view_texture.xml` (PlayerView, `surface_type="texture_view"`).
- `proguard-rules.pro`: `-dontwarn androidx.media3.**; -keep class androidx.media3.decoder.** { *; }` — release с `isMinifyEnabled = true`.
- Сборка: AGP 8.6.0, Kotlin 2.1.20, compileSdk/targetSdk 35, minSdk 26, ABI `arm64-v8a` + `armeabi-v7a`, JDK 21 в CI.

## 3. Шаг 0 — сначала диагностика (не писать код вслепую)

Не каждый «канал без звука» — это AC-3. Нужно подтвердить причину:

1. Запустить сборку с плашкой `audioIssue` и открыть проблемные каналы. Плашка называет MIME кодека (AC3, EAC3, MP2, DTS и т.п.).
2. Если плашки нет, а звука нет — причина другая (громкость дорожки, неверно выбранная дорожка, рассинхрон, ошибка декодера в logcat).
   Тогда FFmpeg не нужен.
3. Собрать список реально встречающихся кодеков на каналах Shadow (аудио и видео) — от этого зависит набор `ENABLED_DECODERS`.
4. Проверить настройки звука ТВ-приставки (HDMI: Dolby/Авто/Пропуск): при AVR/телевизоре с Dolby Digital возможен **passthrough** —
   Media3 включает его сам по возможностям HDMI-приёмника, декодер тогда не нужен.

Результат шага 0 — таблица «кодек → сколько каналов → решение».

## 4. Варианты добавить AC-3 (и прочие аудио)

| № | Вариант | Плюсы | Минусы / риски |
|---|---|---|---|
| A | **Passthrough** по HDMI (то, что уже умеет Media3) | Ничего не собирать, нет лицензионных вопросов у приложения | Работает только если приёмник/ТВ умеет Dolby Digital; на динамики приставки/наушники звука не будет |
| B | **FFmpeg-расширение, собранное самим проектом в CI** (`androidx/media`, `libraries/decoder_ffmpeg`) | Версия строго совпадает с Media3; набор декодеров минимальный (AC-3, E-AC-3, MP2, при желании DTS/TrueHD) | Нужна нативная сборка в CI (NDK, FFmpeg release/6.0), рост APK и времени сборки; сложнее поддержка |
| C | **Готовый AAR Jellyfin** (`org.jellyfin.media3:media3-ffmpeg-decoder`) | Одна строка в gradle, нативку собирать не надо | На странице Maven Central виден только `1.9.0+1` (зависит от Media3 1.9.0 — **не проверено, есть ли другие версии**); репозиторий под **GPL-3.0** — юридически разобраться до использования; состав декодеров и ABI не подтверждены |
| D | libVLC / ExoPlayer-альтернатива | Играет почти всё | Тяжёлая замена всего плеера, ломает оверлей/субтитры — **не рекомендуется** |

**Рекомендация:** шаг 0 → если подтверждён AC-3/E-AC-3 — вариант **B** (контроль над версией и составом); вариант **C** только как быстрый
эксперимент после проверки лицензии и версий. Вариант A работает независимо от остального.

### 4.1. Лицензии (не юридическая консультация)

- Код модуля `decoder_ffmpeg` — Apache 2.0, но **FFmpeg-библиотеки, которые вы в него собираете, лицензируются отдельно** (LGPL/GPL в зависимости
  от флагов сборки). Для распространения приложения нужна LGPL-сборка без `--enable-gpl` и выполнение условий LGPL (в т.ч. возможность
  заменить библиотеку; динамическая линковка `.so` это упрощает).
- Патентный статус AC-3 / E-AC-3 / DTS по странам **не проверен** — решение за Shadow (приложение распространяется публично или нет).

## 5. План варианта B (сборка FFmpeg-расширения)

Основано на README `libraries/decoder_ffmpeg` (androidx/media). Детали — сверять с README **той версии Media3, на которую переходим**.

1. **Целевая версия Media3** выбрана заранее (раздел 6) — расширение собирается из исходников ТОГО ЖЕ тега `androidx/media`.
2. Параметры сборки (по README):
   - `FFMPEG_MODULE_PATH` = `<media>/libraries/decoder_ffmpeg/src/main`;
   - NDK: README проверен на **r26b** (для ANDROID_ABI ниже 21 — r23c); для проекта (minSdk 26) значение `ANDROID_ABI` = **26** (не выше minSdk);
   - `HOST_PLATFORM=linux-x86_64` (раннер `ubuntu-latest`);
   - FFmpeg: `git clone https://git.ffmpeg.org/ffmpeg.git` ветка **release/6.0**, `--depth=1`, в `<module>/jni/ffmpeg`;
   - `ENABLED_DECODERS=(ac3 eac3 mp2)` — минимум; добавлять `dca` (DTS), `truehd` только если шаг 0 показал нужду;
   - запуск `build_ffmpeg.sh` собирает `armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64` (лишние ABI проект всё равно отфильтрует `abiFilters`);
   - нужны CMake и Ninja (Gradle собирает JNI-обёртку сам).
3. **Подключение в проект** — два пути (выбрать на старте чата, оба **не проверены** в этом проекте):
   - модуль-подпроект: клонировать `androidx/media` на нужный тег в CI, подключить модуль в `settings.gradle.kts` по инструкции верхнеуровневого
     README Media3 («local copy of modules»);
   - либо собрать AAR в отдельном шаге CI и класть его как локальную зависимость (`implementation(files(...))`/локальный Maven).
4. В `PlayerViewModel` менять почти нечего: `DefaultRenderersFactory` сам находит `androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer` через
   рефлексию. Рекомендуется перейти с `PREFER` на **`EXTENSION_RENDERER_MODE_ON`** — FFmpeg только когда платформенный декодер не справился
   (AAC и др. остаются на железе). `PREFER` имеет смысл, лишь если нужно принудительно использовать FFmpeg.
5. **R8/ProGuard (release, minify включён):** расширение подгружается по имени класса — убедиться, что его не вырезало. Текущее правило
   `-keep class androidx.media3.decoder.** { *; }` покрывает `androidx.media3.decoder.ffmpeg.*`, но проверить именно **release**-сборку.
6. Размер: две нативные `.so` (по ABI) — оценить прирост APK после сборки.
7. Видео-кодеки: расширение `decoder_ffmpeg` — **аудио-рендерер** (`FfmpegAudioRenderer`). Видео (например, HEVC/AV1 без железного
   декодера) этим не решается — для видео отдельные расширения (AV1/VP9) и **не входят** в эту задачу; если шаг 0 покажет проблемы с видео,
   вынести в отдельный план.

## 6. Обновление Media3 (ОТЛОЖЕНО — см. раздел 0)

### 6.1. Куда обновляться

| Цель | Комментарий |
|---|---|
| **1.9.4** (май 2026) — рекомендуется как первая цель | Стабильная ветка; minSdk библиотеки 23 (проект — 26, ок). Совпадает по минорной версии с единственным найденным AAR Jellyfin (1.9.0+1). |
| **1.11.1** (сентябрь 2026) — последняя | Само Media3 переведено на Kotlin 2.2.0 (проект — 2.1.20: влияние **не проверено**, Media3 в основном Java); больше удалённых API. Делать вторым шагом, если первый прошёл. |

Прыгать сразу 1.4 → 1.11 не рекомендуется: слишком много изменений за раз, а сборку здесь проверить нельзя.
**Не проверено:** требования версий 1.5–1.11 к `compileSdk`/AGP (в найденных заметках о выпусках они не указаны). Если сборка потребует
compileSdk 36 — потребуется и новее AGP (компоновка AGP 8.6 + compileSdk 36 даёт предупреждение/ошибку, нужно сверять матрицу AGP) —
это отдельный каскад (см. `COMPATIBILITY.md`).

### 6.2. Изменения API из заметок о выпусках (то, что видно), и затрагивает ли это проект

| Версия | Изменение | Затрагивает проект? |
|---|---|---|
| 1.8.0 | `DefaultRenderersFactory.getImageDecoderFactory()` принимает `Context` | Нет (метод не переопределяется) |
| 1.8.0 | Интерфейс `Muxer` вынесен в `media3-muxer`; `MetadataRetriever` — статические методы deprecated | Нет (не используются) |
| 1.8.0 | В Transformer: `addGap()` требует `experimentalSetForceAudioTrack(true)`; `setImageDuration` обязателен для изображений | Нет |
| 1.9.0 | minSdk библиотеки → 23 | Нет (26) |
| 1.9.0 | Transformer: `forceAudioTrack`/`forceVideoTrack` заменены на `trackTypes`; `InAppMp4Muxer` — муксер по умолчанию | **Проверить** `StreamAudioExtractor` (использует `EditedMediaItem.Builder(...).setRemoveVideo(true)` и `.setAudioMimeType(AAC)`) |
| 1.9.0 | `MediaDrmCallback` возвращает `Response` | Нет (DRM не используется) |
| 1.10.0 | `FrameExtractor` перенесён в `media3-inspector-frame`; удалены `ExperimentalFrameExtractor`, `ChannelMixingMatrix.create()` и др. | Нет |
| 1.11.0 | `AudioSink.configure` — data class; `DecoderAudioRenderer.getChannelMapping` → `ImmutableIntArray` | Нет (свои AudioSink не пишем) |
| 1.11.0 | Удалены `exoplayer.MetadataRetriever`, `MediaExtractorCompat` и др. | Нет |
| 1.11.0 | `MediaSession` стал строже к потокам | Нет (MediaSession не используется) |
| 1.11.1 | `setExperimentalEnableHagcPlayback` удалён | Нет |

**Не видно из найденного (нужно читать полные notes версий 1.5–1.7 и всю 1.8):** любые изменения конструктора
`ExoPlayerAssetLoader.Factory(context, DefaultDecoderFactory, Clock, mediaSourceFactory)` и `Transformer.Builder` — именно они используются в
`StreamAudioExtractor.kt` и самые вероятные места ошибок компиляции. `DefaultDecoderFactory` и `Clock` также стоит проверить.

### 6.3. Что реально трогать в коде (ожидаемый перечень)

1. `gradle/libs.versions.toml`: `media3 = "1.4.0"` → целевая версия (один параметр на все модули).
2. `StreamAudioExtractor.kt` — первый кандидат на правки (Transformer/AssetLoader, весь API под `@UnstableApi`).
3. `PlayerViewModel.kt` — `DefaultRenderersFactory`, `OkHttpDataSource`, `DefaultMediaSourceFactory`, `TrackSelectionOverride`, `Tracks`: ожидаются
   без изменений, но проверить по логу сборки.
4. `PlayerScreen.kt`, `PhonePlayerScreen.kt` — `PlayerView`; `player_view_texture.xml` (`surface_type`, `use_controller`) — атрибуты менялись редко, проверить.
5. `proguard-rules.pro` — оставить как есть, проверить release.
6. Зависимость `media3-datasource-okhttp`: проверить версию OkHttp, которую она тянет, против `okhttp = 4.12.0` в проекте (**не проверено**).

## 7. Порядок работ (для нового чата)

0. **Диагностика** (раздел 3): подтвердить кодеки, учесть passthrough. Итог — решение по варианту A/B/C.
1. **Ветка/копия проекта**, свежий `0_build.txt` как отправная точка (update2/3/4 пока не подтверждены сборкой).
2. **Обновить Media3 до 1.9.4** отдельным шагом (без FFmpeg). Исправить ошибки компиляции по логу CI (скорее всего — `StreamAudioExtractor`).
   Проверка на устройстве: VOD, live HLS/TS, DASH, переключение дорожек, субтитры (в т.ч. автосубтитры VOD через Transformer), оверлей.
3. **Подключить FFmpeg-расширение** (вариант B; либо C после проверки лицензии/версий). `ENABLED_DECODERS` — по результатам шага 0.
4. Переключить режим расширения на `ON` (раздел 5, п.4), проверить R8-release и оба ABI.
5. **Проверка на каналах:** AC-3, E-AC-3, MP2, AAC, MP3, DTS (если включён) — звук есть, плашка `audioIssue` не появляется; A/V синхронизация;
   загрузка CPU/нагрев на Xiaomi TV Stick 4K; время старта канала; размер APK.
6. (Позже, отдельно) **Обновить до 1.11.1**, повторить шаги 2 и 5.
7. Обновить документы: `COMPATIBILITY.md` (Media3, NDK, FFmpeg), `README.md`, `03_SLEDUYUSHIE_SHAGI.md`, `PROJECT_STATUS.md`.

## 8. Критерии готовности

- Сборки debug и release (CI) зелёные; `0_build.txt` приложен.
- Каналы с AC-3/E-AC-3 (и MP2) воспроизводятся со звуком на Xiaomi TV Stick 4K.
- Остальные форматы (AAC, MP3, HLS, DASH) работают как раньше; нет регрессий по субтитрам, оверлею, перемотке, переключению дорожек.
- Размер APK и время холодного старта плеера измерены и записаны.
- Лицензионное решение по FFmpeg зафиксировано (какие флаги сборки, какая лицензия, как выполняются условия).

## 9. Что НЕ делать

- Не обновлять Media3 и добавлять FFmpeg одним коммитом — иначе не понять, что сломало сборку.
- Не включать `--enable-gpl`/`--enable-nonfree` во FFmpeg «на всякий случай».
- Не включать в `ENABLED_DECODERS` лишнее (рост размера и лицензионные вопросы) и не переводить **все** форматы на программный декодер
  (`PREFER` + широкий список) — нагрузка на слабую приставку.
- Не подключать Jellyfin-AAR, не проверив версию (совпадение с Media3), ABI, набор декодеров и лицензию.
- Не менять плеер на libVLC ради одного кодека.
- Не полагаться на «все кодеки»: видео-кодеки и экзотические аудио (TrueHD/DTS-HD и т. п.) — отдельное решение после шага 0.

## 10. Источники

- [Заметки о выпусках Media3 (developer.android.com)](https://developer.android.com/jetpack/androidx/releases/media3) — версии и даты (1.9.0 … 1.11.1), изменения API 1.9–1.11.
- [RELEASENOTES.md (androidx/media)](https://github.com/androidx/media/blob/release/RELEASENOTES.md) — изменения 1.8–1.11; блоки 1.5–1.7 и полный 1.8 не были видны.
- [README модуля decoder_ffmpeg (androidx/media)](https://github.com/androidx/media/blob/release/libraries/decoder_ffmpeg/README.md) — NDK r26b, FFmpeg release/6.0, `ENABLED_DECODERS`, режимы `EXTENSION_RENDERER_MODE_ON/PREFER`.
- [media3-ffmpeg-decoder на Maven Central](https://central.sonatype.com/artifact/org.jellyfin.media3/media3-ffmpeg-decoder/) и [jellyfin-androidx-media](https://github.com/jellyfin/jellyfin-androidx-media) — единственный найденный готовый артефакт (1.9.0+1), GPL-3.0.
- Список поддерживаемых аудио-форматов `decoder_ffmpeg` (страница Supported formats) — **не открывалась**, перепроверить в новом чате.

## 11. Подготовка нового чата

Приложить: этот файл, `COMPATIBILITY.md`, `03_SLEDUYUSHIE_SHAGI.md`, свежий архив проекта, свежий `0_build.txt`, а также список проблемных каналов
и текст плашки `audioIssue` с них (кодек). Первое действие — шаг 0.
