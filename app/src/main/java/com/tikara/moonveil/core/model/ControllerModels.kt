package com.tikara.moonveil.core.model

data class GroupHealthCheck(
    val url: String?,
    val expectedStatus: String?,
    val timeoutMillis: Int,
    val providers: Map<String, Int>,
)

data class ProxyGroup(
    val name: String,
    val type: String,
    val now: String?,
    val proxies: List<String>,
    val delays: Map<String, Long> = emptyMap(),
    val testable: List<String> = emptyList(),
    val groupTargets: List<String> = testable,
    val hidden: Boolean = false,
    val providers: Map<String, String> = emptyMap(),
    val titles: Map<String, String> = emptyMap(),
    val subtitles: Map<String, String> = emptyMap(),
    val testUrl: String? = null,
    val expectedStatus: String? = null,
)

data class RuleInfo(
    val type: String,
    val payload: String,
    val policy: String,
    val hitCount: Long? = null,
)

data class ConnectionInfo(
    val id: String,
    val source: String,
    val destination: String,
    val chains: List<String>,
    val rule: String,
    val upload: Long,
    val download: Long,
    val host: String = "",
    val destinationIp: String = "",
    val destinationPort: Int = 0,
    val packageName: String = "",
    val processName: String = "",
    val processPath: String = "",
    val inboundUser: String = "",
    val destinationAsn: String = "",
    val rulePayload: String = "",
    val network: String = "",
    val startedAt: String = "",
)

data class LogEntry(
    val level: String,
    val message: String,
    val timestamp: Long = System.currentTimeMillis(),
)

data class CoreStatistics(
    val upload: Long = 0,
    val download: Long = 0,
    val memory: Long? = null,
    val uptimeSeconds: Long? = null,
    val inbounds: List<String> = emptyList(),
    val outbounds: List<String> = emptyList(),
)

data class ProviderInfo(
    val name: String,
    val type: String,
    val vehicleType: String,
    val updatedAt: java.time.Instant?,
) {
    val updatable get() = vehicleType != "Compatible"
}
