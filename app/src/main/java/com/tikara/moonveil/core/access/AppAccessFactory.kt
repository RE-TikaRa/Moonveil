package com.tikara.moonveil.core.access

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.tikara.moonveil.core.profile.moonveilDataStore

class AppAccessFactory(private val context: Context) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(AppAccessViewModel::class.java))
        return AppAccessViewModel(AppAccessStore(context.moonveilDataStore)) as T
    }
}
