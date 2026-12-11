package com.platinum.ott.presentation.phone.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import com.platinum.ott.presentation.screens.logs.uniqueKeys
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.platinum.ott.core.AppLog
import com.platinum.ott.presentation.screens.logs.ErrorLogViewModel
import com.platinum.ott.presentation.screens.logs.formatLogTime
import com.platinum.ott.presentation.screens.logs.levelColor
import com.platinum.ott.presentation.screens.logs.levelWord
import com.platinum.ott.ui.theme.ZenithOnSurface

/** Телефон: «Настройки → Обслуживание → Журнал ошибок» (тот же журнал, что на ТВ). Касание записи — развернуть. */
@Composable
fun PhoneErrorLogScreen(navController: NavHostController, viewModel: ErrorLogViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { navController.popBackStack() }) { Icon(Icons.Filled.ArrowBack, contentDescription = "Назад", tint = ZenithOnSurface) }
            Text("Журнал ошибок", style = MaterialTheme.typography.titleLarge, color = ZenithOnSurface)
        }
        Text(
            if (state.loading) "Загрузка…" else "Записей: ${state.entries.size} · ошибок: ${state.errors} · предупреждений: ${state.warnings}",
            style = MaterialTheme.typography.bodySmall, color = ZenithOnSurface.copy(alpha = 0.7f), modifier = Modifier.padding(start = 12.dp)
        )
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { viewModel.reload() }) { Text("Обновить", fontSize = 12.sp) }
            OutlinedButton(onClick = { viewModel.toggleFilter() }) { Text(if (state.onlyProblems) "Всё" else "Проблемы", fontSize = 12.sp) }
            OutlinedButton(onClick = { viewModel.copy() }) { Text("Копия", fontSize = 12.sp) }
            OutlinedButton(onClick = { viewModel.clear() }) { Text("Очистить", fontSize = 12.sp) }
        }
        state.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        val visible = state.visible
        if (visible.isEmpty() && !state.loading) {
            Text(
                if (state.onlyProblems) "Ошибок нет. Нажмите «Всё», чтобы увидеть обычные события." else "Журнал пуст.",
                color = ZenithOnSurface.copy(alpha = 0.6f), modifier = Modifier.padding(12.dp)
            )
        } else {
            val logKeys = remember(visible) { uniqueKeys(visible) { "${it.time}|${it.tag}|${it.message.hashCode()}" } }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
                itemsIndexed(visible, key = { i, _ -> logKeys[i] }) { _, entry -> PhoneLogRow(entry) }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun PhoneLogRow(entry: AppLog.Entry) {
    var expanded by remember { mutableStateOf(false) }
    val color = levelColor(entry.level)
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(ZenithOnSurface.copy(alpha = 0.06f))
            .clickable { expanded = !expanded }.padding(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(6.dp))
            Text("${formatLogTime(entry.time)}  ${levelWord(entry.level)}  ${entry.tag}", fontSize = 11.sp, color = ZenithOnSurface.copy(alpha = 0.7f))
        }
        if (expanded) Text(entry.message, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = ZenithOnSurface, modifier = Modifier.padding(top = 4.dp))
        else Text(entry.message.lineSequence().first(), fontSize = 13.sp, color = ZenithOnSurface, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
    }
}
