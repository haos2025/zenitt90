package com.platinum.ott.presentation.screens.epg

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.focus.onFocusChanged
import com.platinum.ott.ui.theme.ZenithError
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.core.platform.safeRequestFocus
import com.platinum.ott.ui.theme.ZenithOnSurface

/**
 * ТВ: «Настройки → Телепрограмма (EPG)». Статус, кнопка «Обновить сейчас», окно хранения (вперёд/назад) и живой журнал
 * загрузки. Весь экран — один прокручиваемый список: раньше длинный столбец с текстом ниже кнопок не прокручивался
 * пультом (прокрутка идёт за фокусом, а у текста фокуса не было), и нижняя часть — статус, журнал — оставалась за краем
 * экрана. Теперь строки статуса и журнала фокусируются, и список едет за ними. Выход — системной «Назад».
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun EpgSettingsScreen(viewModel: EpgSettingsViewModel = hiltViewModel()) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val buttonRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { buttonRequester.safeRequestFocus() }
    var showUrlDialog by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (showUrlDialog) EpgCustomUrlDialog(
        initial = viewModel.getCustomUrls(),
        onSave = { viewModel.setCustomUrls(it); showUrlDialog = false; viewModel.refresh() },
        onDismiss = { showUrlDialog = false }
    )
    val problems = epgProblems(status)

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = ZenithDimens.paddingXL),
            modifier = Modifier.align(Alignment.TopCenter).width(760.dp).fillMaxHeight()
        ) {
            item { Text("Телепрограмма (EPG)", style = MaterialTheme.typography.displaySmall, color = ZenithOnSurface) }

            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ZenithDimens.paddingM)) {
                    Button(
                        scale = ButtonDefaults.scale(focusedScale = 1f),
                        onClick = { viewModel.refresh() },
                        enabled = !status.running,
                        modifier = Modifier.focusRequester(buttonRequester)
                    ) { Text(if (status.running) "Идёт загрузка…" else "Обновить сейчас") }
                    Button(
                        scale = ButtonDefaults.scale(focusedScale = 1f),
                        onClick = { showUrlDialog = true }
                    ) { Text("Свой адрес XMLTV") }
                    if (status.running) CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }

            // Состояние — сразу под кнопкой обновления, чтобы не искать внизу.
            item { InfoLine(epgHeadline(status), MaterialTheme.typography.titleMedium, ZenithOnSurface) }
            epgSummary(status)?.let { sm -> item { InfoLine(sm, MaterialTheme.typography.bodyMedium, ZenithOnSurface.copy(alpha = 0.8f)) } }
            items(problems) { InfoLine("• $it", MaterialTheme.typography.bodySmall, ZenithError) }

            item { StepRow("Вперёд: ${futureLabel(viewModel.futureHours)}", { viewModel.changeFuture(-1) }, { viewModel.changeFuture(+1) }) }
            item { StepRow("Назад: ${pastLabel(viewModel.pastDays)}", { viewModel.changePast(-1) }, { viewModel.changePast(+1) }) }
            item { InfoLine(HINT_WINDOW, MaterialTheme.typography.bodySmall, ZenithOnSurface.copy(alpha = 0.6f)) }

            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ZenithDimens.paddingM)) {
                    Button(scale = ButtonDefaults.scale(focusedScale = 1f), onClick = { viewModel.changeShift(-1) }) { Text("−1 ч") }
                    Text("Сдвиг программы: ${shiftLabel(viewModel.shiftHours)}", color = ZenithOnSurface)
                    Button(scale = ButtonDefaults.scale(focusedScale = 1f), onClick = { viewModel.changeShift(+1) }) { Text("+1 ч") }
                }
            }
            item { InfoLine(HINT_SHIFT, MaterialTheme.typography.bodySmall, ZenithOnSurface.copy(alpha = 0.6f)) }

            item { Button(scale = ButtonDefaults.scale(focusedScale = 1f), onClick = { viewModel.toggleAutoHide() }) { Text("Скрывать нерусские: ${onOff(viewModel.autoHideForeign)}") } }
            item { Button(scale = ButtonDefaults.scale(focusedScale = 1f), onClick = { viewModel.toggleKeepNeighbors() }) { Text("Оставлять КЗ/БР/КГ: ${onOff(viewModel.keepNeighbors)}") } }
            item { Button(scale = ButtonDefaults.scale(focusedScale = 1f), onClick = { viewModel.toggleSkipEpg() }) { Text("Без EPG лишним: ${onOff(viewModel.skipEpgExtras)}") } }
            item { Button(scale = ButtonDefaults.scale(focusedScale = 1f), onClick = { viewModel.toggleHideForeignMusic() }) { Text("Скрывать зарубежную музыку: ${onOff(viewModel.hideForeignMusic)}") } }
            item { InfoLine(HINT_POLICY, MaterialTheme.typography.bodySmall, ZenithOnSurface.copy(alpha = 0.6f)) }

            item { Text("Журнал", style = MaterialTheme.typography.titleSmall, color = ZenithOnSurface.copy(alpha = 0.6f)) }
            if (status.lines.isEmpty()) {
                item { InfoLine("Пока пусто — нажмите «Обновить сейчас».", MaterialTheme.typography.bodySmall, ZenithOnSurface.copy(alpha = 0.5f)) }
            } else {
                items(status.lines) { InfoLine(it, MaterialTheme.typography.bodySmall, ZenithOnSurface.copy(alpha = 0.75f)) }
            }

            epgAdvice(status)?.let { adv -> item { InfoLine(adv, MaterialTheme.typography.bodySmall, ZenithOnSurface.copy(alpha = 0.55f)) } }
        }
    }
}

/** Строка настройки со ступенями: «−» / значение / «+». */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun StepRow(label: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ZenithDimens.paddingM)) {
        Button(scale = ButtonDefaults.scale(focusedScale = 1f), onClick = onMinus) { Text("−") }
        Text(label, color = ZenithOnSurface, modifier = Modifier.width(300.dp))
        Button(scale = ButtonDefaults.scale(focusedScale = 1f), onClick = onPlus) { Text("+") }
    }
}

/**
 * Текст, на который можно встать фокусом: нужен, чтобы список прокручивался до него пультом.
 * Фокус показан лёгкой подложкой.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun InfoLine(text: String, style: androidx.compose.ui.text.TextStyle, color: androidx.compose.ui.graphics.Color) {
    var focused by remember { androidx.compose.runtime.mutableStateOf(false) }
    Text(
        text, style = style, color = color,
        modifier = Modifier.fillMaxWidth()
            .background(if (focused) ZenithOnSurface.copy(alpha = 0.10f) else androidx.compose.ui.graphics.Color.Transparent)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}
