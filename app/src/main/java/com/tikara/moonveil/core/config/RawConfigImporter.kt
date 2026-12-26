package com.tikara.moonveil.core.config

import com.tikara.moonveil.core.model.CoreType
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor

internal fun parseNativeConfig(raw: String, core: CoreType): JSONObject {
    if (core != CoreType.Mihomo || raw.trimStart().startsWith('{')) {
        ConfigCodec.checkJsonDepth(raw)
        return JSONObject(raw)
    }
    val options = LoaderOptions().apply { isAllowDuplicateKeys = false }
    val root = Yaml(SafeConstructor(options)).load<Any?>(raw) as? Map<*, *> ?: error("YAML 顶层需要键值对")
    return JSONObject(root.mapKeys { it.key.toString() })
}

class RawConfigImporter {
    fun import(raw: String, coreType: CoreType, name: String = "Imported ${coreType.name}"): ConfigDocument {
        val json = parseNativeConfig(raw, coreType)
        val document = when (coreType) {
            CoreType.Mihomo -> importMihomo(json, name)
            CoreType.Xray -> importXray(json, name)
            CoreType.SingBox -> importSingBox(json, name)
        }
        val validation = ConfigValidator.validate(document)
        require(validation.isValid) {
            validation.issues.joinToString("; ") { "${it.path}: ${it.message}" }
        }
        return document
    }

    private fun importMihomo(root: JSONObject, name: String): ConfigDocument {
        val nodes = mutableListOf<NodeDefinition>()
        val outbounds = mutableListOf<OutboundDefinition>()
        val names = mutableMapOf<String, String>()
        val proxies = root.optJSONArray("proxies") ?: JSONArray()
        repeat(proxies.length()) { index ->
            val item = proxies.optJSONObject(index) ?: return@repeat
            val node = NodeDefinition(
                name = item.optString("name", "Proxy $index"),
                protocol = mihomoProtocol(item.optString("type")),
                server = item.optString("server"),
                port = item.optInt("port"),
                credential = item.optString("password").ifBlank { item.optString("uuid").ifBlank { null } },
                tls = if (item.optBoolean("tls")) TlsOptions(
                    enabled = true,
                    serverName = item.optString("servername").ifBlank { null },
                    allowInsecure = item.optBoolean("skip-cert-verify"),
                ) else null,
            )
            nodes += node
            names[node.name] = node.id
            outbounds += OutboundDefinition.Proxy(name = node.name, nodeId = node.id)
        }
        val direct = OutboundDefinition.Direct(name = "DIRECT")
        val block = OutboundDefinition.Block(name = "REJECT")
        outbounds += direct
        outbounds += block
        val groups = root.optJSONArray("proxy-groups") ?: JSONArray()
        repeat(groups.length()) { index ->
            val item = groups.optJSONObject(index) ?: return@repeat
            val members = item.optJSONArray("proxies").toStringList()
                .mapNotNull { member -> outbounds.firstOrNull { it.name == member }?.id ?: names[member] }
            val type = when (item.optString("type")) {
                "url-test" -> GroupType.UrlTest
                "fallback" -> GroupType.Fallback
                "load-balance" -> GroupType.LoadBalance
                "relay" -> GroupType.Relay
                else -> GroupType.Selector
            }
            outbounds += OutboundDefinition.Group(
                name = item.optString("name", "Group $index"),
                type = type,
                memberOutboundIds = members,
                testUrl = item.optString("url").ifBlank { null },
            )
        }
        val rules = (root.optJSONArray("rules") ?: JSONArray()).let { array ->
            buildList {
                repeat(array.length()) { index ->
                    val fields = array.optString(index).split(',', limit = 3)
                    if (fields.size < 2) return@repeat
                    val target = outbounds.firstOrNull { it.name == fields.last() }?.id
                    val condition = when (fields.first().uppercase()) {
                        "DOMAIN" -> RouteCondition.Domain(fields[1])
                        "DOMAIN-SUFFIX" -> RouteCondition.DomainSuffix(fields[1])
                        "IP-CIDR", "IP-CIDR6" -> RouteCondition.IpCidr(fields[1])
                        "DST-PORT" -> fields[1].toIntOrNull()?.let { RouteCondition.Port(it) } ?: RouteCondition.Always
                        else -> RouteCondition.Always
                    }
                    val action = when (fields.last()) {
                        "DIRECT" -> RouteAction.Direct
                        "REJECT" -> RouteAction.Block
                        else -> target?.let(RouteAction::Outbound) ?: RouteAction.Block
                    }
                    add(RouteRule(name = "Rule $index", condition = condition, action = action))
                }
            }
        }
        return ConfigDocument(name = name, targetCore = CoreType.Mihomo, nodes = nodes, outbounds = outbounds, routeRules = rules)
    }

    private fun importXray(root: JSONObject, name: String): ConfigDocument {
        val nodes = mutableListOf<NodeDefinition>()
        val outbounds = mutableListOf<OutboundDefinition>()
        val values = root.optJSONArray("outbounds") ?: JSONArray()
        repeat(values.length()) { index ->
            val item = values.optJSONObject(index) ?: return@repeat
            val tag = item.optString("tag", "Outbound $index")
            when (item.optString("protocol")) {
                "freedom" -> outbounds += OutboundDefinition.Direct(name = tag)
                "blackhole" -> outbounds += OutboundDefinition.Block(name = tag)
                "dns" -> outbounds += OutboundDefinition.Dns(name = tag)
                else -> {
                    val node = xrayNode(item, tag)
                    nodes += node
                    outbounds += OutboundDefinition.Proxy(name = tag, nodeId = node.id)
                }
            }
        }
        val balancers = root.optJSONObject("routing")?.optJSONArray("balancers") ?: JSONArray()
        repeat(balancers.length()) { index ->
            val item = balancers.optJSONObject(index) ?: return@repeat
            val members = item.optJSONArray("selector").toStringList().mapNotNull { member -> outbounds.firstOrNull { it.name == member }?.id }
            outbounds += OutboundDefinition.Group(name = item.optString("tag", "Balancer $index"), type = GroupType.Selector, memberOutboundIds = members)
        }
        return ConfigDocument(name = name, targetCore = CoreType.Xray, nodes = nodes, outbounds = outbounds)
    }

    private fun importSingBox(root: JSONObject, name: String): ConfigDocument {
        val nodes = mutableListOf<NodeDefinition>()
        val outbounds = mutableListOf<OutboundDefinition>()
        val values = root.optJSONArray("outbounds") ?: JSONArray()
        repeat(values.length()) { index ->
            val item = values.optJSONObject(index) ?: return@repeat
            val tag = item.optString("tag", "Outbound $index")
            when (item.optString("type")) {
                "direct" -> outbounds += OutboundDefinition.Direct(name = tag)
                "block" -> outbounds += OutboundDefinition.Block(name = tag)
                "dns" -> outbounds += OutboundDefinition.Dns(name = tag)
                "selector", "urltest", "fallback" -> {
                    val members = item.optJSONArray("outbounds").toStringList().mapNotNull { member -> outbounds.firstOrNull { it.name == member }?.id }
                    outbounds += OutboundDefinition.Group(name = tag, type = when (item.optString("type")) {
                        "urltest" -> GroupType.UrlTest
                        "fallback" -> GroupType.Fallback
                        else -> GroupType.Selector
                    }, memberOutboundIds = members)
                }
                else -> {
                    val node = singBoxNode(item, tag)
                    nodes += node
                    outbounds += OutboundDefinition.Proxy(name = tag, nodeId = node.id)
                }
            }
        }
        return ConfigDocument(name = name, targetCore = CoreType.SingBox, nodes = nodes, outbounds = outbounds)
    }

    private fun mihomoProtocol(type: String) = when (type.lowercase()) {
        "socks", "socks5" -> NodeProtocol.Socks
        "ss" -> NodeProtocol.Shadowsocks
        "vmess" -> NodeProtocol.Vmess
        "vless" -> NodeProtocol.Vless
        "trojan" -> NodeProtocol.Trojan
        else -> NodeProtocol.Http
    }

    private fun xrayNode(item: JSONObject, name: String): NodeDefinition {
        val protocol = when (item.optString("protocol")) {
            "socks" -> NodeProtocol.Socks
            "shadowsocks" -> NodeProtocol.Shadowsocks
            "vmess" -> NodeProtocol.Vmess
            "vless" -> NodeProtocol.Vless
            "trojan" -> NodeProtocol.Trojan
            else -> NodeProtocol.Http
        }
        val settings = item.optJSONObject("settings") ?: JSONObject()
        val server = settings.optJSONArray("vnext")?.optJSONObject(0)
            ?: settings.optJSONArray("servers")?.optJSONObject(0)
            ?: JSONObject()
        val credential = server.optString("password").ifBlank {
            server.optJSONArray("users")?.optJSONObject(0)?.optString("id").orEmpty()
        }
        return NodeDefinition(name = name, protocol = protocol, server = server.optString("address"), port = server.optInt("port"), credential = credential.ifBlank { null })
    }

    private fun singBoxNode(item: JSONObject, name: String): NodeDefinition = NodeDefinition(
        name = name,
        protocol = when (item.optString("type")) {
            "socks" -> NodeProtocol.Socks
            "shadowsocks" -> NodeProtocol.Shadowsocks
            "vmess" -> NodeProtocol.Vmess
            "vless" -> NodeProtocol.Vless
            "trojan" -> NodeProtocol.Trojan
            "hysteria2" -> NodeProtocol.Hysteria2
            "anytls" -> NodeProtocol.AnyTls
            "wireguard" -> NodeProtocol.WireGuard
            else -> NodeProtocol.Http
        },
        server = item.optString("server"),
        port = item.optInt("server_port"),
        credential = item.optString("password").ifBlank { item.optString("uuid").ifBlank { null } },
    )

    private fun JSONArray?.toStringList(): List<String> = buildList {
        if (this@toStringList == null) return@buildList
        repeat(length()) { index -> optString(index).takeIf(String::isNotBlank)?.let(::add) }
    }
}
