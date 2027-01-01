# Zenith OTT — субтитры и внешний плеер: итоги сессии 25–30.10.2026

> **Обновление 02.11.2026:** продолжение — `14_SUBTITLES_CLOUD_PIPELINE_HANDOFF.md`. Изменилось по сравнению с этим документом: ключ Groq уже заведён в Render и облако работает (раздел 1, п. 4 и план 4.2 выполнены частично), внешний плеер проверен на телефоне и Стике, на Render выложен фильтр галлюцинаций, добавлены запасной Cloudflare Worker (не развёрнут), оформление субтитров и статус обработки.


_Документ для переноса в новый чат. Читать вместе с `04_LIVE_SUBTITLES_PLAN.md`, `05_EXTERNAL_PLAYER_PLAN.md`, `10_SIZE_OPTIMIZATION_PLAN.md` и `03_SLEDUYUSHIE_SHAGI.md` (правила). Здесь только то, что сделано и измерено, и что решено делать дальше._

## 1. Главные выводы (коротко)

1. **Локальный Whisper на Xiaomi TV Stick 4K не работает.** Лучший замер: tiny, 4 потока, фрагмент 30 с → 113 с на обработку (×0.26). Прогрев tiny — 207 с, base — 477 с. Для фильма это часы. **Решение Shadow: убрать его из ТВ-сборки/проекта (в отдельном чате).**
2. На телефоне локальный Whisper работает: realme RMX2040 (8 ядер, 64-бит), tiny, 4 потока, фрагмент 30 с → 4.2 с (×7.15), base → 9.6 с (×3.13). Фрагмент 5 с стоит почти столько же, сколько 30 с (Whisper всегда кодирует окно 30 с), поэтому **фразы нужно склеивать в куски до ~28 с**.
3. Стик запускает приложение **32-битным** (`armeabi-v7a`), в его системной строке Whisper нет `ARM_FMA` (на телефоне есть). Добавлена правка `-mfpu=neon-vfpv4` — **не проверена**; если после неё ARM_FMA не появится или скорость не вырастет, вопрос закрыт окончательно: на Стике только облако.
4. **Для ТВ надёжный путь — облачное распознавание через бэкенд.** Бэкенд готов, но ключи не заведены (на 30.10.2026 Shadow нигде не зарегистрирован). Ключи — только в Render → Environment, не в чат и не в код.
5. Внешний плеер v1 написан, но **не собирался и не запускался** (в окружении нет Android-сборки).

## 2. Что сделано

### 2.1 Бэкенд (`zenith-backend`, уже запушен и работает на Render)
- `app/services/stt.py`: цепочка провайдеров Groq → Cloudflare Workers AI → Deepgram (+ прежние OpenAI-совместимые из `STT_FALLBACK_PROVIDERS`). Адаптеры приводят ответы к единому виду `{text, segments[{start,end,text}]}`. При 429/401/402/403 провайдер на время отключается (Cloudflare 429 — до 00:00 UTC, Groq 429 — на 60 с, 401/402/403 — на час); хранится в памяти процесса.
- `app/config.py`: ключи `CLOUDFLARE_ACCOUNT_ID`, `CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_STT_MODEL`, `DEEPGRAM_API_KEY`, `DEEPGRAM_STT_MODEL`; лимит `rate_limit_stt_per_minute` по умолчанию 10 → 30.
- `app/routers/subtitles.py`: `usedFallback` считается относительно первого настроенного провайдера.
- `render.yaml`, `.python-version`, `requirements.txt`: закрытие инцидента eMudhra (Python 3.12.16, pip ≥ 26.2.2, certifi ≥ 2026.10.19) и закрепление `graphql-core>=3.2.0,<3.3.0` (версия 3.3.1 ломала `strawberry-graphql 0.317.2`: `ImportError: cannot import name 'ExecutionContext'`, из-за чего два деплоя падали; старый деплой от 14.09 оставался живым).
- На Render (через коннектор, 29.10.2026) выставлено `PYTHON_VERSION=3.12.16`, `RATE_LIMIT_STT_PER_MINUTE=30`. Деплой стал `live`.
- Проверено локально на подставных ответах: порядок отказов и переходов, разбор ответов. **Не проверено реальными ключами:** формат аудио Cloudflare (base64 в поле `audio`), время сегментов Cloudflare (в документации точно описано только `vtt`), поведение Deepgram на коротких русских кусках.

### 2.2 Автосубтитры (Android)
Как работает конвейер (для видео с известной длительностью): OpenSubtitles (если есть название и год) → иначе генерация окнами вперёд (звук вынимается Media3 Transformer, речь находит Silero VAD, текст — облако через бэкенд, при отказе — локальный Whisper).
Исправлено в `SubtitleOrchestrator.kt` / `CloudSttRepository.kt`:
- Фразы склеиваются в группы (пауза ≤ 2 с, длина ≤ 28 с): один запрос на группу вместо одного на фразу. Раньше лимит 10 запросов/мин приводил к потере почти всей речи (429 считался обычной ошибкой).
- При 429 — ожидание 10 с и до 3 повторов; пауза 3 с между запросами.
- Окна не длиннее 2 минут и начинаются с текущей позиции; перемотанное вперёд пропускается (раньше первое окно тянулось от нуля до позиции + 5 минут одним куском).
- OpenSubtitles пропускается, если нет года.
- Локальный путь тоже получает склеенные группы.
- Известное ограничение: для прямых эфиров (нет длительности) кнопка автосубтитров молча ничего не делает; сообщения «для эфира недоступно» нет.

### 2.3 Внешний плеер v1 (`05_EXTERNAL_PLAYER_PLAN.md`, этапы 1 и частично 2–3)
- `ExternalPlayerActivity` + `ExternalIntentParser`: Zenith в списке «Открыть с помощью» для `http(s)` с MIME `video/*`, HLS/DASH или расширением `.mp4/.mkv/.m3u8/.ts/.avi/.webm`. Отдельная задача (`taskAffinity`), «Назад» возвращает в вызвавшее приложение. Extras MX Player и VLC: название, позиция, заголовки, субтитры; проверка схемы/длин/символов.
- `PlayerViewModel`: `DirectPlayRequest`, `prepareDirect()`, `loadDirect()`; без истории (пустой `currentMovieId`). `PhonePlayerScreen`: `navController` стал nullable, добавлен `onExit`.
- Не сделано: возврат результата вызывающему приложению (позиция/конец), `content://`/`file://`, настройки раздела «Внешний плеер», кэш готовых субтитров, постоянная пометка «идёт распознавание», эфир.
- Не вошло в итоговый архив: экран-разведчик интентов (`IntentSnifferActivity`, этап 0) — не нужен, v1 уже написан.

### 2.4 Замер Whisper (debug)
`WhisperBenchActivity` (значок «Whisper замер», только debug-сборка; после замеров удалён из проекта 30.10.2026), `getSystemInfo()` в JNI, параметр `threads` в `WhisperContext.transcribe`. В `CMakeLists.txt`: принудительный Release (debug давал `-O0`) и флаги VFPv4 для v7a. Результаты замеров — в разделе 1.

## 3. Состав архивов обновления

**`zenith_update_android_2026-10-30.zip`** — 11 файлов, распаковать в корень `zenitt90-main` с заменой. После распаковки `git status` должен показать 11 изменённых/новых файлов (новые: `external/ExternalIntentParser.kt`, `external/ExternalPlayerActivity.kt`). **Экран замера Whisper (`app/src/debug/AndroidManifest.xml` и `app/src/debug/java/com/platinum/ott/debugtools/WhisperBenchActivity.kt`) в архив не входит и из проекта удаляется: если он уже был применён, удалить папку `app/src/debug` целиком** (на него больше ничего не ссылается; в debug-сборке он добавлял второй значок «Whisper замер» рядом с Zenith).

    sha256 (первые 16 символов) и путь:
    6b64c0bb1e09b900…  app/src/main/AndroidManifest.xml
    5d574cd37e709f20…  app/src/main/cpp/CMakeLists.txt
    472d5f67ac85e960…  app/src/main/cpp/jni_bridge.cpp
    3026c99df3978c16…  app/src/main/java/com/platinum/ott/core/subtitles/SubtitleOrchestrator.kt
    78c24c6a780871ec…  app/src/main/java/com/platinum/ott/core/subtitles/whisper/WhisperContext.kt
    fc76a28db068336b…  app/src/main/java/com/platinum/ott/core/subtitles/whisper/WhisperLib.kt
    1daf6bbc7f89f1bb…  app/src/main/java/com/platinum/ott/data/repository/CloudSttRepository.kt
    19a400c534f1bf8e…  app/src/main/java/com/platinum/ott/external/ExternalIntentParser.kt
    cc15246038b4f3ff…  app/src/main/java/com/platinum/ott/external/ExternalPlayerActivity.kt
    75dec97468668c38…  app/src/main/java/com/platinum/ott/presentation/phone/screens/PhonePlayerScreen.kt
    9f593a95cfea0bdb…  app/src/main/java/com/platinum/ott/presentation/screens/player/PlayerViewModel.kt

**`zenith_update_backend_2026-10-30.zip`** — 7 файлов, корень `zenith-backend` (уже применён и работает на Render; архив — для сверки и резервной копии):

    6eb8da559c1acfcd…  .env.example
    a05e0074505ce29f…  .python-version
    89ddf0fe89f6dda8…  app/config.py
    d2a46e4bc56b2e14…  app/routers/subtitles.py
    28b151ea459a12d0…  app/services/stt.py
    f1755e38d6894cd7…  render.yaml
    d528d2b31a1e44b0…  requirements.txt

Сверка: `sha256sum <путь>` в проекте должен совпасть с первыми 16 символами выше.

## 4. План дальше

1. **Отдельный чат: убрать локальный Whisper из ТВ-версии** (по решению Shadow; ориентир — `10_SIZE_OPTIMIZATION_PLAN.md`: нативная библиотека и модели заметно утяжеляют APK). Что учесть:
   - решить, убирать ли его целиком или только на ТВ/32-бит (на телефоне он работает, ×7 у tiny);
   - в `SubtitleOrchestrator.transcribeChunk` ветка `NeedsLocalFallback` ведёт в локальный Whisper — без него нужна понятная ошибка «облако недоступно» вместо тихого пропуска;
   - удалить `WhisperBenchActivity`, `app/src/debug`, `jni_bridge.cpp`, `CMakeLists.txt`, `core/subtitles/whisper/*`, зависимости NDK/CMake в `app/build.gradle.kts`, настройку «скорость/точность» (`getPreferLocalAccuracy`) и пункт в Настройках; проверить `SessionGraph.localWhisperTranscriber`.
   - логика склейки в группы и ожидания при 429 остаётся: она нужна облачному пути.
2. **Облачные ключи (действие Shadow):** сначала Deepgram (`DEEPGRAM_API_KEY`), затем при желании Cloudflare и Groq; всё только в Render → Environment. Затем 3–4 реальных теста по ответам `POST /subtitles/transcribe` (поле `provider`, наличие `startMs/endMs`).
3. **Проверка внешнего плеера на устройствах** (телефон и Стик): выбор Zenith в 2–3 реальных приложениях, воспроизведение, «Назад», включение автосубтитров. Если Zenith не предлагается — выяснить, какой интент шлёт приложение (экран-разведчик можно написать заново, он небольшой).
4. **Доделать внешний плеер:** сообщение «для эфира недоступно», возврат позиции вызывающему приложению, `content://`, постоянная пометка «распознавание в облаке», кэш готовых субтитров по хэшу URL без токенов, настройки.
5. **Живые каналы (`04_LIVE_SUBTITLES_PLAN.md`)** — не начаты; без локального Whisper на ТВ зависят целиком от облака и квот (Groq 7200 с аудио/ч, Cloudflare ≈210 мин/сутки).
6. **Безопасность:** ключ TMDB вшивается в APK через `BuildConfig` (секрет GitHub Actions), его можно достать из APK; при желании вынести TMDB на бэкенд. Идея «свой ключ Groq в настройках приложения» из плана 05 противоречит «ключи только в Render» — из плана убрать.

## 5. Правила и решения, которые действуют
- Ключи — только Render Environment; ни в код, ни в APK, ни в чат.
- Бесплатно, только русский, видео можно задерживать на несколько секунд (live).
- Для внешних ссылок история просмотров не ведётся, диалога согласия на отправку звука нет (нужна видимая пометка и выключатель — пока не сделаны).
- Доставка: только изменённые файлы; больше 3 файлов — один архив поверх проекта.
- Сборка Android — только GitHub Actions (локальной сборки у меня нет): весь код Android этой сессии **вычитан, но не компилировался**; при первой сборке возможны мелкие ошибки.
