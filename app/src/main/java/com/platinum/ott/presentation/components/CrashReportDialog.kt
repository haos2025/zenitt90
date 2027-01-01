package com.platinum.ott.presentation.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.platinum.ott.core.CrashContext
import com.platinum.ott.core.platform.safeRequestFocus

/**
 * Один раз после аварии: короткая выжимка (версия, экран, исключение, начало стека). Можно сфотографировать экран.
 * Полный отчёт остаётся в журнале приложения.
 */
@Composable
fun CrashReportDialog() {
    var text by remember { mutableStateOf(CrashContext.pendingReport.also { CrashContext.pendingReport = null }) }
    val t = text ?: return
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; focus.safeRequestFocus() }
    AlertDialog(
        onDismissRequest = { text = null },
        title = { Text("Прошлый запуск закончился аварией") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text(t, fontSize = 13.sp)
                Text("\nПолный отчёт: Настройки → Журнал ошибок.", fontSize = 13.sp)
            }
        },
        confirmButton = { TextButton(onClick = { text = null }, modifier = Modifier.focusRequester(focus)) { Text("Закрыть") } }
    )
}
