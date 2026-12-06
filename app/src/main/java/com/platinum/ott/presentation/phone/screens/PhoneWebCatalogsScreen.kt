package com.platinum.ott.presentation.phone.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.platinum.ott.presentation.screens.sources.CatalogTypeDialog
import com.platinum.ott.presentation.screens.sources.WebCatalogsViewModel
import com.platinum.ott.presentation.screens.sources.catalogStatus
import com.platinum.ott.ui.theme.ZenithOnSurface
import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant

/** «Источники → Дополнительные каталоги» (телефон). Те же возможности, что на ТВ. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneWebCatalogsScreen(navController: NavHostController, viewModel: WebCatalogsViewModel = hiltViewModel()) {
    val extras by viewModel.extras.collectAsStateWithLifecycle()
    var showAdd by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Дополнительные каталоги", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = { navController.popBackStack() }) { Icon(Icons.Default.ArrowBack, "Назад") } },
                actions = { IconButton(onClick = { showAdd = true }) { Icon(Icons.Default.Add, "Добавить каталог") } }
            )
        }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
            item {
                Text(
                    "Кроме главного «Веб-архива» можно подключить другие каталоги: Archive.org напрямую (свои запросы), JSON-ленту по ссылке или ещё один сервер. " +
                        "Их ряды появляются на главной и в поиске.",
                    fontSize = 14.sp, color = ZenithOnSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            if (extras.isEmpty()) item { Text("Дополнительных каталогов пока нет. Нажмите «+», чтобы добавить.", fontSize = 15.sp, color = ZenithOnSurfaceVariant, modifier = Modifier.padding(top = 8.dp)) }
            items(extras, key = { it.id }) { c ->
                Column {
                    Row(
                        Modifier.fillMaxWidth().clickable { navController.navigate("web_catalog_settings?catalogId=${c.id}") }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(c.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = ZenithOnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(c.type.title + " · " + c.sourceSummary, fontSize = 13.sp, color = ZenithOnSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                catalogStatus(c), fontSize = 13.sp,
                                color = when { !c.isConfigured -> Color(0xFFFFB74D); c.enabled -> Color(0xFF81C784); else -> ZenithOnSurfaceVariant }
                            )
                        }
                        IconButton(onClick = { viewModel.move(c.id, -1) }, modifier = Modifier.size(40.dp)) { Icon(Icons.Default.KeyboardArrowUp, "Выше") }
                        IconButton(onClick = { viewModel.move(c.id, 1) }, modifier = Modifier.size(40.dp)) { Icon(Icons.Default.KeyboardArrowDown, "Ниже") }
                    }
                    HorizontalDivider(color = Color.White.copy(alpha = 0.07f))
                }
            }
        }
    }
    if (showAdd) CatalogTypeDialog(
        "Новый каталог — выберите тип", null,
        onPick = { t ->
            showAdd = false
            val id = viewModel.add(t)
            navController.navigate("web_catalog_settings?catalogId=$id")
        },
        onDismiss = { showAdd = false }
    )
}
