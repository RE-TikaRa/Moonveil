package com.tikara.moonveil.core.model

data class ProxyGroup(
    val name: String,
    val type: String,
    val now: String?,
    val proxies: List<String>,
)

data class RuleInfo(
    val type: String,
    val payload: String,
    val policy: String,
    val hitCount: Long,
)

data class ConnectionInfo(
    val id: String,
    val source: String,
    val destination: String,
    val chains: List<String>,
    val rule: String,
    val upload: Long,
    val download: Long,
)

data class LogEntry(
    val level: String,
    val message: String,
)

data class ProviderInfo(
    val name: String,
    val type: String,
    val vehicleType: String,
    val updatedAt: String?,
)
