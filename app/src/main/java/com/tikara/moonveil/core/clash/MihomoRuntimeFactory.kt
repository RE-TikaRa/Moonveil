package com.tikara.moonveil.core.clash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import android.content.Context
import com.tikara.moonveil.core.profile.moonveilDataStore
import com.tikara.moonveil.core.runtime.CoreSessionStore

class MihomoRuntimeFactory(
    private val context: Context,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(MihomoRuntimeViewModel::class.java))
        return MihomoRuntimeViewModel(
            java.io.File(context.applicationInfo.nativeLibraryDir), CoreSessionStore(context.moonveilDataStore),
        ) as T
    }
}
