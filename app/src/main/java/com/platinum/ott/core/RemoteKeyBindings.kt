package com.platinum.ott.core

/**
 * Назначение кнопок пульта в плеере (только ТВ).
 *
 * Для каждой из пяти кнопок (Вверх/Вниз/Влево/Вправо/OK) в двух контекстах (прямой эфир / фильмы, сериалы, архив)
 * можно задать действие на короткое и на долгое нажатие.
 *
 * ПРАВИЛА СОВМЕСТИМОСТИ (чтобы ничего не ломать):
 *  — [KeyAction.DEFAULT] у короткого нажатия = «как было»: работает прежняя логика режима «Стрелки в эфире»
 *    ([LiveArrowMode]) и прежняя перемотка в фильмах. Прежние режимы остаются готовыми наборами.
 *  — [KeyAction.NONE] у долгого нажатия = долгого действия нет, кнопка ведёт себя как раньше (зажатие
 *    Влево/Вправо в фильмах — ускоряющаяся перемотка).
 *  — Единственные новые значения по умолчанию: OK в эфире — короткое «Показать панель», долгое «Список каналов»;
 *    долгое OK в фильмах — «Быстрое меню».
 */
enum class RemoteKey(val title: String) {
    UP("Вверх"), DOWN("Вниз"), LEFT("Влево"), RIGHT("Вправо"), OK("OK")
}

enum class KeyContext(val title: String) {
    LIVE("Прямой эфир"),
    VOD("Фильмы, сериалы, архив")
}

enum class KeyPress(val title: String) {
    SHORT("Короткое нажатие"), LONG("Долгое нажатие (удержание)")
}

/**
 * Действие кнопки. [live]/[vod] — в каком контексте действие имеет смысл (и предлагается в настройках).
 */
enum class KeyAction(val title: String, val live: Boolean, val vod: Boolean) {
    /** Короткое: «как раньше» (по режиму стрелок). Долгое: то же, что [NONE]. */
    DEFAULT("По режиму (как раньше)", true, true),
    NONE("Ничего", true, true),
    SHOW_PANEL("Показать панель, затем её кнопки", true, true),
    TOGGLE_PANEL("Показать / скрыть панель", true, true),
    HIDE_PANEL("Скрыть панель", true, true),
    PLAY_PAUSE("Пауза / воспроизведение", true, true),
    SEEK_FORWARD("Перемотка вперёд", false, true),
    SEEK_BACK("Перемотка назад", false, true),
    NEXT_CHANNEL("Следующий канал", true, false),
    PREV_CHANNEL("Предыдущий канал", true, false),
    LAST_CHANNEL("Предыдущий просмотренный канал", true, false),
    CHANNELS_LIST("Список каналов", true, false),
    /** Список каналов сразу с открытым поиском. Работает всегда, не зависит от блокировки и «Особых». */
    CHANNEL_SEARCH("Поиск каналов", true, false),
    /** Список каналов сразу на «Недавних». Работает всегда. */
    RECENT_CHANNELS("Недавние каналы", true, false),
    /** Текущий канал в «Особые» / убрать. Недоступно, пока включена блокировка 18+ и «Особых» (категория скрыта). */
    SPECIAL("В «Особые» / убрать", true, false),
    PROGRAM("Программа передач", true, false),
    RESTART_PROGRAM("Передача с начала", true, false),
    EPISODES("Список серий", false, true),
    NEXT_EPISODE("Следующая серия", false, true),
    PREV_EPISODE("Предыдущая серия", false, true),
    QUICK_MENU("Быстрое меню", true, true),
    PLAYBACK_MENU("Полное меню воспроизведения", true, true),
    AUDIO("Выбор аудиодорожки", true, true),
    SUBTITLES("Выбор субтитров", true, true),
    QUALITY("Выбор качества", true, true),
    SPEED("Скорость воспроизведения", false, true),
    FAVORITE("В избранное / убрать", true, true);

    fun availableIn(ctx: KeyContext) = if (ctx == KeyContext.LIVE) live else vod
}

/** Действия, которые можно выбрать для кнопки (список в экране «Назначение кнопок»). */
fun keyActionChoices(ctx: KeyContext, press: KeyPress): List<KeyAction> =
    KeyAction.values().filter { a ->
        a.availableIn(ctx) && when (press) {
            // Короткое: «По режиму» первым; «Ничего» тоже допустимо (кнопка отключена).
            KeyPress.SHORT -> true
            // Долгое: «По режиму» не нужно — есть «Ничего».
            KeyPress.LONG -> a != KeyAction.DEFAULT
        }
    }

/**
 * Набор назначений. Хранит только то, что задано явно; всё остальное — значения по умолчанию ([defaultAction]).
 */
data class RemoteKeyBindings(private val stored: Map<String, KeyAction> = emptyMap()) {
    fun get(key: RemoteKey, ctx: KeyContext, press: KeyPress): KeyAction =
        stored[id(key, ctx, press)] ?: defaultAction(key, ctx, press)

    /** Есть ли у кнопки долгое действие (тогда короткое срабатывает при отпускании). */
    fun hasLong(key: RemoteKey, ctx: KeyContext): Boolean =
        get(key, ctx, KeyPress.LONG).let { it != KeyAction.NONE && it != KeyAction.DEFAULT }

    companion object {
        fun id(key: RemoteKey, ctx: KeyContext, press: KeyPress) = "remote_bind_${key.name}_${ctx.name}_${press.name}"

        /** Значения по умолчанию. Всё, что не перечислено, — «как раньше». */
        fun defaultAction(key: RemoteKey, ctx: KeyContext, press: KeyPress): KeyAction = when {
            key == RemoteKey.OK && ctx == KeyContext.LIVE && press == KeyPress.SHORT -> KeyAction.SHOW_PANEL
            key == RemoteKey.OK && ctx == KeyContext.LIVE && press == KeyPress.LONG -> KeyAction.CHANNELS_LIST
            key == RemoteKey.OK && ctx == KeyContext.VOD && press == KeyPress.LONG -> KeyAction.QUICK_MENU
            press == KeyPress.SHORT -> KeyAction.DEFAULT
            else -> KeyAction.NONE
        }

        /**
         * Что на самом деле делает кнопка при [KeyAction.DEFAULT] (для подписи в настройках).
         * Описывает прежнюю логику PlayerScreen: в эфире — по режиму стрелок, в фильмах — перемотка.
         */
        fun legacyAction(key: RemoteKey, ctx: KeyContext, mode: LiveArrowMode): KeyAction =
            if (ctx == KeyContext.VOD) when (key) {
                RemoteKey.LEFT -> KeyAction.SEEK_BACK
                RemoteKey.RIGHT -> KeyAction.SEEK_FORWARD
                RemoteKey.OK -> KeyAction.PLAY_PAUSE
                RemoteKey.DOWN -> KeyAction.SHOW_PANEL
                RemoteKey.UP -> KeyAction.TOGGLE_PANEL
            } else when (key) {
                RemoteKey.OK -> if (mode == LiveArrowMode.UP_DOWN_ZAP) KeyAction.SHOW_PANEL else KeyAction.PLAY_PAUSE
                RemoteKey.UP -> when (mode) {
                    LiveArrowMode.UP_DOWN_ZAP -> KeyAction.NEXT_CHANNEL
                    LiveArrowMode.CLASSIC -> KeyAction.CHANNELS_LIST
                    LiveArrowMode.LEFT_RIGHT_ZAP -> KeyAction.TOGGLE_PANEL
                }
                RemoteKey.DOWN -> if (mode == LiveArrowMode.UP_DOWN_ZAP) KeyAction.PREV_CHANNEL else KeyAction.SHOW_PANEL
                RemoteKey.LEFT -> when (mode) {
                    LiveArrowMode.LEFT_RIGHT_ZAP -> KeyAction.PREV_CHANNEL
                    LiveArrowMode.UP_DOWN_ZAP -> KeyAction.CHANNELS_LIST
                    LiveArrowMode.CLASSIC -> KeyAction.SHOW_PANEL
                }
                RemoteKey.RIGHT -> when (mode) {
                    LiveArrowMode.LEFT_RIGHT_ZAP -> KeyAction.NEXT_CHANNEL
                    LiveArrowMode.UP_DOWN_ZAP -> KeyAction.PROGRAM
                    LiveArrowMode.CLASSIC -> KeyAction.SHOW_PANEL
                }
            }
    }
}
