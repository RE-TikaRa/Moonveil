package com.tikara.moonveil.core.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.tikara.moonveil.core.profile.moonveilDataStore

class AppSettingsFactory(
    private val context: Context,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(AppSettingsViewModel::class.java))
        return AppSettingsViewModel(AppSettingsStore(context.moonveilDataStore)) as T
    }
}
