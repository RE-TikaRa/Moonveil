package com.tikara.moonveil.core.generator

import com.tikara.moonveil.core.config.GroupType
import com.tikara.moonveil.core.config.InboundType
import com.tikara.moonveil.core.config.NodeProtocol
import com.tikara.moonveil.core.config.RouteCondition
import com.tikara.moonveil.core.model.CoreType
import org.json.JSONArray
import org.json.JSONObject

class MihomoConfigGenerator : TargetGenerator(CoreType.Mihomo) {
    internal override fun encode(graph: CompiledGraph): JSONObject {
        val config = JSONObject()
            .put("mode", "rule")
            .put("geodata-mode", graph.document.geoResources.any { it.fileName == "geoip.dat" } ||
                graph.extensions["geodata-mode"] == "true")
            .put("log-level", graph.extensions["log-level"] ?: "info")
            .put("listeners", JSONArray(graph.listeners.map { listener ->
                JSONObject().put("name", listener.name).put("type", listener.type.name.lowercase())
                    .put("listen", listener.listenHost).put("port", listener.port)
                    .put("udp", listener.type != InboundType.Http)
                    .put("users", JSONArray(listener.userIds.map { id ->
                        val user = graph.users.getValue(id)
                        JSONObject().put("username", user.name).put("password", user.credential)
                    }))
            }))
            .put("proxies", JSONArray(graph.hops.map(::encodeHop)))
            .put("proxy-groups", JSONArray(graph.groups.map { group ->
                val type = when (group.type) {
                    GroupType.Selector -> "select"
                    GroupType.UrlTest -> "url-test"
                    GroupType.Fallback -> "fallback"
                    GroupType.LoadBalance -> "load-balance"
                    GroupType.Relay -> error("代理链已展开")
                }
                JSONObject().put("name", graph.tag(group.id)).put("type", type)
                    .put("proxies", JSONArray(group.memberOutboundIds.map(graph::tag)))
                    .put("use", JSONArray(group.providerIds.map { graph.providers.getValue(it).name }))
                    .apply {
                        if (group.type != GroupType.Selector) put("url", group.testUrl ?: PROBE_URL).put("interval", 300)
                    }
            }))
            .put("rules", JSONArray(graph.routes.map { "${condition(it.condition, graph)},${graph.target(it.action)}" }))
        graph.extensions["sniffer"]?.let { config.put("sniffer", JSONObject().put("enable", it.toBooleanStrict())) }
        for (provider in graph.document.providers) {
            val file = graph.context.resourceFiles[provider.id]
            val options = if (file == null) {
                JSONObject().put("type", "http").put("url", provider.url)
                    .put("path", "providers/${provider.id}.${provider.format}")
                    .put("interval", provider.updateIntervalMinutes * 60)
                    .put("header", JSONObject(provider.headers.mapValues { listOf(it.value) }))
            } else {
                JSONObject().put("type", "file").put("path", file.relativeTo(graph.context.artifactDirectory).invariantSeparatorsPath)
            }
            if (provider.type == "rule") {
                val format = if (provider.format == "yml") "yaml" else provider.format
                options.put("behavior", provider.behavior).put("format", format)
            }
            config.objectAt("${provider.type}-providers").put(provider.name, options)
        }
        val dns = graph.document.dns
        if (dns.hosts.isNotEmpty()) config.put("hosts", JSONObject(dns.hosts))
        if (dns.servers.isNotEmpty()) {
            val addresses = dns.servers.associate { server ->
                server.id to (server.address + (server.outboundId?.let { "#${graph.tag(it)}" } ?: ""))
            }
            val policy = JSONObject()
            for (rule in dns.rules) {
                val pattern = when (val term = rule.condition) {
                    is RouteCondition.Domain -> term.value
                    is RouteCondition.DomainSuffix -> "+.${term.value}"
                    else -> error("无效 DNS 条件")
                }
                policy.put(pattern, addresses.getValue(rule.serverId))
            }
            config.put("dns", JSONObject().put("enable", true)
                .put("enhanced-mode", if (dns.fakeIpEnabled) "fake-ip" else "redir-host")
                .put("fake-ip-range", dns.fakeIpRange)
                .put("nameserver", JSONArray(addresses.values))
                .put("fallback", JSONArray(dns.fallback))
                .put("nameserver-policy", policy))
        }
        return prepareMihomo(config, graph.context)
    }

    private fun encodeHop(hop: ProxyHop): JSONObject {
        val node = hop.node
        val type = when (node.protocol) {
            NodeProtocol.Socks -> "socks5"
            NodeProtocol.Shadowsocks -> "ss"
            else -> node.protocol.name.lowercase()
        }
        val proxy = JSONObject().put("name", hop.tag).put("type", type)
            .put("server", node.server).put("port", node.port).put("dialer-proxy", hop.dialer)
        if (node.protocol == NodeProtocol.WireGuard) {
            val options = requireNotNull(node.wireGuard)
            val peer = JSONObject().put("server", node.server).put("port", node.port)
                .put("public-key", options.publicKey).put("pre-shared-key", options.preSharedKey)
                .put("allowed-ips", JSONArray(options.allowedIps)).put("reserved", JSONArray(options.reserved))
            proxy.put("ip", options.addresses.firstOrNull { ':' !in it })
                .put("ipv6", options.addresses.firstOrNull { ':' in it })
                .put("private-key", node.credential).put("mtu", options.mtu)
                .put("persistent-keepalive", options.keepAlive).put("udp", true)
                .put("peers", JSONArray().put(peer))
        } else if (node.protocol == NodeProtocol.Vmess || node.protocol == NodeProtocol.Vless) {
            proxy.put("uuid", node.credential).put("flow", node.flow)
            if (node.protocol == NodeProtocol.Vmess) proxy.put("alterId", 0).put("cipher", node.cipher ?: "auto")
        } else {
            proxy.put("username", node.username).put("password", node.credential).put("cipher", node.cipher)
        }
        node.extensions.mihomo["udp"]?.let { proxy.put("udp", it.toBooleanStrict()) }
        node.tls?.takeIf { it.enabled }?.let { tls ->
            val key = if (node.protocol in setOf(NodeProtocol.Vless, NodeProtocol.Vmess)) "servername" else "sni"
            proxy.put("tls", true).put(key, tls.serverName).put("skip-cert-verify", tls.allowInsecure)
                .put("client-fingerprint", tls.fingerprint)
            tls.echConfig?.let { proxy.put("ech-opts", JSONObject().put("enable", true).put("config", it)) }
            if (tls.realityPublicKey != null) {
                proxy.put("client-fingerprint", tls.fingerprint ?: "chrome")
                    .put("reality-opts", JSONObject().put("public-key", tls.realityPublicKey)
                        .put("short-id", tls.realityShortId.orEmpty()))
            }
        }
        val transport = node.transport
        when (transport.type.lowercase()) {
            "ws", "websocket" -> proxy.put("network", "ws").put("ws-opts", JSONObject()
                .put("path", transport.path ?: "/").put("headers", JSONObject().put("Host", transport.host)))
            "grpc" -> proxy.put("network", "grpc").put("grpc-opts",
                JSONObject().put("grpc-service-name", transport.serviceName.orEmpty()))
        }
        return proxy
    }

    private fun condition(term: RouteCondition, graph: CompiledGraph): String = when (term) {
        RouteCondition.Always -> "MATCH"
        is RouteCondition.All -> term.children.joinToString(",", "AND,(", ")") { "(${condition(it, graph)})" }
        is RouteCondition.Any -> term.children.joinToString(",", "OR,(", ")") { "(${condition(it, graph)})" }
        is RouteCondition.Domain -> "DOMAIN,${term.value}"
        is RouteCondition.DomainSuffix -> "DOMAIN-SUFFIX,${term.value}"
        is RouteCondition.DomainKeyword -> "DOMAIN-KEYWORD,${term.value}"
        is RouteCondition.DomainRegex -> "DOMAIN-REGEX,${term.value}"
        is RouteCondition.GeoIp -> "GEOIP,${term.value}"
        is RouteCondition.GeoSite -> "GEOSITE,${term.value}"
        is RouteCondition.IpCidr -> "IP-CIDR,${term.value}"
        is RouteCondition.Network -> "NETWORK,${term.value.uppercase()}"
        is RouteCondition.Port -> "DST-PORT,${term.range()}"
        is RouteCondition.Package -> "PROCESS-NAME,${term.packageName}"
        is RouteCondition.Inbound -> "IN-NAME,${graph.inbounds.getValue(term.inboundId).name}"
        is RouteCondition.User -> "IN-USER,${graph.users.getValue(term.userId).name}"
        is RouteCondition.RuleSet -> "RULE-SET,${graph.providers.getValue(term.providerId).name}"
        else -> error("不支持的 Mihomo 规则 · $term")
    }
}

internal fun prepareMihomo(config: JSONObject, context: GenerationContext): JSONObject {
    config.remove("external-controller-tls")
    config.remove("external-controller-unix")
    config.remove("tun")
    return config.put("external-controller", context.controllerAddress).put("secret", context.controllerSecret)
}
