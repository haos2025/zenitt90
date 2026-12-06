package com.platinum.ott.presentation.screens.sources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import com.platinum.ott.data.repository.ArchiveRow
import com.platinum.ott.data.repository.CatalogType
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * «Сменить каталог»: адрес сервера, совместимого с Zenith. «Проверить» загружает первую страницу и показывает итог
 * до сохранения. [onFromPhone] — только на ТВ (ввод адреса с телефона вместо экранной клавиатуры).
 */
@Composable
fun WebCatalogUrlDialog(
    type: CatalogType,
    draft: String,
    onDraft: (String) -> Unit,
    probe: WebCatalogProbeUi,
    error: String?,
    onCheck: () -> Unit,
    onSave: () -> Unit,
    onFromPhone: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (type == CatalogType.FEED) "Ссылка на JSON-ленту" else "Адрес сервера каталога") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = draft, onValueChange = onDraft, singleLine = true,
                    placeholder = { Text(if (type == CatalogType.FEED) "https://сайт.example/movies.json" else "https://мой-сервер.example/") },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    if (type == CatalogType.FEED)
                        "Ссылка на JSON: массив фильмов или объект с полем items / movies / results. У каждого фильма нужны название " +
                            "и ссылка на видео (stream, url или список streams); постер, год, жанр, рейтинг, описание — по желанию."
                    else
                        "Подойдёт любой сервер, совместимый с Zenith (адреса /catalog, /search, /movie, /stream). " +
                            "Синхронизация и субтитры остаются на основном сервере.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val msg = error ?: probe.message.takeIf { it.isNotBlank() }
                if (msg != null) {
                    val ok = error == null && probe.ok == true
                    Text(
                        msg, fontSize = 14.sp,
                        color = when { error != null || probe.ok == false -> Color(0xFFFF8A80); ok -> Color(0xFF81C784); else -> MaterialTheme.colorScheme.onSurfaceVariant }
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onSave) { Text("Сохранить") } },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(end = 4.dp)) {
                TextButton(onClick = onCheck, enabled = !probe.running) { Text(if (probe.running) "Проверяю…" else "Проверить") }
                if (onFromPhone != null) TextButton(onClick = onFromPhone) { Text("С телефона") }
                TextButton(onClick = onDismiss) { Text("Отмена") }
            }
        }
    )
}

/** Подтверждение возврата на стандартный каталог. */
@Composable
fun WebCatalogResetDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Вернуть стандартный каталог?") },
        text = { Text("Будет снова использоваться сервер Zenith по умолчанию. Остальные настройки веб-архива сохранятся.") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Вернуть") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

/** Выбор типа каталога: при смене у существующего и при добавлении нового. */
@Composable
fun CatalogTypeDialog(title: String, current: CatalogType?, onPick: (CatalogType) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CatalogType.entries.forEach { t ->
                    Column(
                        Modifier.fillMaxWidth().clickable { onPick(t) }.padding(vertical = 8.dp, horizontal = 4.dp)
                    ) {
                        Text(
                            t.title + if (t == current) "  ✓" else "",
                            fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(t.hint, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

/** Название каталога (подпись рядов на главной). */
@Composable
fun CatalogNameDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Название каталога") },
        text = {
            OutlinedTextField(value = text, onValueChange = { text = it.take(40) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        },
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) onSave(text) }, enabled = text.isNotBlank()) { Text("Сохранить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

/** Ряд Archive.org: название, поисковый запрос, порядок выдачи. [onDelete] — только у существующего ряда. */
@Composable
fun ArchiveRowDialog(initial: ArchiveRow?, onSave: (ArchiveRow) -> Unit, onDelete: (() -> Unit)?, onDismiss: () -> Unit) {
    var title by remember { mutableStateOf(initial?.title.orEmpty()) }
    var query by remember { mutableStateOf(initial?.query.orEmpty()) }
    var sort by remember { mutableStateOf(initial?.sort ?: ArchiveRow.SORTS.first().first) }
    val sortTitle = ArchiveRow(title, query, sort).sortTitle
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Новый ряд Archive.org" else "Ряд Archive.org") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it.take(40) }, singleLine = true, label = { Text("Название ряда") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Запрос archive.org") }, placeholder = { Text("collection:feature_films") }, modifier = Modifier.fillMaxWidth())
                Text(
                    "Запрос — как в расширенном поиске archive.org. Примеры: collection:feature_films · " +
                        "collection:film_noir AND year:[1940 TO 1959] · subject:western AND language:eng. " +
                        "Ограничение «только видео, доступное без входа» добавляется само.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = { sort = ArchiveRow(title, query, sort).nextSort().sort }) { Text("Порядок: $sortTitle") }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (query.isNotBlank()) onSave(ArchiveRow(title.trim().ifBlank { query.trim().take(30) }, query.trim(), sort)) }, enabled = query.isNotBlank()) { Text("Сохранить") }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Удалить", color = Color(0xFFFF8A80)) }
                TextButton(onClick = onDismiss) { Text("Отмена") }
            }
        }
    )
}

/** Готовые наборы рядов Archive.org: отметить нужные и добавить. */
@Composable
fun ArchivePresetsDialog(existingTitles: Set<String>, onAdd: (List<ArchiveRow>) -> Unit, onDismiss: () -> Unit) {
    val available = ArchiveRow.PRESETS.filter { it.title !in existingTitles }
    var picked by remember { mutableStateOf(setOf<String>()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Готовые ряды") },
        text = {
            if (available.isEmpty()) Text("Все готовые ряды уже добавлены.")
            else Column {
                available.forEach { p ->
                    Row(
                        Modifier.fillMaxWidth().clickable { picked = if (p.title in picked) picked - p.title else picked + p.title }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = p.title in picked, onCheckedChange = { picked = if (it) picked + p.title else picked - p.title })
                        Spacer(Modifier.width(6.dp))
                        Column {
                            Text(p.title, fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface)
                            Text(p.query, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(available.filter { it.title in picked }) }, enabled = picked.isNotEmpty()) { Text("Добавить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

/** Подтверждение удаления дополнительного каталога. */
@Composable
fun CatalogDeleteDialog(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Удалить каталог «$name»?") },
        text = { Text("Каталог исчезнет с главной и из поиска. Тайтлы из него в избранном и истории останутся в списках, но не откроются.") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Удалить", color = Color(0xFFFF8A80)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}
