package com.platinum.ott.presentation.screens.channels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.platinum.ott.data.repository.ParentalControl

private enum class ParentalMode { SET, ENTER, MANAGE, CHANGE }

/**
 * PIN на каналы 18+ (общий для ТВ и телефона): задать PIN, открыть доступ вводом PIN,
 * закрыть доступ, сменить или убрать PIN. [onChanged] — после любого изменения замка/PIN
 * (экран перезагружает список каналов).
 */
@Composable
fun ParentalDialog(parental: ParentalControl, onChanged: () -> Unit, onDismiss: () -> Unit) {
    var mode by remember {
        mutableStateOf(
            when {
                !parental.hasPin() -> ParentalMode.SET
                parental.isUnlocked() -> ParentalMode.MANAGE
                else -> ParentalMode.ENTER
            }
        )
    }
    var pin by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val digitsOnly = { s: String -> s.filter { it.isDigit() }.take(6) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when (mode) {
                    ParentalMode.SET -> "PIN для каналов 18+"
                    ParentalMode.ENTER -> "Каналы 18+: введите PIN"
                    ParentalMode.MANAGE -> "Каналы 18+: доступ открыт"
                    ParentalMode.CHANGE -> "Новый PIN"
                }
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (mode) {
                    ParentalMode.SET, ParentalMode.CHANGE -> {
                        Text("4–6 цифр. Без PIN взрослые категории просто скрыты; с PIN они закрыты и открываются только вводом PIN.", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(
                            value = pin, onValueChange = { pin = digitsOnly(it); error = null },
                            label = { Text("PIN") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                        )
                        OutlinedTextField(
                            value = pin2, onValueChange = { pin2 = digitsOnly(it); error = null },
                            label = { Text("Повторите PIN") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                        )
                    }
                    ParentalMode.ENTER -> {
                        OutlinedTextField(
                            value = pin, onValueChange = { pin = digitsOnly(it); error = null },
                            label = { Text("PIN") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                        )
                    }
                    ParentalMode.MANAGE -> {
                        Text("Доступ закроется сам через 30 минут или при выходе из приложения.", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { pin = ""; pin2 = ""; error = null; mode = ParentalMode.CHANGE }) { Text("Сменить PIN") }
                        TextButton(onClick = { parental.clearPin(); onChanged(); onDismiss() }) { Text("Убрать PIN") }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    when (mode) {
                        ParentalMode.SET, ParentalMode.CHANGE -> when {
                            pin.length < 4 -> error = "Нужно минимум 4 цифры"
                            pin != pin2 -> error = "PIN не совпадает"
                            else -> { parental.setPin(pin); onChanged(); onDismiss() }
                        }
                        ParentalMode.ENTER -> {
                            if (parental.unlock(pin)) { onChanged(); onDismiss() }
                            else {
                                val wait = parental.lockoutSecondsLeft()
                                error = if (wait > 0) "Слишком много попыток. Подождите $wait с" else "Неверный PIN"
                                pin = ""
                            }
                        }
                        ParentalMode.MANAGE -> { parental.lock(); onChanged(); onDismiss() }
                    }
                }
            ) {
                Text(
                    when (mode) {
                        ParentalMode.SET, ParentalMode.CHANGE -> "Сохранить"
                        ParentalMode.ENTER -> "Открыть"
                        ParentalMode.MANAGE -> "Закрыть доступ"
                    }
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}
