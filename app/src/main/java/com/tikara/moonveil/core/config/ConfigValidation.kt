package com.tikara.moonveil.core.config

import java.net.InetAddress
import java.util.UUID

data class ConfigIssue(
    val path: String,
    val message: String,
    val severity: Severity = Severity.Error,
    val capability: String? = null,
)

enum class Severity { Error, Warning }

internal class ConfigValidationException(val issues: List<ConfigIssue>) :
    IllegalArgumentException(issues.joinToString("\n") { "${it.path} · ${it.message}" })

data class ConfigValidationResult(val issues: List<ConfigIssue>) {
    val isValid: Boolean get() = issues.none { it.severity == Severity.Error }

    fun requireValid() {
        if (!isValid) throw ConfigValidationException(issues)
    }
}

internal fun ConfigDocument.validFilePath(name: String): Boolean {
    val parts = name.split('/')
    return parts.none { it.isBlank() || it == "." || it == ".." } && '\\' !in name && '\u0000' !in name &&
        parts.first() !in setOf("config.${targetCore.configExtension}", "cache.db")
}

object ConfigValidator {
    fun validate(document: ConfigDocument) = ConfigValidationResult(GraphValidation(document).inspect())

    fun validCidr(value: String): Boolean {
        val address = value.substringBefore('/')
        val length = value.substringAfter('/', "").toIntOrNull() ?: return false
        if (':' in address) {
            return length in 0..128 && address.all { it in "0123456789abcdefABCDEF:." } &&
                runCatching { InetAddress.getByName(address).address.size == 16 }.getOrDefault(false)
        }
        val parts = address.split('.')
        return length in 0..32 && parts.size == 4 && parts.all {
            it.toIntOrNull() in 0..255 && it == it.toIntOrNull().toString()
        }
    }
}

private class GraphValidation(private val document: ConfigDocument) {
    private val issues = mutableListOf<ConfigIssue>()
    private val ids = mutableSetOf<String>()
    private val outbounds = document.outbounds.associateBy { it.id }
    private val nodes = document.nodes.associateBy { it.id }
    private val inbounds = document.inbounds.associateBy { it.id }
    private val users = document.users.associateBy { it.id }
    private val servers = document.dns.servers.associateBy { it.id }
    private val providers = document.providers.associateBy { it.id }

    private fun issue(path: String, reason: String) { issues += ConfigIssue(path, reason) }

    private fun id(path: String, value: String) {
        if (runCatching { UUID.fromString(value).toString() }.getOrNull() != value.lowercase()) {
            issue(path, "需要有效的 UUID")
        }
        if (!ids.add(value)) issue(path, "重复标识 $value")
    }

    private fun reference(path: String, value: String, index: Map<String, *>) {
        if (value !in index) issue(path, "引用不存在 · $value")
    }

    private fun names(path: String, values: List<String>) {
        val unique = mutableSetOf<String>()
        values.forEachIndexed { i, name ->
            if (name.isBlank() || !unique.add(name)) issue("$path[$i].name", "名称不能为空或重复")
        }
    }

    fun inspect(): List<ConfigIssue> {
        if (document.platformPolicy.tunStack !in setOf("system", "gvisor", "mixed", "mips")) {
            issue("platformPolicy.tunStack", "未知 TUN 协议栈")
        }
        id("id", document.id)
        if (document.name.isBlank()) issue("name", "请填写配置名称")
        if (document.files.isNotEmpty() && document.nativeSnapshotId == null && document.source == null) {
            issue("files", "关联文件需要原生配置或订阅")
        }
        for ((name, snapshot) in document.files) {
            id("files.$name", snapshot)
            if (!document.validFilePath(name) || document.files.keys.any { it.startsWith("$name/") }) {
                issue("files.$name", "请输入有效的相对路径，文件名不能与目录或核心配置重名")
            }
        }
        val policy = document.platformPolicy
        if (policy.allowedApplications.isNotEmpty() && policy.disallowedApplications.isNotEmpty()) {
            issue("platformPolicy", "允许列表和排除列表只能启用一项")
        }
        if (!policy.ipv4Enabled && !policy.ipv6Enabled) issue("platformPolicy", "至少启用一个 IP 版本")
        names("outbounds", document.outbounds.map { it.name })
        names("inbounds", document.inbounds.map { it.name })
        names("users", document.users.map { it.name })
        names("dns.servers", document.dns.servers.map { it.name })
        names("providers", document.providers.map { it.name })
        document.users.forEachIndexed { i, user -> id("users[$i].id", user.id) }
        document.inbounds.forEachIndexed { i, inbound ->
            val path = "inbounds[$i]"
            id("$path.id", inbound.id)
            if (inbound.type != InboundType.Tun && inbound.port !in 1..65535) issue("$path.port", "端口范围为 1–65535")
            inbound.userIds.forEachIndexed { j, user ->
                reference("$path.userIds[$j]", user, users)
                if (users[user]?.credential.isNullOrEmpty()) issue("$path.userIds[$j]", "入站账户需要密码")
            }
        }
        if (document.inbounds.count { it.type == InboundType.Tun } > 1) issue("inbounds", "只能建立一个 Android VPN 接口")
        document.nodes.forEachIndexed { i, node ->
            val path = "nodes[$i]"
            id("$path.id", node.id)
            if (node.name.isBlank()) issue("$path.name", "请填写节点名称")
            if (node.server.isBlank() || node.server.any { it.isWhitespace() || it == '/' }) issue("$path.server", "请填写主机名或 IP")
            if (node.port !in 1..65535) issue("$path.port", "端口范围为 1–65535")
            if (node.protocol in setOf(NodeProtocol.Http, NodeProtocol.Socks)) {
                if (node.credential.isNullOrEmpty() != node.username.isNullOrEmpty()) issue("$path.username", "用户名和密码需要一起填写")
            } else if (node.credential.isNullOrBlank()) issue("$path.credential", "缺少节点凭据")
            val tls = node.tls
            if (tls?.realityShortId != null && tls.realityPublicKey.isNullOrBlank()) issue("$path.tls", "Reality 需要公钥")
            if (tls?.realityPublicKey != null && (!tls.enabled || tls.serverName.isNullOrBlank() || tls.allowInsecure)) {
                issue("$path.tls", "Reality 需要 TLS 和服务器名称，并启用证书校验")
            }
        }
        document.outbounds.forEachIndexed { i, outbound ->
            val path = "outbounds[$i]"
            id("$path.id", outbound.id)
            if (outbound is OutboundDefinition.Proxy) reference("$path.nodeId", outbound.nodeId, nodes)
            if (outbound is OutboundDefinition.Group) {
                if (outbound.memberOutboundIds.isEmpty() && outbound.providerIds.isEmpty()) issue(path, "代理组缺少成员")
                outbound.providerIds.forEach { provider ->
                    if (providers[provider]?.type != "proxy") issue("$path.providerIds", "请引用代理 Provider")
                }
            }
            if (outbound.chainMembers()?.size == 0) issue(path, "代理链缺少节点")
            outbound.members().forEachIndexed { j, member ->
                reference("$path.memberOutboundIds[$j]", member, outbounds)
            }
        }
        val remaining = outbounds.keys.toMutableSet()
        while (remaining.isNotEmpty()) {
            val resolved = remaining.filter { id -> outbounds.getValue(id).members().none { it in remaining } }
            if (resolved.isEmpty()) {
                issue("outbounds", "循环引用 · " + remaining.joinToString { outbounds.getValue(it).name })
                break
            }
            remaining.removeAll(resolved.toSet())
        }
        rules(document.routeRules, "routeRules")
        document.dns.servers.forEachIndexed { i, server ->
            id("dns.servers[$i].id", server.id)
            if (server.address.isBlank()) issue("dns.servers[$i].address", "请填写 DNS 服务器地址")
            server.outboundId?.let {
                reference("dns.servers[$i].outboundId", it, outbounds)
                if (outbounds[it] is OutboundDefinition.Dns) issue("dns.servers[$i]", "DNS 服务器不能经 DNS 出站解析自身")
            }
        }
        document.dns.rules.forEachIndexed { i, rule ->
            id("dns.rules[$i].id", rule.id)
            reference("dns.rules[$i].serverId", rule.serverId, servers)
            condition(rule.condition, "dns.rules[$i].condition")
        }
        if (document.dns.fakeIpEnabled && !ConfigValidator.validCidr(document.dns.fakeIpRange)) {
            issue("dns.fakeIpRange", "Fake-IP 地址段无效")
        }
        document.providers.forEachIndexed { i, provider ->
            id("providers[$i].id", provider.id)
            if (provider.type !in setOf("rule", "proxy")) issue("providers[$i].type", "需要 rule 或 proxy")
            if (provider.format.isBlank() || !provider.format.all { it.isLetterOrDigit() }) {
                issue("providers[$i].format", "请填写资源格式，例如 yaml 或 srs")
            }
        }
        val geoFiles = mutableSetOf<String>()
        document.geoResources.forEachIndexed { i, geo ->
            id("geoResources[$i].id", geo.id)
            val file = geo.fileName
            if (file == null) issue("geoResources[$i].type", "未知 Geo 数据类型")
            else if (!geoFiles.add(file)) issue("geoResources[$i]", "重复的 Geo 数据 · $file")
        }
        if ("geoip.dat" in geoFiles && "country.mmdb" in geoFiles) {
            issue("geoResources", "GeoIP 只能使用 DAT 和 MMDB 中的一种")
        }
        document.merges.forEachIndexed { i, merge -> id("merges[$i].id", merge.id) }
        document.scripts.forEachIndexed { i, script -> id("scripts[$i].id", script.id) }
        return issues
    }

    private fun rules(items: List<RouteRule>, path: String) {
        items.forEachIndexed { index, rule ->
            val at = "$path[$index]"
            id("$at.id", rule.id)
            if (rule.condition == RouteCondition.Always && index != items.lastIndex) {
                issue("$at.condition", "后续规则无法命中，请将默认规则移到末尾")
            }
            condition(rule.condition, "$at.condition")
            when (val action = rule.action) {
                is RouteAction.Outbound -> reference("$at.action.outboundId", action.outboundId, outbounds)
                is RouteAction.Dns -> reference("$at.action.dnsId", action.dnsId, servers)
                else -> Unit
            }
            rules(rule.children, "$at.children")
        }
    }

    private fun condition(value: RouteCondition, path: String) {
        when (value) {
            is RouteCondition.Inbound -> reference(path, value.inboundId, inbounds)
            is RouteCondition.User -> reference(path, value.userId, users)
            is RouteCondition.RuleSet -> if (providers[value.providerId]?.type != "rule") issue(path, "请选择规则 Provider")
            is RouteCondition.Port -> if (value.start !in 1..65535 || value.end !in value.start..65535) issue(path, "端口范围无效")
            is RouteCondition.IpCidr -> if (!ConfigValidator.validCidr(value.value)) issue(path, "IP 地址段无效")
            is RouteCondition.Network -> if (value.value !in setOf("tcp", "udp")) issue(path, "需要 tcp 或 udp")
            is RouteCondition.All, is RouteCondition.Any -> {
                val children = if (value is RouteCondition.All) value.children else (value as RouteCondition.Any).children
                if (children.isEmpty()) issue(path, "逻辑条件不能为空")
                children.forEachIndexed { i, child -> condition(child, "$path.children[$i]") }
            }
            else -> Unit
        }
    }
}

internal fun OutboundDefinition.members(): List<String> = when (this) {
    is OutboundDefinition.Chain -> memberOutboundIds
    is OutboundDefinition.Group -> memberOutboundIds
    else -> emptyList()
}

internal fun OutboundDefinition.chainMembers(): List<String>? = when (this) {
    is OutboundDefinition.Chain -> memberOutboundIds
    is OutboundDefinition.Group -> memberOutboundIds.takeIf { type == GroupType.Relay }
    else -> null
}

fun List<RouteRule>.insertBeforeDefault(rule: RouteRule): List<RouteRule> {
    val index = indexOfFirst { it.condition == RouteCondition.Always }
    return toMutableList().apply { add(if (index < 0) size else index, rule) }
}
