package com.tikara.moonveil.core.runtime

import com.tikara.moonveil.core.config.objects
import com.tikara.moonveil.core.model.CoreType
import org.json.JSONObject

data class LocalProxy(val host: String, val port: Int, val socks: Boolean) {
    val address get() = if (':' in host) "[$host]:$port" else "$host:$port"

    fun pac(): String {
        val protocol = if (socks) "SOCKS5" else "PROXY"
        return """
            function FindProxyForURL(url, host) {
                if (host === "localhost" || host === "::1" || host === "[::1]" || /^127(\.\d{1,3}){3}$/.test(host)) {
                    return "DIRECT";
                }
                return "$protocol $address";
            }
        """.trimIndent() + "\n"
    }
}

internal fun localProxies(config: JSONObject, core: CoreType): List<LocalProxy> = buildList {
    fun listener(type: String, bind: String, port: Int) {
        if (port !in 1..65535 || type !in setOf("mixed", "http", "socks", "socks5")) return
        val host = when (val value = bind.removeSurrounding("[", "]")) {
            "", "*", "localhost", "0.0.0.0" -> "127.0.0.1"
            "::", "::1" -> "::1"
            else -> {
                if (!value.startsWith("127.") || !com.tikara.moonveil.core.config.ConfigValidator.validCidr("$value/32")) return
                value
            }
        }
        add(LocalProxy(host, port, type == "socks" || type == "socks5"))
    }
    if (core == CoreType.Mihomo) {
        val bind = if (config.optBoolean("allow-lan")) config.optString("bind-address") else "127.0.0.1"
        listener("mixed", bind, config.optInt("mixed-port"))
        listener("http", bind, config.optInt("port"))
        listener("socks", bind, config.optInt("socks-port"))
    }
    for (item in config.objects(if (core == CoreType.Mihomo) "listeners" else "inbounds")) {
        listener(item.optString(if (core == CoreType.Xray) "protocol" else "type"),
            item.optString("listen"), item.optInt(if (core == CoreType.SingBox) "listen_port" else "port"))
    }
}.distinct().sortedBy { it.socks }
