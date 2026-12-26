package com.tikara.moonveil.core.diagnostics

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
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

    fun refresh() {
        viewModelScope.launch {
            runCatching { repository.collect() }
                .onSuccess { _report.value = it; _error.value = null }
                .onFailure { _error.value = it.message ?: "生成诊断信息失败" }
        }
    }

    fun export(uri: Uri) {
        viewModelScope.launch {
            runCatching { repository.export(uri, requireNotNull(_report.value)) }
                .onFailure { _error.value = it.message ?: "导出诊断信息失败" }
        }
    }
}

class DiagnosticsViewModelFactory(
    private val context: Context,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(DiagnosticsViewModel::class.java))
        return DiagnosticsViewModel(DiagnosticsRepository(context)) as T
    }
}
