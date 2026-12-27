package com.tikara.moonveil.core.config

import com.tikara.moonveil.R
import com.tikara.moonveil.core.config.InputKind.*
import org.json.JSONArray
import org.json.JSONObject

internal enum class InputKind { Toggle, Choice, Port, Endpoint, Text, Lines, Entries }

internal data class MihomoField(
    val path: String,
    val label: Int,
    val kind: InputKind = Toggle,
    val choices: List<String> = emptyList(),
) {
    val sensitive get() = path == "authentication" || path == "secret"
    val multiline get() = kind == Lines || kind == Entries

    fun parse(input: String): Any {
        val lines = input.lines().map(String::trim).filter(String::isNotEmpty)
        return when (kind) {
            Toggle -> input.toBooleanStrict()
            Choice -> input.also { require(it in choices) }
            Port -> input.toInt().also { require(it in 0..65535) }
            Endpoint -> input.also {
                if (it.isNotEmpty()) {
                    val host = it.substringBeforeLast(':')
                    require(':' in it && it.substringAfterLast(':').toIntOrNull() in 1..65535)
                    require(host.isEmpty() || host == "localhost" || ConfigValidator.validCidr("$host/32") && ':' !in host ||
                        host.startsWith('[') && host.endsWith(']') && ConfigValidator.validCidr("${host.drop(1).dropLast(1)}/128"))
                }
            }
            Text -> input.also {
                if (path == "secret") require(it.all { c -> c.code in 32..126 } && it == it.trim())
            }
            Lines -> {
                if (path == "authentication") require(lines.all { it.indexOf(':') > 0 })
                if (path.endsWith(".ports")) for (line in lines) {
                    val range = line.split('-').map(String::toInt)
                    require(range.size <= 2 && range.first() in 1..65535 && range.last() in range.first()..65535)
                }
                JSONArray(lines)
            }
            Entries -> JSONObject().apply {
                for (line in lines) {
                    val key = line.substringBefore('=').trim()
                    val value = line.substringAfter('=', "").trim()
                    require(key.isNotEmpty() && value.isNotEmpty() && !has(key))
                    put(key, value)
                }
            }
        }
    }
}

internal val overrideSections = mapOf(
    R.string.override_general to listOf(
        MihomoField("port", R.string.override_http_port, Port),
        MihomoField("socks-port", R.string.override_socks_port, Port),
        MihomoField("redir-port", R.string.override_redir_port, Port),
        MihomoField("tproxy-port", R.string.override_tproxy_port, Port),
        MihomoField("mixed-port", R.string.override_mixed_port, Port),
        MihomoField("authentication", R.string.override_authentication, Lines),
        MihomoField("allow-lan", R.string.override_allow_lan),
        MihomoField("ipv6", R.string.override_ipv6),
        MihomoField("bind-address", R.string.override_bind_address, Text),
        MihomoField("mode", R.string.override_mode, Choice, listOf("direct", "global", "rule")),
        MihomoField("log-level", R.string.override_log_level, Choice, listOf("info", "warning", "error", "debug", "silent")),
        MihomoField("hosts", R.string.override_hosts, Entries),
    ),
    R.string.settings_controller_title to listOf(
        MihomoField("external-controller", R.string.override_external_controller, Endpoint),
        MihomoField("external-controller-tls", R.string.override_external_controller_tls, Endpoint),
        MihomoField("external-controller-cors.allow-origins", R.string.override_allow_origins, Lines),
        MihomoField("external-controller-cors.allow-private-network", R.string.override_allow_private_network),
        MihomoField("secret", R.string.override_secret, Text),
    ),
    R.string.override_dns to listOf(
        MihomoField("dns.enable", R.string.override_dns_enable),
        MihomoField("dns.prefer-h3", R.string.override_prefer_h3),
        MihomoField("dns.listen", R.string.override_dns_listen, Endpoint),
        MihomoField("clash-for-android.append-system-dns", R.string.override_append_system_dns),
        MihomoField("dns.ipv6", R.string.override_dns_ipv6),
        MihomoField("dns.use-hosts", R.string.override_use_hosts),
        MihomoField("dns.enhanced-mode", R.string.override_enhanced_mode, Choice, listOf("normal", "fake-ip", "redir-host")),
        MihomoField("dns.nameserver", R.string.override_nameserver, Lines),
        MihomoField("dns.fallback", R.string.override_fallback, Lines),
        MihomoField("dns.default-nameserver", R.string.override_default_nameserver, Lines),
        MihomoField("dns.fake-ip-filter", R.string.override_fake_ip_filter, Lines),
        MihomoField("dns.fake-ip-filter-mode", R.string.override_fake_ip_filter_mode, Choice, listOf("blacklist", "whitelist", "rule")),
        MihomoField("dns.fallback-filter.geoip", R.string.override_fallback_geoip),
        MihomoField("dns.fallback-filter.geoip-code", R.string.override_fallback_geoip_code, Text),
        MihomoField("dns.fallback-filter.domain", R.string.override_fallback_domain, Lines),
        MihomoField("dns.fallback-filter.ipcidr", R.string.override_fallback_ipcidr, Lines),
        MihomoField("dns.nameserver-policy", R.string.override_nameserver_policy, Entries),
    ),
)

internal val metaSections = mapOf(
    R.string.meta_general to listOf(
        MihomoField("unified-delay", R.string.meta_unified_delay),
        MihomoField("geodata-mode", R.string.meta_geodata_mode),
        MihomoField("tcp-concurrent", R.string.meta_tcp_concurrent),
        MihomoField("find-process-mode", R.string.meta_find_process_mode, Choice, listOf("off", "strict", "always")),
    ),
    R.string.meta_sniffer to listOf(
        MihomoField("sniffer.enable", R.string.meta_sniffer_enable),
        MihomoField("sniffer.sniff.HTTP.ports", R.string.meta_http_ports, Lines),
        MihomoField("sniffer.sniff.HTTP.override-destination", R.string.meta_http_override),
        MihomoField("sniffer.sniff.TLS.ports", R.string.meta_tls_ports, Lines),
        MihomoField("sniffer.sniff.TLS.override-destination", R.string.meta_tls_override),
        MihomoField("sniffer.sniff.QUIC.ports", R.string.meta_quic_ports, Lines),
        MihomoField("sniffer.sniff.QUIC.override-destination", R.string.meta_quic_override),
        MihomoField("sniffer.force-dns-mapping", R.string.meta_force_dns_mapping),
        MihomoField("sniffer.parse-pure-ip", R.string.meta_parse_pure_ip),
        MihomoField("sniffer.override-destination", R.string.meta_override_destination),
        MihomoField("sniffer.force-domain", R.string.meta_force_domain, Lines),
        MihomoField("sniffer.skip-domain", R.string.meta_skip_domain, Lines),
        MihomoField("sniffer.skip-src-address", R.string.meta_skip_src, Lines),
        MihomoField("sniffer.skip-dst-address", R.string.meta_skip_dst, Lines),
    ),
)

internal val mihomoFields = (overrideSections.values + metaSections.values).flatten().associateBy { it.path }
