package com.tikara.moonveil.core.config

import com.tikara.moonveil.core.model.CoreType
import org.json.JSONObject

internal fun JSONObject.requireFields(path: String, vararg supported: String) {
    for (key in keys()) require(key in supported) { "$path.$key · 编排无法保留此选项，请使用原生配置" }
}

// The runtime owns controllers and TUN setup. Other native options must have a graph representation.
internal fun JSONObject.checkNativeOptions(core: CoreType) {
    when (core) {
        CoreType.Mihomo -> {
            requireFields("Mihomo", "mode", "log-level", "geodata-mode", "sniffer", "proxies", "proxy-groups", "listeners",
                "mixed-port", "port", "socks-port", "bind-address", "allow-lan", "authentication",
                "rules", "rule-providers", "proxy-providers", "dns", "hosts", "external-controller",
                "external-controller-tls", "external-controller-unix", "secret", "tun")
            optJSONObject("sniffer")?.requireFields("sniffer", "enable")
            optJSONObject("dns")?.requireFields("dns", "enable", "enhanced-mode", "fake-ip-range",
                "nameserver", "fallback", "nameserver-policy")
            for ((index, group) in objects("proxy-groups").withIndex()) {
                group.requireFields("proxy-groups[$index]", "name", "type", "proxies", "use", "url", "interval")
                require(group.optInt("interval", 300) == 300) { "proxy-groups[$index].interval · 编排使用 300 秒探测间隔" }
            }
        }
        CoreType.Xray -> {
            requireFields("Xray", "inbounds", "outbounds", "routing", "log", "observatory", "dns", "api", "stats", "policy")
            optJSONObject("log")?.requireFields("log", "loglevel")
            optJSONObject("policy")?.let {
                it.requireFields("policy", "system")
                it.optJSONObject("system")?.requireFields("policy.system", "statsInboundUplink", "statsInboundDownlink",
                    "statsOutboundUplink", "statsOutboundDownlink")
            }
            optJSONObject("dns")?.requireFields("dns", "hosts", "servers")
            optJSONObject("routing")?.let { routing ->
                routing.requireFields("routing", "domainStrategy", "rules", "balancers")
                for ((index, group) in routing.objects("balancers").withIndex()) {
                    group.requireFields("routing.balancers[$index]", "tag", "selector", "strategy")
                    group.optJSONObject("strategy")?.requireFields("routing.balancers[$index].strategy", "type")
                }
            }
            optJSONObject("observatory")?.requireFields("observatory", "subjectSelector", "probeURL", "probeInterval", "enableConcurrency")
        }
        CoreType.SingBox -> {
            requireFields("sing-box", "inbounds", "outbounds", "endpoints", "dns", "route", "log", "experimental")
            optJSONObject("log")?.requireFields("log", "level")
            optJSONObject("experimental")?.requireFields("experimental", "clash_api")
            optJSONObject("experimental")?.optJSONObject("clash_api")?.requireFields("experimental.clash_api",
                "external_controller", "secret")
            optJSONObject("dns")?.requireFields("dns", "servers", "rules", "final")
            optJSONObject("route")?.requireFields("route", "rules", "rule_set", "final", "default_domain_resolver", "auto_detect_interface")
        }
    }
}

internal fun JSONObject.checkEndpoint(core: CoreType, path: String, type: String) {
    when (core) {
        CoreType.Mihomo -> {
            requireFields(path, "name", "type", "server", "port", "udp", "username", "password", "cipher",
                "uuid", "flow", "alterId", "network", "ws-opts", "grpc-opts", "tls", "servername", "sni",
                "skip-cert-verify", "client-fingerprint", "reality-opts", "ech-opts", "dialer-proxy", "private-key",
                "public-key", "pre-shared-key", "ip", "ipv6", "peers", "persistent-keepalive", "mtu", "allowed-ips", "reserved")
            require(optInt("alterId") == 0) { "$path.alterId · 仅支持零值" }
            optJSONObject("reality-opts")?.requireFields("$path.reality-opts", "public-key", "short-id")
            optJSONObject("ech-opts")?.requireFields("$path.ech-opts", "enable", "config")
            for (peer in objects("peers")) peer.requireFields("$path.peers", "server", "port", "public-key",
                "pre-shared-key", "allowed-ips", "reserved")
        }
        CoreType.Xray -> {
            requireFields(path, "tag", "protocol", "settings", "streamSettings")
            val settings = optJSONObject("settings")
            if (type in setOf("freedom", "blackhole", "dns")) {
                if (type == "freedom" && settings?.has("firewall") == true) {
                    settings.requireFields("$path.settings", "firewall")
                    val rule = settings.objects("firewall").singleOrNull()
                    require(rule != null && rule.string("action") == "block" && rule.optInt("delay", -1) == 0 &&
                        rule.string("logLevel") == "none"
                    ) { "$path.settings.firewall · 自定义防火墙需要保留原文" }
                    rule.requireFields("$path.settings.firewall", "action", "delay", "logLevel")
                } else settings?.requireFields("$path.settings")
                optJSONObject("streamSettings")?.requireFields("$path.streamSettings")
                return
            }
            settings?.requireFields("$path.settings", "address", "port", "user", "pass", "id", "security", "flow",
                "encryption", "method", "password", "version", "noKernelTun", "secretKey", "peers", "reserved", "mtu")
            require(settings?.string("encryption") in setOf(null, "none")) { "$path.settings.encryption · 需要保留原生配置" }
            for (peer in settings?.objects("peers").orEmpty()) peer.requireFields("$path.settings.peers", "endpoint",
                "publicKey", "preSharedKey", "allowedIPs", "keepAlive")
            val stream = optJSONObject("streamSettings") ?: return
            val key = "$path.streamSettings"
            stream.requireFields(key, "network", "security", "tlsSettings", "realitySettings", "sockopt",
                "grpcSettings", "wsSettings", "httpupgradeSettings", "hysteriaSettings")
            require(stream.string("security") in setOf(null, "none", "tls", "reality")) { "$key.security · 需要保留原生配置" }
            stream.optJSONObject("sockopt")?.requireFields("$key.sockopt", "dialerProxy", "tcpFastOpen")
            stream.optJSONObject("tlsSettings")?.requireFields("$key.tlsSettings", "serverName", "fingerprint", "echConfigList")
            stream.optJSONObject("realitySettings")?.requireFields("$key.realitySettings", "serverName", "fingerprint", "password", "shortId")
            stream.optJSONObject("hysteriaSettings")?.requireFields("$key.hysteriaSettings", "version", "auth")
        }
        CoreType.SingBox -> {
            when (type) {
                "direct", "block", "dns" -> requireFields(path, "type", "tag")
                "selector", "urltest" -> requireFields(path, "type", "tag", "outbounds", "url")
                else -> requireFields(path, "type", "tag", "server", "server_port", "detour", "password", "username",
                    "method", "uuid", "security", "flow", "transport", "tls", "tcp_fast_open", "private_key", "address", "peers", "mtu")
            }
            for (peer in objects("peers")) peer.requireFields("$path.peers", "address", "port", "public_key",
                "pre_shared_key", "allowed_ips", "persistent_keepalive_interval", "reserved")
            val tls = optJSONObject("tls") ?: return
            tls.requireFields("$path.tls", "enabled", "server_name", "insecure", "utls", "reality", "ech")
            tls.optJSONObject("utls")?.requireFields("$path.tls.utls", "enabled", "fingerprint")
            tls.optJSONObject("reality")?.requireFields("$path.tls.reality", "enabled", "public_key", "short_id")
            tls.optJSONObject("ech")?.requireFields("$path.tls.ech", "enabled", "config")
        }
    }
}
