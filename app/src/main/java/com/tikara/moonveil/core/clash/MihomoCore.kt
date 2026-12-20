package com.tikara.moonveil.core.clash

import com.tikara.moonveil.core.model.CoreState
import kotlinx.coroutines.flow.StateFlow

interface MihomoCore {
    val state: StateFlow<CoreState>

    suspend fun start(profilePath: String, tunFileDescriptor: Int?)

    suspend fun stop()

    suspend fun reload()
}
