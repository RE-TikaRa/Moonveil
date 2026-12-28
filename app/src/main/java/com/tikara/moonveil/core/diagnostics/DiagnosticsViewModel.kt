package com.tikara.moonveil.core.diagnostics

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class DiagnosticsViewModel(
    private val repository: DiagnosticsRepository,
) : ViewModel() {
    private val _report = MutableStateFlow<String?>(null)
    val report: StateFlow<String?> = _report
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error
    val busy = MutableStateFlow(false)

    fun refresh() {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            runCatching { repository.collect() }
                .onSuccess { _report.value = it; _error.value = null }
                .onFailure { _error.value = it.message ?: "生成诊断信息失败" }
            busy.value = false
        }
    }

    fun export(uri: Uri) {
        viewModelScope.launch {
            runCatching { repository.export(uri, requireNotNull(_report.value)) }
                .onFailure { _error.value = it.message ?: "导出诊断信息失败" }
        }
    }
}
