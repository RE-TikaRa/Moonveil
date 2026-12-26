package com.tikara.moonveil.core.engine

import com.tikara.moonveil.core.model.CoreState
import com.tikara.moonveil.core.model.CoreType
import kotlinx.coroutines.flow.StateFlow

data class TunConfiguration(
    val descriptor: android.os.ParcelFileDescriptor,
    val stack: String,
    val gateway: String,
    val dns: String,
    val allowedApplications: Set<String> = emptySet(),
    val disallowedApplications: Set<String> = emptySet(),
)

interface CoreRuntime {
    val type: CoreType
    val supportsTun: Boolean
    val state: StateFlow<CoreState>

    suspend fun start(configurationPath: String, tun: TunConfiguration? = null)

    fun stop()

    suspend fun reload()
}
