package com.tikara.moonveil.core.generator

import com.tikara.moonveil.core.config.GroupType
import com.tikara.moonveil.core.config.InboundType
import com.tikara.moonveil.core.config.NodeProtocol
import com.tikara.moonveil.core.config.OutboundDefinition
import com.tikara.moonveil.core.config.RouteAction
import com.tikara.moonveil.core.config.RouteCondition
import com.tikara.moonveil.core.config.objects
import com.tikara.moonveil.core.config.values
import com.tikara.moonveil.core.model.CoreType
import org.json.JSONArray
import org.json.JSONObject

class XrayConfigGenerator : TargetGenerator(CoreType.Xray) {
    internal override fun encode(graph: CompiledGraph): JSONObject {
        val config = JSONObject()
        val inbound = JSONArray()
        for (listener in graph.listeners) {
            val settings = JSONObject()
            if (listener.type != InboundType.Http) settings.put("udp", true)
            if (listener.userIds.isNotEmpty()) {
                if (listener.type != InboundType.Http) settings.put("auth", "password")
                settings.put("users", JSONArray(listener.userIds.map { id ->
                    val user = graph.users.getValue(id)
                    JSONObject().put("user", user.name).put("pass", user.credential)
                }))
            }
            inbound.put(JSONObject().put("tag", listener.name).put("protocol", listener.type.name.lowercase())
                .put("listen", listener.listenHost).put("port", listener.port).put("settings", settings)
                .put("sniffing", sniffing()))
        }
        config.put("inbounds", inbound)
        val outbound = JSONArray()
        val rules = JSONArray()
        val balancing = JSONArray()
        val routing = JSONObject()
            .put("domainStrategy", graph.extensions["domainStrategy"] ?: "AsIs")
            .put("rules", rules).put("balancers", balancing)
        config.put("routing", routing).put("outbounds", outbound)
        for (item in graph.document.outbounds) {
            when (item) {
                is OutboundDefinition.Direct -> outbound.put(handler(graph.tag(item.id), "freedom"))
                is OutboundDefinition.Block -> outbound.put(block(graph.tag(item.id)))
                is OutboundDefinition.Dns -> outbound.put(handler(graph.tag(item.id), "dns"))
                else -> Unit
            }
        }
        if (graph.direct == "direct") outbound.put(handler(graph.direct, "freedom"))
        if (graph.block == "block") outbound.put(block(graph.block))
        graph.hops.forEach { outbound.put(encodeHop(it)) }
        val probes = linkedSetOf<String>()
        for (group in graph.groups) {
            val members = group.memberOutboundIds.map(graph::tag)
            val strategy = when (group.type) {
                GroupType.Selector -> "random"
                GroupType.UrlTest -> {
                    probes += members
                    "leastPing"
                }
                GroupType.LoadBalance -> "roundRobin"
                else -> error("无法生成 ${group.type}")
            }
            // A single initial candidate keeps manual groups deterministic before the first gRPC override.
            val initial = graph.context.selections[group.id]?.takeIf { group.type == GroupType.Selector && it in members }
            balancing.put(JSONObject().put("tag", group.id).put("selector", JSONArray(initial?.let(::listOf) ?: members))
                .put("strategy", JSONObject().put("type", strategy)))
        }
        if (probes.isNotEmpty()) {
            val probeUrl = graph.groups.first { it.type == GroupType.UrlTest }.testUrl ?: PROBE_URL
            config.put("observatory", JSONObject().put("subjectSelector", JSONArray(probes))
                .put("probeURL", probeUrl).put("probeInterval", "1m").put("enableConcurrency", true))
        }
        for (rule in graph.routes) {
            val target = graph.target(rule.action)
            val key = if (graph.groups.any { it.id == target }) "balancerTag" else "outboundTag"
            xrayAlternatives(rule.condition).forEachIndexed { index, fields ->
                val value = JSONObject().put(key, target)
                    .put("ruleTag", if (index == 0) rule.id else "${rule.id}-$index")
                if (fields.isEmpty()) value.put("network", "tcp,udp")
                fields.forEach { term ->
                    when (term) {
                        is RouteCondition.Port -> value.put("port", term.range())
                        is RouteCondition.IpCidr -> value.put("ip", JSONArray().put(term.value))
                        is RouteCondition.GeoIp -> value.put("ip", JSONArray().put("geoip:${term.value}"))
                        is RouteCondition.Inbound -> value.put("inboundTag", JSONArray().put(graph.inbounds.getValue(term.inboundId).name))
                        is RouteCondition.Network -> value.put("network", term.value)
                        is RouteCondition.Protocol -> value.put("protocol", JSONArray().put(term.value))
                        else -> value.put("domain", JSONArray().put(domain(term)))
                    }
                }
                rules.put(value)
            }
        }
        val dns = graph.document.dns
        if (dns.servers.isNotEmpty() || dns.hosts.isNotEmpty()) {
            val servers = dns.servers.map { server ->
                val domains = dns.rules.filter { it.serverId == server.id }.map { domain(it.condition) }
                JSONObject().put("address", server.address).put("domains", JSONArray(domains))
            }
            config.put("dns", JSONObject().put("servers", JSONArray(servers)).put("hosts", JSONObject(dns.hosts)))
        }
        config.put("log", JSONObject().put("loglevel", graph.extensions["loglevel"] ?: "warning"))
        return prepareXray(config, graph.context, graph.tunName)
    }

    private fun domain(term: RouteCondition) = when (term) {
        is RouteCondition.Domain -> "full:${term.value}"
        is RouteCondition.DomainSuffix -> "domain:${term.value}"
        is RouteCondition.DomainKeyword -> "keyword:${term.value}"
        is RouteCondition.DomainRegex -> "regexp:${term.value}"
        is RouteCondition.GeoSite -> "geosite:${term.value}"
        else -> error("无效域名规则 · $term")
    }

    private fun encodeHop(hop: ProxyHop): JSONObject {
        val node = hop.node
        val settings = JSONObject().put("address", node.server).put("port", node.port)
        val stream = JSONObject()
        val protocol = when (node.protocol) {
            NodeProtocol.Http, NodeProtocol.Socks -> {
                settings.put("user", node.username).put("pass", node.credential)
                node.protocol.name.lowercase()
            }
            NodeProtocol.Shadowsocks -> {
                settings.put("method", node.cipher).put("password", node.credential)
                "shadowsocks"
            }
            NodeProtocol.Vmess -> {
                settings.put("id", node.credential).put("security", node.cipher ?: "auto")
                "vmess"
            }
            NodeProtocol.Vless -> {
                settings.put("id", node.credential).put("encryption", "none").put("flow", node.flow)
                "vless"
            }
            NodeProtocol.Trojan -> {
                settings.put("password", node.credential)
                "trojan"
            }
            NodeProtocol.Hysteria2 -> {
                settings.put("version", 2)
                stream.put("network", "hysteria")
                    .put("hysteriaSettings", JSONObject().put("version", 2).put("auth", node.credential))
                "hysteria"
            }
            NodeProtocol.WireGuard -> {
                val options = requireNotNull(node.wireGuard)
                val host = if (':' in node.server) "[${node.server}]" else node.server
                val peer = JSONObject().put("endpoint", "$host:${node.port}").put("publicKey", options.publicKey)
                    .put("preSharedKey", options.preSharedKey).put("keepAlive", options.keepAlive)
                    .put("allowedIPs", JSONArray(options.allowedIps))
                settings.remove("port")
                settings.put("address", JSONArray(options.addresses))
                    .put("secretKey", node.credential).put("noKernelTun", true)
                    .put("reserved", JSONArray(options.reserved)).put("mtu", options.mtu).put("peers", JSONArray().put(peer))
                "wireguard"
            }
            NodeProtocol.AnyTls -> error("不支持 ${node.protocol}")
        }
        node.tls?.takeIf { it.enabled }?.let { tls ->
            val options = JSONObject().put("serverName", tls.serverName ?: node.server)
                .put("fingerprint", tls.fingerprint)
            if (tls.realityPublicKey != null) {
                options.put("password", tls.realityPublicKey).put("shortId", tls.realityShortId.orEmpty())
                    .put("fingerprint", tls.fingerprint ?: "chrome")
                stream.put("security", "reality").put("realitySettings", options)
            } else {
                options.put("echConfigList", tls.echConfig)
                stream.put("security", "tls").put("tlsSettings", options)
            }
        }
        val transport = node.transport
        when (transport.type.lowercase()) {
            "websocket", "ws" -> stream.put("network", "ws").put("wsSettings",
                JSONObject().put("path", transport.path ?: "/").put("host", transport.host))
            "grpc" -> stream.put("network", "grpc").put("grpcSettings", JSONObject().put("serviceName", transport.serviceName.orEmpty()))
            "httpupgrade" -> stream.put("network", "httpupgrade").put("httpupgradeSettings",
                JSONObject().put("path", transport.path ?: "/").put("host", transport.host))
        }
        hop.dialer?.let { stream.objectAt("sockopt").put("dialerProxy", it) }
        node.extensions.xray["tcpFastOpen"]?.let { stream.objectAt("sockopt").put("tcpFastOpen", it.toBooleanStrict()) }
        return handler(hop.tag, protocol).put("settings", settings).put("streamSettings", stream)
    }
}

private fun handler(tag: String, protocol: String) = JSONObject().put("tag", tag).put("protocol", protocol)

private fun block(tag: String): JSONObject {
    // Freedom otherwise waits 30–90 seconds before closing a blocked connection.
    val rule = JSONObject().put("action", "block").put("delay", 0).put("logLevel", "none")
    return handler(tag, "freedom").put("settings", JSONObject().put("firewall", JSONArray().put(rule)))
}

private fun sniffing() = JSONObject().put("enabled", true).put("routeOnly", true)
    .put("destOverride", JSONArray(listOf("http", "tls", "quic")))

internal fun prepareXray(config: JSONObject, context: GenerationContext, tunName: String): JSONObject {
    val services = JSONArray(listOf("HandlerService", "StatsService", "LoggerService", "RoutingService"))
    if (config.has("observatory") || config.has("burstObservatory")) services.put("ObservatoryService")
    config.put("api", JSONObject().put("tag", "moonveil-api").put("listen", context.xrayApiAddress).put("services", services))
    config.put("stats", JSONObject())
    config.objectAt("policy").objectAt("system").apply {
        put("statsInboundUplink", true)
        put("statsInboundDownlink", true)
        put("statsOutboundUplink", true)
        put("statsOutboundDownlink", true)
    }
    val listeners = JSONArray(config.objects("inbounds").filterNot { it.optString("protocol") == "tun" })
    config.put("inbounds", listeners)
    if (context.tunEnabled) {
        // An unnamed TUN makes Xray enumerate interfaces, which Android denies to apps.
        listeners.put(handler(tunName, "tun").put("port", 0)
            .put("settings", JSONObject().put("name", tunName).put("mtu", 9000)).put("sniffing", sniffing()))
        val resolver = "moonveil-dns"
        val existing = config.objects("outbounds").filter { it.optString("tag") == resolver }
        if (existing.isEmpty()) {
            config.arrayAt("outbounds").put(handler(resolver, "dns"))
        } else {
            require(existing.singleOrNull()?.optString("protocol") == "dns") { "Xray 出站标签冲突 · $resolver" }
        }
        val routing = config.objectAt("routing")
        val rules = JSONArray().put(JSONObject().put("inboundTag", JSONArray().put(tunName))
            .put("port", 53).put("outboundTag", resolver).apply {
                if (!context.platformPolicy.dnsHijacking) put("ip", JSONArray(context.platformPolicy.tunDns))
            })
        for (rule in routing.objects("rules")) {
            if (rule.length() == 3 && rule.optString("outboundTag") == resolver &&
                rule.optString("port") == "53" && rule.values("inboundTag") == listOf(tunName)
            ) continue
            rules.put(rule)
        }
        routing.put("rules", rules)
        if (!config.has("dns")) config.put("dns", JSONObject().put("servers", JSONArray().put("223.5.5.5")))
    } else if (listeners.length() == 0) {
        listeners.put(JSONObject().put("protocol", "mixed").put("listen", "127.0.0.1").put("port", 7890))
    }
    return config
}

// Xray ANDs fields and ORs values within a field. Repeating a field in a
// conjunction would broaden the match if serialized as a single value list.
internal fun xrayAlternatives(condition: RouteCondition): List<List<RouteCondition>> = when (condition) {
    RouteCondition.Always -> listOf(emptyList())
    is RouteCondition.Any -> condition.children.flatMap(::xrayAlternatives)
    is RouteCondition.All -> condition.children.fold(listOf(emptyList())) { left, child ->
        val right = xrayAlternatives(child)
        require(left.size.toLong() * right.size <= 4096) { "逻辑规则展开超过 4096 条，请拆分条件" }
        left.flatMap { a ->
            right.map { b ->
                val terms = (a + b).distinct()
                val keys = terms.map {
                    when (it) {
                        is RouteCondition.Domain, is RouteCondition.DomainSuffix, is RouteCondition.DomainRegex,
                        is RouteCondition.DomainKeyword, is RouteCondition.GeoSite -> "domain"
                        is RouteCondition.IpCidr, is RouteCondition.GeoIp -> "ip"
                        else -> it.javaClass.name
                    }
                }
                require(keys.size == keys.distinct().size) { "同一字段的多个且条件无法合并" }
                terms
            }
        }
    }
    else -> listOf(listOf(condition))
}
