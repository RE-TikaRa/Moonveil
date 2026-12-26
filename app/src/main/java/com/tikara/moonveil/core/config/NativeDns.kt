package com.tikara.moonveil.core.config

import com.tikara.moonveil.core.model.CoreType
import org.json.JSONObject

internal fun readNativeDns(root: JSONObject, core: CoreType, outbounds: Map<String, String>): DnsDefinition {
    val dns = root.optJSONObject("dns") ?: JSONObject()
    val servers = mutableListOf<DnsServer>()
    val rules = mutableListOf<DnsRule>()
    val hosts = mutableMapOf<String, String>()
    var fakeRange: String? = null
    fun hosts(table: JSONObject?) {
        if (table == null) return
        for (name in table.keys()) hosts[name] = table.values(name).single()
    }
    fun add(name: String, address: String, via: String? = null): DnsServer {
        val id = via?.let { requireNotNull(outbounds[it]) { "找不到 DNS 出站 · $it" } }
        return DnsServer(name = name, address = address, outboundId = id).also(servers::add)
    }
    fun rule(condition: RouteCondition, server: DnsServer) {
        rules += DnsRule(condition = condition, serverId = server.id)
    }
    when (core) {
        CoreType.Mihomo -> {
            hosts(root.optJSONObject("hosts"))
            fun resolve(value: String): DnsServer {
                val via = value.substringAfter('#', "").takeIf { it in outbounds }
                val address = if (via != null) value.substringBefore('#') else value
                return servers.find { it.name == value } ?: add(value, address, via)
            }
            if (dns.optBoolean("enable")) {
                dns.values("nameserver").forEach { resolve(it) }
                val policy = dns.optJSONObject("nameserver-policy") ?: JSONObject()
                for (key in policy.keys()) {
                    val condition = if (key.startsWith("+.")) RouteCondition.DomainSuffix(key.drop(2)) else RouteCondition.Domain(key)
                    rule(condition, resolve(policy.values(key).single()))
                }
                if (dns.string("enhanced-mode") == "fake-ip") fakeRange = dns.optString("fake-ip-range", "198.18.0.0/16")
            }
        }
        CoreType.Xray -> {
            hosts(dns.optJSONObject("hosts"))
            val list = dns.optJSONArray("servers")
            if (list != null) for (index in 0 until list.length()) {
                val item = list.optJSONObject(index)
                item?.requireFields("dns.servers[$index]", "tag", "address", "port", "domains")
                val address = item?.getString("address") ?: list.getString(index)
                require(item?.has("port") != true || item.optInt("port") == 53) { "请将 DNS 端口合并到服务器地址" }
                val server = add(item?.string("tag") ?: "DNS ${index + 1}", address)
                item?.values("domains")?.forEach { rule(xrayDomain(it), server) }
            }
        }
        CoreType.SingBox -> {
            val special = mutableSetOf<String>()
            for (item in dns.objects("servers")) {
                val type = item.getString("type")
                item.requireFields("dns.servers", "type", "tag", "server", "server_port", "path", "domain_resolver",
                    "detour", "predefined", "inet4_range", "inet6_range")
                require(item.string("domain_resolver") in setOf(null, "local")) { "dns.servers.domain_resolver · 自定义解析器需要保留原文" }
                val tag = item.string("tag") ?: "DNS ${servers.size + 1}"
                when (type) {
                    "fakeip" -> {
                        special += tag
                        fakeRange = item.string("inet4_range") ?: item.getString("inet6_range")
                    }
                    "hosts" -> {
                        special += tag
                        hosts(item.getJSONObject("predefined"))
                    }
                    "local" -> add(tag, "local")
                    "udp", "tcp", "tls", "https", "h3", "quic" -> {
                        val host = item.getString("server")
                        val address = buildString {
                            append("$type://")
                            append(if (':' in host) "[$host]" else host)
                            if (item.optInt("server_port") > 0) append(":${item.getInt("server_port")}")
                            append(item.optString("path"))
                        }
                        add(tag, address, item.string("detour"))
                    }
                    else -> error("无法转换 DNS 服务器 · $type")
                }
            }
            servers.sortByDescending { it.name == dns.string("final") }
            for (item in dns.objects("rules")) {
                val target = item.getString("server")
                require(item.optString("action", "route") == "route") { "dns.rules.action · 无法转换 DNS 动作" }
                if (target in special) {
                    item.requireFields("dns.rules", "domain", "query_type", "action", "server")
                    continue
                }
                val server = servers.single { it.name == target }
                require(item.keys().asSequence().all { it in setOf("action", "server", "domain", "domain_suffix") }) {
                    "无法转换 DNS 规则 · $target"
                }
                val exact = item.values("domain")
                val suffix = item.values("domain_suffix")
                require(exact.isNotEmpty() || suffix.isNotEmpty()) { "DNS 规则缺少域名" }
                exact.forEach { rule(RouteCondition.Domain(it), server) }
                suffix.forEach { rule(RouteCondition.DomainSuffix(it), server) }
            }
        }
    }
    return DnsDefinition(servers, rules, fakeRange != null, fakeRange ?: "198.18.0.0/16", hosts, dns.values("fallback"))
}
