package com.platinum.ott.presentation.screens.logs

import com.platinum.ott.presentation.components.focusRingColor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.platinum.ott.core.AppLog
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.core.platform.safeRequestFocus
import com.platinum.ott.ui.theme.ZenithError
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithShapeSmall
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal val LogWarnColor = Color(0xFFFFC107)
internal val LogInfoColor = Color(0xFF8AA4C2)

internal fun levelColor(level: AppLog.Level): Color = when (level) {
    AppLog.Level.ERROR -> ZenithError
    AppLog.Level.WARN -> LogWarnColor
    AppLog.Level.INFO -> LogInfoColor
}

internal fun levelWord(level: AppLog.Level): String = when (level) {
    AppLog.Level.ERROR -> "ОШИБКА"
    AppLog.Level.WARN -> "ВНИМАНИЕ"
    AppLog.Level.INFO -> "инфо"
}

private val timeFormat = SimpleDateFormat("dd.MM HH:mm:ss", Locale.US)
internal fun formatLogTime(ms: Long): String = timeFormat.format(Date(ms))

/**
 * ТВ: «Настройки → Обслуживание → Журнал ошибок». Записи — новые сверху; по умолчанию показаны только ошибки и
 * предупреждения. Вверх/вниз — по записям (список сам прокручивается за фокусом), OK — развернуть/свернуть запись
 * целиком (стек вызовов, ссылка без секретов). Над списком — кнопки: обновить, фильтр, копировать, сохранить в файл, очистить.
 * Выход — системной «Назад».
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun ErrorLogScreen(@Suppress("UNUSED_PARAMETER") onBack: () -> Unit, viewModel: ErrorLogViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.safeRequestFocus() }
    val visible = state.visible

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            verticalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS),
            modifier = Modifier.align(Alignment.TopCenter).width(860.dp).fillMaxSize().padding(vertical = ZenithDimens.paddingL)
        ) {
            Text("Журнал ошибок", style = MaterialTheme.typography.displaySmall, color = ZenithOnSurface)
            Text(
                if (state.loading) "Загрузка…"
                else "Записей: ${state.entries.size} · ошибок: ${state.errors} · предупреждений: ${state.warnings}" +
                    if (state.onlyProblems) " · показаны только ошибки и предупреждения" else " · показано всё",
                style = MaterialTheme.typography.bodyMedium, color = ZenithOnSurface.copy(alpha = 0.7f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(ZenithDimens.paddingS)) {
                LogButton("Обновить", Modifier.focusRequester(first)) { viewModel.reload() }
                LogButton(if (state.onlyProblems) "Показать всё" else "Только проблемы") { viewModel.toggleFilter() }
                LogButton("Копировать") { viewModel.copy() }
                LogButton("В файл") { viewModel.export() }
                LogButton("Очистить") { viewModel.clear() }
            }
            state.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }

            if (visible.isEmpty() && !state.loading) {
                Text(
                    if (state.onlyProblems) "Ошибок нет. Если что-то не работает — нажмите «Показать всё»: там и обычные события."
                    else "Журнал пуст.",
                    color = ZenithOnSurface.copy(alpha = 0.6f), modifier = Modifier.padding(top = ZenithDimens.paddingM)
                )
            } else {
                val logKeys = remember(visible) { uniqueKeys(visible) { "${it.time}|${it.tag}|${it.message.hashCode()}" } }
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(vertical = 48.dp),
                    modifier = Modifier.fillMaxWidth().weight(1f)
                ) {
                    // Ключ обязан быть уникальным: несколько одинаковых записей за одну миллисекунду
                    // (например, пачка «Проверка каналов: сбой») раньше валили приложение.
                    itemsIndexed(visible, key = { i, _ -> logKeys[i] }) { _, entry -> LogRow(entry) }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LogButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(scale = ButtonDefaults.scale(focusedScale = 1f), onClick = onClick, modifier = modifier) { Text(text) }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LogRow(entry: AppLog.Entry) {
    var expanded by remember { mutableStateOf(false) }
    val lines = remember(entry) { entry.message.lines() }
    val color = levelColor(entry.level)
    Surface(
        onClick = { expanded = !expanded },
        shape = ClickableSurfaceDefaults.shape(ZenithShapeSmall),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = ZenithOnSurface.copy(alpha = 0.05f),
            contentColor = ZenithOnSurface,
            focusedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
            focusedContentColor = ZenithOnSurface,
            pressedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
            pressedContentColor = ZenithOnSurface
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(2.dp, focusRingColor()), shape = ZenithShapeSmall)
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                Spacer(Modifier.width(8.dp))
                Text(formatLogTime(entry.time), fontSize = 13.sp, color = ZenithOnSurface.copy(alpha = 0.7f))
                Spacer(Modifier.width(10.dp))
                Text(levelWord(entry.level), fontSize = 13.sp, color = color)
                Spacer(Modifier.width(10.dp))
                Text(entry.tag, fontSize = 13.sp, color = ZenithOnSurface.copy(alpha = 0.7f))
            }
            if (expanded) {
                Text(
                    entry.message, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = ZenithOnSurface,
                    modifier = Modifier.padding(top = 4.dp)
                )
            } else {
                Text(
                    lines.first(), fontSize = 15.sp, color = ZenithOnSurface, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
                if (lines.size > 1) Text(
                    "ещё ${lines.size - 1} строк — нажмите OK", fontSize = 12.sp, color = ZenithOnSurface.copy(alpha = 0.5f)
                )
            }
        }
    }
}

/** Ключи для LazyColumn без повторов: к повторяющемуся ключу добавляется номер вхождения (#2, #3…). */
internal fun <T> uniqueKeys(items: List<T>, base: (T) -> String): List<String> {
    val seen = HashMap<String, Int>()
    return items.map {
        val b = base(it)
        val n = (seen[b] ?: 0) + 1
        seen[b] = n
        if (n == 1) b else "$b#$n"
    }
}
