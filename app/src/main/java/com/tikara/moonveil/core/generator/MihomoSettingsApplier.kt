package com.tikara.moonveil.core.generator

import com.tikara.moonveil.core.config.mihomoFields
import com.tikara.moonveil.core.config.values
import com.tikara.moonveil.core.runtime.DnsSummary
import org.json.JSONArray
import org.json.JSONObject

private fun JSONObject.nameservers() =
    if (has("nameserver")) values("nameserver") else listOf("https://doh.pub/dns-query", "tls://223.5.5.5:853")

internal fun JSONObject.dnsSummary(): DnsSummary? {
    val dns = optJSONObject("dns")?.takeIf { it.optBoolean("enable") } ?: return null
    val servers = dns.nameservers().map { server ->
        val address = server.substringBefore('#').substringBefore('?')
        if ("://" in address) {
            val host = address.substringAfter("://").substringBefore('/').substringAfterLast('@')
            "${address.substringBefore("://")}://$host"
        } else address.substringBefore('/').substringAfterLast('@')
    }
    return DnsSummary(dns.optString("enhanced-mode", "redir-host"), servers,
        dns.optJSONObject("nameserver-policy")?.length() ?: 0)
}

internal fun prepareMihomo(config: JSONObject, context: GenerationContext, native: Boolean = false): JSONObject = with(config) {
    // Android owns the VPN interface and selects the underlying network.
    remove("tun")
    remove("interface-name")
    remove("routing-mark")
    optJSONArray("listeners")?.let { listeners ->
        for (i in listeners.length() - 1 downTo 0) {
            when (listeners.getJSONObject(i).optString("type")) {
                "tun", "redir", "tproxy" -> listeners.remove(i)
            }
        }
    }
    // Only explicit app settings may publish the controller.
    remove("external-controller-unix")
    remove("external-controller-tls")
    remove("external-controller-pipe")
    if (context.runtime) {
        val profile = if (has("profile")) getJSONObject("profile") else objectAt("profile")
        profile.put("store-selected", false)
        if (!profile.has("store-fake-ip")) profile.put("store-fake-ip", true)
    }
    val options = context.mihomo
    val dnsConfig = if (has("dns")) getJSONObject("dns") else null
    val forceBuiltIn = options["dns.enable"] == "false"
    val profileDns = dnsConfig?.takeIf { it.has("enable") }?.getBoolean("enable") == true
    val builtIn = forceBuiltIn || (native && "dns.enable" !in options && !profileDns)
    if (builtIn) {
        put("dns", JSONObject().put("enable", true).put("enhanced-mode", "fake-ip").put("fake-ip-range", "28.0.0.0/8")
            .put("nameserver", JSONArray(listOf("223.5.5.5", "119.29.29.29", "8.8.4.4", "1.0.0.1")))
            .put("fake-ip-filter", JSONArray(listOf(
                "+.stun.*.*", "+.stun.*.*.*", "+.stun.*.*.*.*", "+.stun.*.*.*.*.*",
                "lens.l.google.com", "*.n.n.srv.nintendo.net", "+.stun.playstation.net",
                "xbox.*.*.microsoft.com", "*.*.xboxlive.com", "*.msftncsi.com", "*.msftconnecttest.com",
                "*.mcdn.bilivideo.cn", "WORKGROUP",
            ))))
    }
    put("external-controller", context.controllerAddress)
    put("secret", context.controllerSecret)
    for ((path, text) in options) {
        if (forceBuiltIn && (path.startsWith("dns.") || path == "clash-for-android.append-system-dns")) continue
        val keys = path.split('.')
        var parent = config
        for (key in keys.dropLast(1)) {
            val name = if (key in listOf("HTTP", "TLS", "QUIC")) {
                parent.keys().asSequence().firstOrNull { it.equals(key, ignoreCase = true) } ?: key
            } else key
            parent = parent.objectAt(name)
        }
        parent.put(keys.last(), mihomoFields.getValue(path).parse(text))
    }
    if (optString("external-controller").isEmpty()) put("external-controller", context.controllerAddress)
    if (options["secret"] == "") put("secret", java.util.UUID.randomUUID().toString())
    val ports = listOf("port", "socks-port", "mixed-port")
    if (!context.tunEnabled && ports.none { it in options || optInt(it) > 0 } && (optJSONArray("listeners")?.length() ?: 0) == 0) {
        put("mixed-port", 7890)
    }
    val tls = optString("external-controller-tls")
    if (tls.isNotEmpty()) {
        val credentials = optJSONObject("tls")
        require(!credentials?.optString("certificate").isNullOrBlank() && credentials.optString("private-key").isNotBlank()) {
            "TLS 控制器需要配置中的 tls.certificate 和 tls.private-key"
        }
        require(tls.substringAfterLast(':') != getString("external-controller").substringAfterLast(':')) { "HTTP 与 TLS 控制器端口重复" }
    }
    val appendSystem = optJSONObject("clash-for-android")?.optBoolean("append-system-dns", builtIn) ?: builtIn
    if (forceBuiltIn || appendSystem) {
        val dns = objectAt("dns")
        val servers = dns.nameservers()
        if ("system://" !in servers) dns.put("nameserver", JSONArray(servers + "system://"))
    }
    config
}

internal fun String.controllerClientAddress(): String {
    val host = substringBeforeLast(':')
    return when (host) {
        "", "0.0.0.0" -> "127.0.0.1:${substringAfterLast(':')}"
        "[::]" -> "[::1]:${substringAfterLast(':')}"
        else -> this
    }
}
