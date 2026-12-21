package com.tikara.moonveil.core.clash

import com.tikara.moonveil.core.model.ConnectionInfo
import com.tikara.moonveil.core.model.LogEntry
import com.tikara.moonveil.core.model.ProxyGroup
import com.tikara.moonveil.core.model.RuleInfo

interface MihomoController {
    suspend fun currentConfiguration(): String

    suspend fun patchConfiguration(payload: String)

    suspend fun setMode(mode: String)

    suspend fun proxyGroups(): List<ProxyGroup>

    suspend fun rules(): List<RuleInfo>

    suspend fun connections(): List<ConnectionInfo>

    suspend fun logs(): List<LogEntry>

    suspend fun selectProxy(group: String, proxy: String)

    suspend fun closeConnection(id: String)
}
