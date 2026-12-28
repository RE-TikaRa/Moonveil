package com.tikara.moonveil.core.config

import com.tikara.moonveil.core.model.CoreType
import java.util.UUID

const val CURRENT_CONFIG_SCHEMA = 3

data class ConfigDocument(
    val id: String = UUID.randomUUID().toString(),
    val schemaVersion: Int = CURRENT_CONFIG_SCHEMA,
    val name: String,
    val targetCore: CoreType,
    val revision: Long = 0,
    val platformPolicy: PlatformNetworkPolicy = PlatformNetworkPolicy(),
    val users: List<UserIdentity> = emptyList(),
    val inbounds: List<InboundDefinition> = emptyList(),
    val nodes: List<NodeDefinition> = emptyList(),
    val outbounds: List<OutboundDefinition> = emptyList(),
    val routeRules: List<RouteRule> = emptyList(),
    val dns: DnsDefinition = DnsDefinition(),
    val providers: List<ProviderResourceDefinition> = emptyList(),
    val geoResources: List<GeoResourceDefinition> = emptyList(),
    val merges: List<ConfigMerge> = emptyList(),
    val scripts: List<ScriptDefinition> = emptyList(),
    val acknowledgedCapabilities: Set<String> = emptySet(),
    val extensions: CoreExtensions = CoreExtensions(),
    val source: ConfigSource? = null,
    val nativeSnapshotId: String? = null,
    val files: Map<String, String> = emptyMap(),
) {
    internal val snapshots get() = listOfNotNull(nativeSnapshotId) + files.values
}

data class ConfigSource(
    val location: String,
    val intervalMinutes: Long = 0,
    val userAgent: String = "",
    val throughProxy: Boolean = false,
    val lastUpdatedAt: Long? = null,
    val identity: String? = null,
    val upload: Long? = null,
    val download: Long? = null,
    val total: Long? = null,
    val expiresAt: Long? = null,
    val useServerInterval: Boolean = true,
) {
    val remote get() = location.startsWith("https://") || location.startsWith("http://")
}

data class PlatformNetworkPolicy(
    val allowedApplications: Set<String> = emptySet(),
    val disallowedApplications: Set<String> = emptySet(),
    val localNetworkBypass: Boolean = false,
    val ipv4Enabled: Boolean = true,
    val ipv6Enabled: Boolean = true,
    val tunStack: String = "gvisor",
    val dnsHijacking: Boolean = true,
    val allowBypass: Boolean = false,
    val systemProxy: Boolean = false,
) {
    val tunAddresses get() = buildList {
        if (ipv4Enabled) add("198.18.0.1/30")
        if (ipv6Enabled) add("fd00:198:18::1/126")
    }

    val tunDns get() = buildList {
        if (ipv4Enabled) add("198.18.0.2")
        if (ipv6Enabled) add("fd00:198:18::2")
    }
}

data class UserIdentity(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val credential: String? = null,
    val packages: Set<String> = emptySet(),
)

enum class InboundType { Tun, Http, Socks, Mixed, Redirect, TProxy, External }

data class InboundDefinition(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: InboundType,
    val listenHost: String = "127.0.0.1",
    val port: Int = 0,
    val userIds: List<String> = emptyList(),
    val routeRulesEnabled: Boolean = true,
    val extensions: CoreExtensions = CoreExtensions(),
)

enum class NodeProtocol { Http, Socks, Shadowsocks, Vmess, Vless, Trojan, Hysteria2, AnyTls, WireGuard }

data class NodeDefinition(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val protocol: NodeProtocol,
    val server: String,
    val port: Int,
    val credential: String? = null,
    val tls: TlsOptions? = null,
    val transport: TransportOptions = TransportOptions(),
    val extensions: CoreExtensions = CoreExtensions(),
    val username: String? = null,
    val cipher: String? = null,
    val flow: String? = null,
    val wireGuard: WireGuardOptions? = null,
)

data class WireGuardOptions(
    val addresses: List<String>,
    val publicKey: String,
    val preSharedKey: String? = null,
    val allowedIps: List<String> = listOf("0.0.0.0/0", "::/0"),
    val mtu: Int = 1420,
    val keepAlive: Int = 0,
    val reserved: List<Int> = emptyList(),
)

data class TlsOptions(
    val enabled: Boolean = false,
    val serverName: String? = null,
    val allowInsecure: Boolean = false,
    val realityPublicKey: String? = null,
    val realityShortId: String? = null,
    val fingerprint: String? = null,
    val echConfig: String? = null,
)

data class TransportOptions(
    val type: String = "tcp",
    val path: String? = null,
    val host: String? = null,
    val serviceName: String? = null,
)

sealed interface OutboundDefinition {
    val id: String
    val name: String

    data class Direct(
        override val id: String = UUID.randomUUID().toString(),
        override val name: String = "Direct",
    ) : OutboundDefinition

    data class Block(
        override val id: String = UUID.randomUUID().toString(),
        override val name: String = "Block",
    ) : OutboundDefinition

    data class Dns(
        override val id: String = UUID.randomUUID().toString(),
        override val name: String = "DNS",
    ) : OutboundDefinition

    data class Proxy(
        override val id: String = UUID.randomUUID().toString(),
        override val name: String,
        val nodeId: String,
    ) : OutboundDefinition

    data class Chain(
        override val id: String = UUID.randomUUID().toString(),
        override val name: String,
        val memberOutboundIds: List<String>,
    ) : OutboundDefinition

    data class Group(
        override val id: String = UUID.randomUUID().toString(),
        override val name: String,
        val type: GroupType,
        val memberOutboundIds: List<String>,
        val testUrl: String? = null,
        val providerIds: List<String> = emptyList(),
    ) : OutboundDefinition
}

enum class GroupType { Selector, UrlTest, Fallback, LoadBalance, Relay }

sealed interface RouteCondition {
    data object Always : RouteCondition
    data class All(val children: List<RouteCondition>) : RouteCondition
    data class Any(val children: List<RouteCondition>) : RouteCondition
    data class Inbound(val inboundId: String) : RouteCondition
    data class User(val userId: String) : RouteCondition
    data class Package(val packageName: String) : RouteCondition
    data class ProcessPath(val path: String) : RouteCondition
    data class Domain(val value: String) : RouteCondition
    data class DomainSuffix(val value: String) : RouteCondition
    data class DomainKeyword(val value: String) : RouteCondition
    data class DomainRegex(val value: String) : RouteCondition
    data class Network(val value: String) : RouteCondition
    data class RuleSet(val providerId: String) : RouteCondition
    data class GeoIp(val value: String) : RouteCondition
    data class GeoSite(val value: String) : RouteCondition
    data class IpCidr(val value: String) : RouteCondition
    data class Port(val start: Int, val end: Int = start) : RouteCondition
    data class Protocol(val value: String) : RouteCondition
}

sealed interface RouteAction {
    data class Outbound(val outboundId: String) : RouteAction
    data object Direct : RouteAction
    data object Block : RouteAction
    data class Dns(val dnsId: String) : RouteAction
}

data class RouteRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val condition: RouteCondition = RouteCondition.Always,
    val action: RouteAction,
    val children: List<RouteRule> = emptyList(),
)

data class DnsDefinition(
    val servers: List<DnsServer> = emptyList(),
    val rules: List<DnsRule> = emptyList(),
    val fakeIpEnabled: Boolean = false,
    val fakeIpRange: String = "198.18.0.0/16",
    val hosts: Map<String, String> = emptyMap(),
    val fallback: List<String> = emptyList(),
)

data class DnsServer(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val address: String,
    val outboundId: String? = null,
)

data class DnsRule(
    val id: String = UUID.randomUUID().toString(),
    val condition: RouteCondition = RouteCondition.Always,
    val serverId: String,
)

data class ProviderResourceDefinition(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: String,
    val url: String,
    val updateIntervalMinutes: Long = 0,
    val headers: Map<String, String> = emptyMap(),
    val format: String = "yaml",
    val behavior: String = "classical",
)

data class GeoResourceDefinition(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: String,
    val url: String,
) {
    val fileName get() = when (type.lowercase()) {
        "geoip", "geoip.dat" -> "geoip.dat"
        "geosite", "geosite.dat" -> "geosite.dat"
        "mmdb", "country.mmdb" -> "country.mmdb"
        "asn", "asn.mmdb" -> "ASN.mmdb"
        else -> null
    }
}

data class ScriptDefinition(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val stage: ScriptStage,
    val source: String,
    val enabled: Boolean = true,
)

enum class ScriptStage { Global, Profile }

data class ConfigMerge(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val stage: MergeStage,
    val patchJson: String,
    val enabled: Boolean = true,
)

enum class MergeStage { Global, Profile }

data class CoreExtensions(
    val mihomo: Map<String, String> = emptyMap(),
    val xray: Map<String, String> = emptyMap(),
    val singBox: Map<String, String> = emptyMap(),
)
