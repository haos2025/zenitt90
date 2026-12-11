package com.platinum.ott.presentation.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Что видит публичный прокси. Один текст на ТВ и телефон. */
const val PROXY_RISK_TEXT =
    "Публичный прокси — чужой компьютер в интернете. Он видит адреса всех сайтов и серверов, к которым вы " +
        "обращаетесь через него, а в обычном http:// (типичный IPTV) читает весь поток целиком и может его подменить. " +
        "Логины и пароли Xtream через публичный прокси не отправляются. Прокси включается только для каналов, " +
        "закрытых по региону. Если у вас есть свой сервер, лучше указать его как «Свой прокси»."

/** Предупреждение перед первым включением публичных прокси. */
@Composable
fun ProxyRiskDialog(onAccept: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Публичные прокси") },
        text = { Text(PROXY_RISK_TEXT) },
        confirmButton = { TextButton(onClick = onAccept) { Text("Понимаю, включить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/**
 * Ввод собственного прокси. [onSave] возвращает текст ошибки разбора или null, если сохранено;
 * [hasOwn] показывает кнопку «Убрать».
 */
@Composable
fun OwnProxyDialog(
    initial: String,
    hasOwn: Boolean,
    onSave: (String) -> String?,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Свой прокси") },
        text = {
            Column {
                Text("Адрес вашего сервера: адрес:порт, http://логин:пароль@адрес:порт или socks5://адрес:порт. Через него идут и обычный http, и потоки с логином.")
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; error = null },
                    singleLine = true,
                    isError = error != null,
                    supportingText = { error?.let { Text(it) } },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val err = onSave(text)
                if (err == null) onDismiss() else error = err
            }) { Text("Сохранить") }
        },
        dismissButton = {
            Column {
                if (hasOwn) TextButton(onClick = { onClear(); onDismiss() }) { Text("Убрать") }
                TextButton(onClick = onDismiss) { Text("Отмена") }
            }
        },
    )
}
