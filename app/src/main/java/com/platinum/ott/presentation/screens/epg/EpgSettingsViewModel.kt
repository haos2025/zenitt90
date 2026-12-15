package com.platinum.ott.presentation.screens.epg

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.platinum.ott.core.SessionGraph
import androidx.lifecycle.viewModelScope
import com.platinum.ott.data.repository.EpgStatus
import com.platinum.ott.data.repository.EpgWindow
import kotlinx.coroutines.launch
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * «Настройки → Телепрограмма (EPG)»: состояние и запуск загрузки программы.
 * Само обновление живёт в PlaylistSourceRepository (продолжается при уходе с экрана);
 * здесь только показ состояния и кнопка.
 */
@HiltViewModel
class EpgSettingsViewModel @Inject constructor(
    private val sessionGraph: SessionGraph
) : ViewModel() {
    val status: StateFlow<EpgStatus> = sessionGraph.playlistSourceRepository.epgStatus

    fun refresh() = sessionGraph.playlistSourceRepository.startEpgRefresh()

    init {
        // Итог последнего обновления мог устареть (программу загрузила фоновая задача): счётчики берём из базы.
        viewModelScope.launch { sessionGraph.playlistSourceRepository.refreshEpgStats() }
    }

    // Окно хранения программы: вперёд — часы, назад — предел суток (0 = только 2 часа). По умолчанию минимум без пропусков.
    var futureHours by mutableStateOf(EpgWindow.futureHours); private set
    var pastDays by mutableStateOf(EpgWindow.pastDaysCap); private set
    fun changeFuture(delta: Int) {
        val opts = EpgWindow.FUTURE_OPTIONS_H
        val i = (opts.indexOf(futureHours).takeIf { it >= 0 } ?: opts.indexOf(EpgWindow.DEFAULT_FUTURE_H)) + delta
        futureHours = opts[i.coerceIn(0, opts.lastIndex)]
        sessionGraph.playlistSourceRepository.setEpgFutureHours(futureHours)
    }
    fun changePast(delta: Int) {
        pastDays = (pastDays + delta).coerceIn(0, EpgWindow.MAX_PAST_DAYS)
        sessionGraph.playlistSourceRepository.setEpgPastDays(pastDays)
    }

    // Политика каналов (ChannelPolicy): автоскрытие нерусских, страны СНГ, пропуск EPG для лишних каналов.
    private val policy get() = sessionGraph.channelPolicy
    var autoHideForeign by mutableStateOf(policy.autoHideForeign); private set
    var keepNeighbors by mutableStateOf(policy.keepNeighbors); private set
    var skipEpgExtras by mutableStateOf(policy.skipEpgExtras); private set
    var hideForeignMusic by mutableStateOf(policy.hideForeignMusic); private set
    fun toggleAutoHide() { autoHideForeign = !autoHideForeign; policy.autoHideForeign = autoHideForeign }
    fun toggleKeepNeighbors() { keepNeighbors = !keepNeighbors; policy.keepNeighbors = keepNeighbors }
    fun toggleSkipEpg() { skipEpgExtras = !skipEpgExtras; policy.skipEpgExtras = skipEpgExtras }
    fun toggleHideForeignMusic() { hideForeignMusic = !hideForeignMusic; policy.hideForeignMusic = hideForeignMusic }

    // Сдвиг времени программы, часы (−12…+12). Применяется при следующем обновлении программы.
    var shiftHours by mutableStateOf(sessionGraph.playlistSourceRepository.getEpgShiftHours()); private set
    fun changeShift(delta: Int) {
        shiftHours = (shiftHours + delta).coerceIn(-12, 12)
        sessionGraph.playlistSourceRepository.setEpgShiftHours(shiftHours)
    }

    /** Свои адреса XMLTV (через пробел или запятую). */
    fun getCustomUrls(): String = sessionGraph.playlistSourceRepository.getCustomEpgUrls()
    fun setCustomUrls(value: String) = sessionGraph.playlistSourceRepository.setCustomEpgUrls(value)
}

internal fun shiftLabel(h: Int) = if (h == 0) "нет" else if (h > 0) "+$h ч" else "$h ч"
internal const val HINT_SHIFT = "Если передачи идут не в то время (часовой пояс провайдера) — сдвиньте программу. Применяется при следующем нажатии «Обновить сейчас»."

internal fun futureLabel(h: Int) = "$h ч"
internal fun pastLabel(d: Int) = if (d <= 0) "2 ч (минимум)" else if (d == 1) "1 сутки" else "$d сут."
internal const val HINT_WINDOW =
    "Вперёд: 24 ч — минимум без пропусков (программа обновляется раз в 12 ч). Назад: «2 ч» — минимум; 1–3 суток нужны, чтобы в списке «Программа» " +
        "были прошедшие передачи для архива (у канала — не глубже его архива). Чем меньше, тем меньше места занимает база. " +
        "Лишнее стирается сразу; чтобы подгрузить больше, нажмите «Обновить сейчас»."

internal fun onOff(v: Boolean) = if (v) "вкл" else "выкл"
internal const val HINT_POLICY =
    "Нерусские каналы скрываются автоматически; музыка, 18+, мода, блогеры и «камин/аквариум» остаются, каналы с русским названием или пометкой RU/Multi тоже. " +
        "Скрытые и «безпрограммные» каналы (18+, мода, блогеры, «Особые», камин/аквариум, радио, 24/7, тестовые) не получают телепрограмму. Любой канал или категорию можно показать вручную. " +
        "Каналы мировых списков определяются по стране в tvg-id (например, «….us@SD»). Если музыкальных каналов других стран слишком много — включите «Скрывать зарубежную музыку»."

/** Ввод своих адресов программы (XMLTV): для плейлистов, где в шапке нет url-tvg. */
@androidx.compose.runtime.Composable
fun EpgCustomUrlDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(initial) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { androidx.compose.material3.Text("Свой адрес программы (XMLTV)") },
        text = {
            androidx.compose.material3.OutlinedTextField(
                value = text, onValueChange = { text = it },
                label = { androidx.compose.material3.Text("http://…/epg.xml.gz") },
                placeholder = { androidx.compose.material3.Text("Несколько адресов — через пробел") },
                modifier = androidx.compose.ui.Modifier.fillMaxWidth()
            )
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { onSave(text) }) { androidx.compose.material3.Text("Сохранить") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { androidx.compose.material3.Text("Отмена") } }
    )
}

/** Короткое описание состояния для шапки экрана (общее для ТВ и телефона). */
internal fun epgHeadline(s: EpgStatus): String = when {
    s.running -> "Идёт загрузка…"
    s.ok == null -> "Ещё не запускалось"
    s.ok == true -> "Обновлено ${epgTime(s.finishedAt)}"
    // Новую программу получить не удалось, но прежняя в базе есть и работает: это не «ошибка», а отложенное обновление.
    s.channelsWithEpg > 0 -> "Обновить не удалось (${epgTime(s.finishedAt)}) — действует ранее загруженная программа"
    else -> "Не удалось обновить (${epgTime(s.finishedAt)})"
}

private val PROBLEM_WORDS = listOf(
    "таймаут", "HTTP", "DNS", "оборван", "устарел", "не найден", "ошибка", "повреждён", "памяти", "не отвечает",
    "доступ запрещён", "не нашлось", "нет передач", "не удалось", "Ошибка", "прервано"
)

/** Строки журнала с причинами сбоев (для показа сразу под статусом, чтобы не искать в длинном журнале). */
internal fun epgProblems(s: EpgStatus): List<String> =
    if (s.running) emptyList() else s.lines.filter { l -> PROBLEM_WORDS.any { l.contains(it) } && !l.startsWith("Программу получить") && !l.startsWith("Готово") }.takeLast(4)

internal fun epgSummary(s: EpgStatus): String? =
    if (s.running || s.ok == null) null
    else "Каналов с программой: ${s.channelsWithEpg} из ${s.totalChannels} • программ в базе: ${s.programs}"

/** Подсказка, что делать, если программы нет ни у одного канала или загрузка не удалась. */
internal fun epgAdvice(s: EpgStatus): String? =
    if (!s.running && s.ok == false && s.channelsWithEpg > 0)
        "Источник программы сейчас недоступен или отдал неполный файл (причины — выше и в журнале). Ранее загруженная программа продолжает работать; " +
            "фоновое обновление повторится само (раз в 12 ч и при входе в каналы), либо нажмите «Обновить сейчас»."
    else if (!s.running && s.ok != null && (s.ok == false || s.channelsWithEpg == 0))
        "Программа сопоставляется с каналами по tvg-id или по названию. Если в журнале «в плейлисте нет адреса программы (url-tvg)», " +
            "у источника нет своей программы — тогда берутся запасные адреса. Если файл получен, но «сопоставлено по id 0, по названию 0», " +
            "названия или tvg-id каналов не совпадают с теми, что в файле программы. Пришлите этот журнал — по нему видно, что именно не сошлось."
    else null

private fun epgTime(ms: Long): String =
    if (ms <= 0L) "—" else SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(ms))
