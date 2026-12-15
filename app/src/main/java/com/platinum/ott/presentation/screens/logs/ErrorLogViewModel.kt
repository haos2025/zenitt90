package com.platinum.ott.presentation.screens.logs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.platinum.ott.core.AppLog
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Состояние экрана «Журнал ошибок» (общее для ТВ и телефона). */
data class ErrorLogState(
    val entries: List<AppLog.Entry> = emptyList(),
    val onlyProblems: Boolean = true,
    val loading: Boolean = true,
    /** Короткое сообщение о результате последнего действия («Скопировано», «Файл: …»). */
    val notice: String? = null
) {
    val visible: List<AppLog.Entry> get() = if (onlyProblems) entries.filter { it.level != AppLog.Level.INFO } else entries
    val errors: Int get() = entries.count { it.level == AppLog.Level.ERROR }
    val warnings: Int get() = entries.count { it.level == AppLog.Level.WARN }
}

@HiltViewModel
class ErrorLogViewModel @Inject constructor(
    @ApplicationContext private val context: Context
) : ViewModel() {
    private val _state = MutableStateFlow(ErrorLogState())
    val state: StateFlow<ErrorLogState> = _state

    init { reload() }

    fun reload() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true)
            val list = withContext(Dispatchers.IO) { AppLog.read() }
            _state.value = _state.value.copy(entries = list, loading = false)
        }
    }

    fun toggleFilter() { _state.value = _state.value.copy(onlyProblems = !_state.value.onlyProblems, notice = null) }

    fun clear() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { AppLog.clear() }
            _state.value = _state.value.copy(entries = emptyList(), notice = "Журнал очищен")
        }
    }

    /** В буфер обмена — последние 80 записей из показанных (для вставки в чат/сообщение). */
    fun copy() {
        val text = AppLog.asText(_state.value.visible.take(80))
        val ok = runCatching {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("Zenith log", text))
        }.isSuccess
        _state.value = _state.value.copy(notice = if (ok) "Скопировано в буфер обмена (последние 80 записей)" else "Не удалось скопировать")
    }

    /** В файл zenith_log.txt в общую папку «Документы/Zenith» (запасной путь — папка приложения). */
    fun export() {
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { AppLog.export(context) }
            _state.value = _state.value.copy(
                notice = when {
                    r == null -> "Не удалось сохранить файл"
                    r.publicFolder -> "Сохранено: ${r.shown} (во внутренней памяти, папка «Документы»)"
                    else -> "В «Документы» записать не удалось. Сохранено: ${r.shown} (видно по USB с компьютера)"
                }
            )
        }
    }
}
