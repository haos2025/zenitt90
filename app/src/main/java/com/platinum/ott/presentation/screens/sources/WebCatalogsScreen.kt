package com.platinum.ott.presentation.screens.sources

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant

/**
 * «Источники → Дополнительные каталоги» (ТВ): к главному «Веб-архиву» можно добавить сколько угодно каталогов —
 * Archive.org напрямую, JSON-лента, свой сервер. Каждый — со своими рядами, фильтрами и местом на главной.
 */
@Composable
fun WebCatalogsScreen(onBack: () -> Unit, onOpen: (String) -> Unit, viewModel: WebCatalogsViewModel = hiltViewModel()) {
    val extras by viewModel.extras.collectAsStateWithLifecycle()
    var showAdd by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                .padding(start = ZenithDimens.tvOverscanPadding, end = ZenithDimens.tvOverscanPadding, top = 36.dp, bottom = 24.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvRoundButton(Icons.Default.ArrowBack, "Назад", onBack)
                Spacer(Modifier.width(20.dp))
                Text("Дополнительные каталоги", fontSize = 38.sp, fontWeight = FontWeight.Bold, color = ZenithOnSurface)
            }
            Text(
                "Кроме главного «Веб-архива» можно подключить другие каталоги: Archive.org напрямую (свои запросы), JSON-ленту по ссылке или ещё один сервер. " +
                    "Их ряды появляются на главной и в поиске.",
                fontSize = 18.sp, color = ZenithOnSurfaceVariant, lineHeight = 25.sp, modifier = Modifier.padding(top = 10.dp, bottom = 14.dp)
            )
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                TvSettingRow("Добавить каталог", "Выберите тип: сервер Zenith, Archive.org напрямую или JSON-лента", onClick = { showAdd = true }, modifier = Modifier.focusRequester(first))
                Spacer(Modifier.height(10.dp))
                if (extras.isEmpty()) Text("Дополнительных каталогов пока нет.", fontSize = 18.sp, color = ZenithOnSurfaceVariant, modifier = Modifier.padding(start = 22.dp, top = 8.dp))
                extras.forEachIndexed { i, c ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            TvSettingRow(c.name, c.type.title + " · " + c.sourceSummary, value = catalogStatus(c), onClick = { onOpen(c.id) })
                        }
                        Spacer(Modifier.width(8.dp))
                        TvRoundButton(Icons.Default.KeyboardArrowUp, "Выше", { viewModel.move(c.id, -1) }, size = 48.dp)
                        Spacer(Modifier.width(6.dp))
                        TvRoundButton(Icons.Default.KeyboardArrowDown, "Ниже", { viewModel.move(c.id, 1) }, size = 48.dp)
                    }
                }
            }
        }
        if (showAdd) CatalogTypeDialog("Новый каталог — выберите тип", null,
            onPick = { t -> showAdd = false; onOpen(viewModel.add(t)) }, onDismiss = { showAdd = false })
    }
}
