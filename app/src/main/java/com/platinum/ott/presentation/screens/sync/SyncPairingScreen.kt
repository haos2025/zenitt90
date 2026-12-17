package com.platinum.ott.presentation.screens.sync

import com.platinum.ott.presentation.components.tvFocus
import com.platinum.ott.presentation.components.TvRowCard
import com.platinum.ott.presentation.components.tvFocusRow
import com.platinum.ott.ui.theme.ZenithOnSurfaceVariant
import com.platinum.ott.ui.theme.ZenithOnSurface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.platinum.ott.core.platform.ZenithDimens
import com.platinum.ott.core.platform.isTV
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.hilt.navigation.compose.hiltViewModel
import com.platinum.ott.sync.CategoryReport
import com.platinum.ott.sync.DeviceInfo
import com.platinum.ott.sync.SyncReport
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.platinum.ott.ui.theme.*

/**
 * «Мои устройства»: один экран на TV и телефон (обычный material3, фокус пультом работает штатно).
 * Сверху — это устройство и синхронизация через сервер (отчёт, автосинхронизация), ниже — список
 * связанных устройств с подтверждением получения, связывание устройств одним кодом (сервер и Wi-Fi), и в конце «Устройства рядом»
 * (NearbyDevicesSection): локальная синхронизация по Wi-Fi.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncPairingScreen(
    onBackPressed: () -> Unit,
    viewModel: SyncPairingViewModel = hiltViewModel(),
    localSyncViewModel: LocalSyncViewModel = hiltViewModel(),
    pairingHub: PairingHubViewModel = hiltViewModel()
) {
    val devicesState by viewModel.devices.collectAsStateWithLifecycle()
    val syncState by viewModel.syncState.collectAsStateWithLifecycle()
    val reports by viewModel.reports.collectAsStateWithLifecycle()
    val redeemState by viewModel.redeemState.collectAsStateWithLifecycle()
    val pairingState by viewModel.pairingState.collectAsStateWithLifecycle()
    val autoSync by viewModel.autoSync.collectAsStateWithLifecycle()
    val deviceName by viewModel.deviceName.collectAsStateWithLifecycle()
    val linksLost by viewModel.linksLost.collectAsStateWithLifecycle()
    val lastSyncedAtMs by viewModel.lastSyncedAtMs.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()
    var enteredCode by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<DeviceInfo?>(null) }
    var unlinkTarget by remember { mutableStateOf<DeviceInfo?>(null) }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Мои устройства") })
    }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(ZenithDimens.paddingL),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "Свяжите свои устройства, чтобы на всех было одно и то же избранное и история просмотра.",
                color = ZenithOnSurface.copy(0.8f)
            )
            Spacer(Modifier.height(ZenithDimens.paddingS))

            if (linksLost) {
                Text(
                    "Связи с другими устройствами потеряны: это устройство было отвязано или данные на сервере сброшены. " +
                        "Оно зарегистрировано заново — свяжите устройства снова кодом ниже.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall
                )
                TextButton(modifier = Modifier.tvFocus(), onClick = { viewModel.dismissLinksLost() }) { Text("Понятно") }
                Spacer(Modifier.height(ZenithDimens.paddingS))
            }

            // ---- Это устройство и синхронизация ----
            Text("Это устройство", color = ZenithOnSurface, fontWeight = FontWeight.Bold)
            Text(
                if (deviceName.isNotBlank()) deviceName else "Имя появится после первой синхронизации",
                color = ZenithOnSurfaceVariant
            )
            Spacer(Modifier.height(ZenithDimens.paddingS))
            Row(
                Modifier.fillMaxWidth().tvFocusRow().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Switch(modifier = Modifier.tvFocus(fill = true), checked = autoSync, onCheckedChange = { viewModel.setAutoSync(it) })
                Spacer(Modifier.width(ZenithDimens.paddingS))
                Column {
                    Text("Автосинхронизация через сервер", color = ZenithOnSurface)
                    Text(
                        "Избранное и история — раз в 30 минут и вскоре после изменений",
                        color = ZenithOnSurfaceVariant, style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            Spacer(Modifier.height(ZenithDimens.paddingS))
            Text(
                if (lastSyncedAtMs > 0) "Последняя синхронизация: ${formatTime(lastSyncedAtMs)}"
                else "Синхронизация ещё ни разу не выполнялась на этом устройстве",
                color = if (lastSyncedAtMs > 0) ZenithSuccess else ZenithOnSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            when (val st = syncState) {
                is SyncRunState.Running -> Text("Синхронизация…", color = ZenithOnSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                is SyncRunState.Failed -> Text(st.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                is SyncRunState.Idle -> {}
            }
            Button(modifier = Modifier.tvFocus(), onClick = { viewModel.syncNow() }, enabled = syncState !is SyncRunState.Running) {
                Text("Синхронизировать сейчас")
            }
            reports.firstOrNull()?.let { latest ->
                Spacer(Modifier.height(ZenithDimens.paddingS))
                SyncReportCard(latest)
            }
            if (reports.size > 1) {
                Spacer(Modifier.height(ZenithDimens.paddingS))
                Text("Предыдущие синхронизации", color = ZenithOnSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                reports.drop(1).take(5).forEach { r ->
                    Text(
                        "${formatTime(r.finishedAt)} · ${triggerLabel(r.trigger)} · " +
                            if (r.ok) "получено ${r.favorites.received + r.history.received}, отправлено ${r.favorites.sent + r.history.sent + r.favorites.deletedSent + r.history.deletedSent}"
                            else "ошибка: ${r.error ?: "—"}",
                        color = ZenithOnSurfaceVariant, style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            Spacer(Modifier.height(32.dp))
            HorizontalDivider(color = Color.DarkGray)
            Spacer(Modifier.height(24.dp))

            // ---- Список устройств ----
            Text("Связанные устройства", color = ZenithOnSurface, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(ZenithDimens.paddingS))
            when {
                !viewModel.isRegistered ->
                    Text("Список появится после первой синхронизации или связывания.", color = ZenithOnSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                devicesState.loading && devicesState.devices.isEmpty() -> CircularProgressIndicator()
                else -> devicesState.devices.forEach { d ->
                    DeviceCard(
                        device = d,
                        onRename = { renameTarget = d },
                        onUnlink = { unlinkTarget = d }
                    )
                    Spacer(Modifier.height(ZenithDimens.paddingS))
                }
            }
            devicesState.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            actionMessage?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                TextButton(modifier = Modifier.tvFocus(), onClick = { viewModel.dismissActionMessage() }) { Text("Скрыть") }
            }
            if (viewModel.isRegistered) {
                TextButton(modifier = Modifier.tvFocus(), onClick = { viewModel.refreshDevices() }) { Text("Обновить список") }
            }

            Spacer(Modifier.height(24.dp))
            HorizontalDivider(color = Color.DarkGray)
            Spacer(Modifier.height(24.dp))

            // ---- Связать устройство: один код и один ввод для обоих способов (сервер и Wi-Fi) ----
            PairingHubSection(pairingHub, localSyncViewModel, onLinked = { viewModel.refreshDevices() })

            Spacer(Modifier.height(40.dp))
            HorizontalDivider(color = Color.DarkGray)
            Spacer(Modifier.height(40.dp))

            // Второй, независимый канал: устройства рядом по Wi-Fi (без интернета и сервера).
            NearbyDevicesSection(localSyncViewModel)

            Spacer(Modifier.height(ZenithDimens.paddingL))
        }
    }

    renameTarget?.let { target ->
        var text by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Переименовать устройство") },
            text = { OutlinedTextField(modifier = Modifier.tvFocus(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)), value = text, onValueChange = { if (it.length <= 64) text = it }, singleLine = true) },
            confirmButton = {
                TextButton(modifier = Modifier.tvFocus(), onClick = { viewModel.renameDevice(target.id, text); renameTarget = null }, enabled = text.isNotBlank()) { Text("Сохранить") }
            },
            dismissButton = { TextButton(modifier = Modifier.tvFocus(), onClick = { renameTarget = null }) { Text("Отмена") } }
        )
    }
    unlinkTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { unlinkTarget = null },
            title = { Text("Отвязать устройство?") },
            text = {
                Text(
                    if (target.isCurrent) "Это устройство перестанет синхронизироваться с остальными. Данные на нём останутся."
                    else "«${target.name}» перестанет получать ваши избранное и историю. Данные на нём останутся."
                )
            },
            confirmButton = { TextButton(modifier = Modifier.tvFocus(), onClick = { viewModel.unlinkDevice(target.id); unlinkTarget = null }) { Text("Отвязать") } },
            dismissButton = { TextButton(modifier = Modifier.tvFocus(), onClick = { unlinkTarget = null }) { Text("Отмена") } }
        )
    }
}

@Composable
private fun DeviceCard(device: DeviceInfo, onRename: () -> Unit, onUnlink: () -> Unit) {
    TvRowCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(ZenithDimens.paddingM)) {
            Text(
                device.name + if (device.isCurrent) " (это устройство)" else "",
                color = ZenithOnSurface, fontWeight = FontWeight.Bold
            )
            Text(typeLabel(device.type) + " · " + presence(device), color = ZenithOnSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Text(
                if (device.lastSyncAt > 0) "Синхронизировалось: ${formatTime(device.lastSyncAt)}" else "Ещё не синхронизировалось",
                color = ZenithOnSurfaceVariant, style = MaterialTheme.typography.bodySmall
            )
            device.ackAt?.let { at ->
                val applied = "избранное ${device.ackApplied["favorite"] ?: 0}, история ${device.ackApplied["history"] ?: 0}"
                val ok = device.ackMatchesServer == true
                Text(
                    (if (ok) "✓ Подтвердило получение: " else "⚠ Получило, но данные ещё расходятся: ") + "$applied (${formatTime(at)})",
                    color = if (ok) ZenithSuccess else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Row {
                TextButton(modifier = Modifier.tvFocus(), onClick = onRename) { Text("Переименовать") }
                TextButton(modifier = Modifier.tvFocus(), onClick = onUnlink) { Text(if (device.isCurrent) "Отвязать это устройство" else "Отвязать") }
            }
        }
    }
}

@Composable
private fun SyncReportCard(r: SyncReport) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(ZenithDimens.paddingM)) {
            Text(
                "Отчёт: ${formatTime(r.finishedAt)} · ${triggerLabel(r.trigger)}",
                color = ZenithOnSurface, fontWeight = FontWeight.Bold
            )
            if (!r.ok) {
                Text("Не удалось: ${r.error ?: "ошибка"}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                return@Column
            }
            Text(categoryLine("Избранное", r.favorites), color = ZenithOnSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Text(categoryLine("История", r.history), color = ZenithOnSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Text(
                "Сервер принял: новых ${r.serverAccepted}, обновил ${r.serverUpdated}, без изменений ${r.serverIgnored}" +
                    if (r.serverRejected > 0) ", отклонил ${r.serverRejected}" else "",
                color = ZenithOnSurfaceVariant, style = MaterialTheme.typography.bodySmall
            )
            when (r.checksumMatches) {
                true -> Text("✓ Данные на этом устройстве совпадают с серверными", color = ZenithSuccess, style = MaterialTheme.typography.bodySmall)
                false -> Text(
                    "⚠ Данные расходятся с серверными: другое устройство могло ещё не отправить изменения — повторите синхронизацию",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall
                )
                null -> Text("Подтверждение от сервера не получено", color = ZenithOnSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            r.notes.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

private fun categoryLine(title: String, c: CategoryReport): String {
    val sent = c.sent + c.deletedSent
    val sentPart = if (c.deletedSent > 0) "отправлено $sent (удалений ${c.deletedSent})" else "отправлено $sent"
    val received = "получено ${c.received}" +
        if (c.received > 0) " (новых ${c.added}, обновлено ${c.updated}, удалено ${c.deleted}, пропущено ${c.skipped})" else ""
    return "$title: $sentPart; $received" + if (c.errors > 0) "; ошибок ${c.errors}" else ""
}

private fun triggerLabel(trigger: String) = when (trigger) {
    "auto" -> "автоматически"
    "pairing" -> "после связывания"
    else -> "вручную"
}

private fun typeLabel(type: String) = when (type) {
    "tv" -> "ТВ"
    "phone" -> "Телефон"
    "tablet" -> "Планшет"
    else -> "Устройство"
}

/** «В сети» — если сервер видел устройство за последние 5 минут (оно обращается к серверу только при синхронизации). */
private fun presence(d: DeviceInfo): String {
    if (d.lastSeenAt <= 0) return "не было на связи"
    return if (System.currentTimeMillis() - d.lastSeenAt < 5 * 60_000) "на связи" else "было на связи ${formatTime(d.lastSeenAt)}"
}

private fun formatTime(ms: Long): String =
    SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(ms))
