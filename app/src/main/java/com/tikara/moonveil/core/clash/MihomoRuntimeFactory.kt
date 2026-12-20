package com.tikara.moonveil.core.clash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider

class MihomoRuntimeFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(MihomoRuntimeViewModel::class.java))
        return MihomoRuntimeViewModel(
            MihomoControllerClient(
                baseUrl = "http://127.0.0.1:9090",
                secret = "",
            ),
        ) as T
    }
}
