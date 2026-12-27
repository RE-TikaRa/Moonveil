package com.tikara.moonveil.core.generator

import com.tikara.moonveil.core.config.DnsServer
import com.tikara.moonveil.core.config.GroupType
import com.tikara.moonveil.core.config.NodeProtocol
import com.tikara.moonveil.core.config.OutboundDefinition
import com.tikara.moonveil.core.config.RouteAction
import com.tikara.moonveil.core.config.RouteCondition
import com.tikara.moonveil.core.model.CoreType
import java.net.URI
import org.json.JSONArray
import org.json.JSONObject

class SingBoxConfigGenerator : TargetGenerator(CoreType.SingBox) {
    internal override fun encode(graph: CompiledGraph): JSONObject {
        val listeners = graph.listeners.map { listener ->
            JSONObject().put("type", listener.type.name.lowercase()).put("tag", listener.name)
                .put("listen", listener.listenHost).put("listen_port", listener.port)
                .put("users", JSONArray(listener.userIds.map { id ->
                    val user = graph.users.getValue(id)
                    JSONObject().put("username", user.name).put("password", user.credential)
                }))
        }
        val outbounds = JSONArray()
        for (item in graph.document.outbounds.filterIsInstance<OutboundDefinition.Direct>()) {
            outbounds.put(JSONObject().put("type", "direct").put("tag", graph.tag(item.id)))
        }
        if (outbounds.length() == 0) outbounds.put(JSONObject().put("type", "direct").put("tag", graph.direct))
        val endpoints = JSONArray()
        for (hop in graph.hops) {
            val list = if (hop.node.protocol == NodeProtocol.WireGuard) endpoints else outbounds
            list.put(encodeHop(hop))
        }
        for (group in graph.groups) {
            val selector = group.type == GroupType.Selector
            val options = JSONObject().put("type", if (selector) "selector" else "urltest")
                .put("tag", graph.tag(group.id)).put("outbounds", JSONArray(group.memberOutboundIds.map(graph::tag)))
            if (!selector) options.put("url", group.testUrl ?: PROBE_URL)
            outbounds.put(options)
        }

        val rules = JSONArray()
        val route = JSONObject().put("rules", rules)
        if (graph.context.tunEnabled || graph.routes.any { rule -> rule.condition.terms().any { it is RouteCondition.Protocol } }) {
            rules.put(JSONObject().put("action", "sniff"))
        }
        rules.put(JSONObject().put("clash_mode", "Direct").put("outbound", graph.direct))
        val proxies = graph.document.outbounds.filter {
            it is OutboundDefinition.Proxy || it is OutboundDefinition.Chain || it is OutboundDefinition.Group
        }.map { graph.tag(it.id) }
        if (proxies.isNotEmpty()) {
            if ("GLOBAL" !in proxies) {
                outbounds.put(JSONObject().put("type", "selector").put("tag", "GLOBAL").put("outbounds", JSONArray(proxies)))
            }
            rules.put(JSONObject().put("clash_mode", "Global").put("outbound", "GLOBAL"))
        }
        for (rule in graph.routes) {
            val target = (rule.action as? RouteAction.Outbound)?.let { graph.byId.getValue(it.outboundId) }
            val value = condition(rule.condition, graph)
            when {
                rule.action == RouteAction.Block || target is OutboundDefinition.Block -> value.put("action", "reject")
                target is OutboundDefinition.Dns -> value.put("action", "hijack-dns")
                rule.condition == RouteCondition.Always -> {
                    route.put("final", graph.target(rule.action))
                    continue
                }
                else -> value.put("outbound", graph.target(rule.action))
            }
            rules.put(value)
        }
        for (provider in graph.document.providers) {
            val file = graph.context.resourceFiles[provider.id]
            val format = if (provider.format in setOf("json", "source")) "source" else "binary"
            val set = JSONObject().put("tag", provider.id).put("format", format)
            if (file != null) {
                set.put("type", "local").put("path", file.absolutePath)
            } else {
                set.put("type", "remote").put("url", provider.url)
                if (provider.updateIntervalMinutes > 0) set.put("update_interval", "${provider.updateIntervalMinutes}m")
            }
            route.arrayAt("rule_set").put(set)
        }
        val config = JSONObject()
            .put("log", JSONObject().put("level", graph.extensions["log_level"] ?: "info"))
            .put("inbounds", JSONArray(listeners)).put("outbounds", outbounds).put("route", route)
            .put("dns", dns(graph, route))
        if (endpoints.length() > 0) config.put("endpoints", endpoints)
        return prepareSingBox(config, graph.context, graph.tunName)
    }

    private fun encodeHop(hop: ProxyHop): JSONObject {
        val node = hop.node
        val proxy = JSONObject().put("type", node.protocol.name.lowercase()).put("tag", hop.tag)
            .put("server", node.server).put("server_port", node.port).put("detour", hop.dialer)
        when (node.protocol) {
            NodeProtocol.Http, NodeProtocol.Socks -> proxy.put("username", node.username).put("password", node.credential)
            NodeProtocol.Shadowsocks -> proxy.put("method", node.cipher).put("password", node.credential)
            NodeProtocol.Vmess -> proxy.put("uuid", node.credential).put("security", node.cipher ?: "auto")
            NodeProtocol.Vless -> proxy.put("uuid", node.credential).put("flow", node.flow)
            NodeProtocol.Trojan, NodeProtocol.Hysteria2, NodeProtocol.AnyTls -> proxy.put("password", node.credential)
            NodeProtocol.WireGuard -> {
                val options = requireNotNull(node.wireGuard)
                proxy.remove("server")
                proxy.remove("server_port")
                val peer = JSONObject().put("address", node.server).put("port", node.port)
                    .put("public_key", options.publicKey).put("pre_shared_key", options.preSharedKey)
                    .put("allowed_ips", JSONArray(options.allowedIps)).put("reserved", JSONArray(options.reserved))
                    .put("persistent_keepalive_interval", options.keepAlive)
                proxy.put("address", JSONArray(options.addresses)).put("private_key", node.credential)
                    .put("mtu", options.mtu).put("peers", JSONArray().put(peer))
            }
        }
        node.extensions.singBox["tcp_fast_open"]?.let { proxy.put("tcp_fast_open", it.toBooleanStrict()) }
        node.tls?.takeIf { it.enabled }?.let { tls ->
            val options = JSONObject().put("enabled", true).put("server_name", tls.serverName ?: node.server)
                .put("insecure", tls.allowInsecure)
            if (tls.fingerprint != null || tls.realityPublicKey != null) {
                options.put("utls", JSONObject().put("enabled", true).put("fingerprint", tls.fingerprint ?: "chrome"))
            }
            tls.echConfig?.let { config ->
                val pem = "-----BEGIN ECH CONFIGS-----\n${config.chunked(64).joinToString("\n")}\n-----END ECH CONFIGS-----"
                options.put("ech", JSONObject().put("enabled", true).put("config", pem))
            }
            if (tls.realityPublicKey != null) {
                options.put("reality", JSONObject().put("enabled", true).put("public_key", tls.realityPublicKey)
                    .put("short_id", tls.realityShortId.orEmpty()))
            }
            proxy.put("tls", options)
        }
        val transport = node.transport
        when (transport.type.lowercase()) {
            "websocket", "ws" -> proxy.put("transport", JSONObject().put("type", "ws")
                .put("path", transport.path ?: "/").put("headers", JSONObject().put("Host", transport.host)))
            "grpc" -> proxy.put("transport", JSONObject().put("type", "grpc").put("service_name", transport.serviceName.orEmpty()))
            "httpupgrade" -> proxy.put("transport", JSONObject().put("type", "httpupgrade")
                .put("path", transport.path ?: "/").put("host", transport.host))
        }
        return proxy
    }

    private fun condition(term: RouteCondition, graph: CompiledGraph): JSONObject = JSONObject().apply {
        when (term) {
            RouteCondition.Always -> put("network", JSONArray(listOf("tcp", "udp")))
            is RouteCondition.All -> put("type", "logical").put("mode", "and")
                .put("rules", JSONArray(term.children.map { condition(it, graph) }))
            is RouteCondition.Any -> put("type", "logical").put("mode", "or")
                .put("rules", JSONArray(term.children.map { condition(it, graph) }))
            is RouteCondition.Domain -> put("domain", term.value)
            is RouteCondition.DomainSuffix -> put("domain_suffix", term.value)
            is RouteCondition.DomainKeyword -> put("domain_keyword", term.value)
            is RouteCondition.DomainRegex -> put("domain_regex", term.value)
            is RouteCondition.IpCidr -> put("ip_cidr", term.value)
            is RouteCondition.Network -> put("network", term.value)
            is RouteCondition.Protocol -> put("protocol", term.value)
            is RouteCondition.Port -> if (term.start == term.end) put("port", term.start) else put("port_range", term.range(":"))
            is RouteCondition.Package -> put("package_name", term.packageName)
            is RouteCondition.Inbound -> put("inbound", graph.inbounds.getValue(term.inboundId).name)
            is RouteCondition.User -> put("auth_user", graph.users.getValue(term.userId).name)
            is RouteCondition.RuleSet -> put("rule_set", term.providerId)
            else -> error("不支持的 sing-box 规则 · $term")
        }
    }

    private fun dns(graph: CompiledGraph, route: JSONObject): JSONObject {
        val dns = graph.document.dns
        val servers = JSONArray().put(JSONObject().put("type", "local").put("tag", "local"))
        val rules = JSONArray()
        val default = dns.servers.firstOrNull()?.id ?: "local"
        route.put("default_domain_resolver", default)
        for (server in dns.servers) servers.put(encodeServer(server, graph))
        if (dns.hosts.isNotEmpty()) {
            servers.put(JSONObject().put("type", "hosts").put("tag", "hosts").put("predefined", JSONObject(dns.hosts)))
            rules.put(JSONObject().put("domain", JSONArray(dns.hosts.keys)).put("server", "hosts"))
        }
        for (rule in dns.rules) rules.put(condition(rule.condition, graph).put("server", rule.serverId))
        if (dns.fakeIpEnabled) {
            val ipv6 = ':' in dns.fakeIpRange
            servers.put(JSONObject().put("type", "fakeip").put("tag", "fakeip")
                .put(if (ipv6) "inet6_range" else "inet4_range", dns.fakeIpRange))
            rules.put(JSONObject().put("query_type", if (ipv6) "AAAA" else "A").put("server", "fakeip"))
        }
        return JSONObject().put("servers", servers).put("rules", rules).put("final", default)
    }

    private fun encodeServer(server: DnsServer, graph: CompiledGraph): JSONObject {
        val result = JSONObject().put("tag", server.id)
        val address = server.address
        if (address == "local") return result.put("type", "local")
        val uri = URI(when {
            "://" in address -> address
            address.count { it == ':' } > 1 && !address.startsWith('[') -> "udp://[$address]"
            else -> "udp://$address"
        })
        val host = requireNotNull(uri.host) { "DNS 地址无效 · ${server.name}" }.removeSurrounding("[", "]")
        val type = uri.scheme.lowercase()
        require(type in setOf("udp", "tcp", "tls", "quic", "https", "h3")) { "不支持的 DNS 协议 · $type" }
        result.put("type", type).put("server", host)
        if (uri.port != -1) result.put("server_port", uri.port)
        if (type == "https" || type == "h3") {
            val path = uri.rawPath.ifEmpty { "/dns-query" }
            result.put("path", if (uri.rawQuery == null) path else "$path?${uri.rawQuery}")
        }
        if (':' !in host && host.any { it.isLetter() }) result.put("domain_resolver", "local")
        server.outboundId?.let {
            if (graph.byId[it] !is OutboundDefinition.Direct) result.put("detour", graph.tag(it))
        }
        return result
    }
}

internal fun prepareSingBox(config: JSONObject, context: GenerationContext, tunName: String): JSONObject {
    config.objectAt("experimental").objectAt("clash_api")
        .put("external_controller", context.controllerAddress).put("secret", context.controllerSecret)
    val inbounds = config.arrayAt("inbounds")
    val tun = (0 until inbounds.length()).map { inbounds.getJSONObject(it) }.singleOrNull { it.optString("type") == "tun" }
    if (context.tunEnabled) {
        val listener = tun ?: JSONObject().put("type", "tun").put("tag", tunName).also { inbounds.put(it) }
        listener.put("mtu", 9000).put("address", JSONArray(context.platformPolicy.tunAddresses))
            .put("stack", context.platformPolicy.tunStack).put("auto_route", true)
            .put("dns_mode", if (context.platformPolicy.dnsHijacking) "hijack" else "native")
        listener.remove("include_package")
        listener.remove("exclude_package")
        config.objectAt("route").put("auto_detect_interface", true)
    } else if (tun != null) {
        inbounds.remove((0 until inbounds.length()).first { inbounds.get(it) === tun })
    }
    return config
}
