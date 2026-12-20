package com.tikara.moonveil.core.clash

interface MihomoController {
    suspend fun currentConfiguration(): String

    suspend fun selectProxy(group: String, proxy: String)

    suspend fun closeConnection(id: String)
}
