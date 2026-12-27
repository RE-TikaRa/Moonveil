package com.tikara.moonveil.core.config

import com.tikara.moonveil.core.clash.NativeCore
import com.tikara.moonveil.core.model.CoreType
import java.util.Base64
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor

internal fun parseNativeConfig(raw: String, core: CoreType): JSONObject {
    val content = raw.removePrefix("\uFEFF").trim()
    require(!content.isAgeConfig()) { "请在编排页导入 age 加密配置" }
    if (linkScheme.containsMatchIn(content) || encodedList.matches(content)) {
        require(core == CoreType.Mihomo) { "节点订阅请选择 Mihomo，Xray 和 sing-box 需要原生 JSON 配置" }
        val links = if (':' in content) content else {
            val encoded = content.replace("\r", "").replace("\n", "").replace('-', '+').replace('_', '/')
            try {
                Base64.getDecoder().decode(encoded).decodeToString(throwOnInvalidSequence = true)
            } catch (_: IllegalArgumentException) {
                error("请检查订阅的 Base64 编码")
            }
        }
        return parseLinks(links)
    }
    if (core != CoreType.Mihomo || content.startsWith('{')) {
        ConfigCodec.checkJsonDepth(raw)
        return JSONObject(content)
    }
    val options = LoaderOptions().apply { isAllowDuplicateKeys = false }
    val root = Yaml(SafeConstructor(options)).load<Any?>(raw) as? Map<*, *> ?: error("YAML 顶层需要键值对")
    return JSONObject(root.mapKeys { it.key.toString() })
}

private val linkScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")
private val encodedList = Regex("[A-Za-z0-9_+/=\\r\\n-]+")

private fun parseLinks(content: String): JSONObject {
    val links = content.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    require(links.isNotEmpty() && links.all(linkScheme::containsMatchIn)) { "订阅中包含无效的节点链接" }
    val bytes = requireNotNull(NativeCore.convert(links.joinToString("\n").encodeToByteArray())) {
        "节点链接无效，请检查链接格式和协议"
    }
    val proxies = JSONArray(bytes.decodeToString())
    require(proxies.length() == links.size) {
        "共 ${links.size} 条节点链接，${links.size - proxies.length()} 条无法解析"
    }
    val names = List(proxies.length()) { i ->
        val proxy = proxies.getJSONObject(i)
        proxy.getString("name").ifBlank {
            val name = "${proxy.getString("type")} ${i + 1}"
            proxy.put("name", name)
            name
        }
    }
    val group = generateSequence("PROXY") { "$it+" }.first { it !in names }
    val selector = JSONObject().put("name", group).put("type", "select").put("proxies", JSONArray(names))
    return JSONObject().put("proxies", proxies).put("proxy-groups", JSONArray().put(selector))
        .put("rules", JSONArray().put("MATCH,$group"))
}

class RawConfigImporter {
    fun import(raw: String, coreType: CoreType, name: String): ConfigDocument =
        import(parseNativeConfig(raw, coreType), coreType, name)

    internal fun import(root: JSONObject, coreType: CoreType, name: String): ConfigDocument =
        NativeGraph(root, coreType).read(name).also { ConfigValidator.validate(it).requireValid() }
}

internal fun JSONObject.objects(key: String): List<JSONObject> {
    val array = optJSONArray(key) ?: return emptyList()
    return List(array.length()) { array.getJSONObject(it) }
}

internal fun JSONObject.values(key: String): List<String> = when (val value = opt(key)) {
    is JSONArray -> List(value.length()) { value.get(it).toString() }
    null, JSONObject.NULL -> emptyList()
    else -> listOf(value.toString())
}

internal fun JSONObject.string(key: String): String? = if (isNull(key)) null else optString(key).ifBlank { null }

private class NativeGraph(private val root: JSONObject, private val core: CoreType) {
    private val mihomo = core == CoreType.Mihomo
    private val xray = core == CoreType.Xray
    private val label = if (mihomo) "name" else "tag"
    private val kind = if (xray) "protocol" else "type"
    private val nodes = mutableListOf<NodeDefinition>()
    private val outbounds = mutableListOf<OutboundDefinition>()
    private val ids = linkedMapOf<String, String>()
    private val users = mutableListOf<UserIdentity>()
    private val listeners = mutableListOf<InboundDefinition>()
    private val providers = mutableListOf<ProviderResourceDefinition>()

    private fun id(name: String): String = requireNotNull(ids[name]) { "找不到出站 · $name" }

    fun read(name: String): ConfigDocument {
        root.checkNativeOptions(core)
        readListeners()
        readProviders()
        val endpoints = root.objects(if (mihomo) "proxies" else "outbounds") +
            if (core == CoreType.SingBox) root.objects("endpoints") else emptyList()
        val groups = when (core) {
            CoreType.Mihomo -> root.objects("proxy-groups")
            CoreType.Xray -> root.optJSONObject("routing")?.objects("balancers").orEmpty()
            CoreType.SingBox -> emptyList()
        }
        if (mihomo) {
            val direct = OutboundDefinition.Direct(name = "DIRECT")
            val block = OutboundDefinition.Block(name = "REJECT")
            outbounds.addAll(listOf(direct, block))
            ids[direct.name] = direct.id
            ids[block.name] = block.id
        }
        // Resolve names before members so forward references use the same IDs as backward ones.
        for (item in endpoints + groups) {
            val tag = item.getString(label)
            require(ids.put(tag, UUID.randomUUID().toString()) == null) { "出站名称重复 · $tag" }
        }
        for ((index, item) in endpoints.withIndex()) {
            val tag = item.getString(label)
            val type = item.getString(kind).lowercase()
            val path = if (mihomo) "proxies[$index]" else "outbounds[$index]"
            item.checkEndpoint(core, path, type)
            when (type) {
                "freedom", "direct" -> outbounds += if (xray && item.optJSONObject("settings")?.has("firewall") == true) {
                    OutboundDefinition.Block(id(tag), tag)
                } else OutboundDefinition.Direct(id(tag), tag)
                "blackhole", "block", "reject" -> outbounds += OutboundDefinition.Block(id(tag), tag)
                "dns" -> outbounds += OutboundDefinition.Dns(id(tag), tag)
                "selector", "urltest" -> group(item, tag, type, item.values("outbounds"))
                else -> addNode(item, tag, type, path)
            }
        }
        for (item in groups) {
            val tag = item.getString(label)
            if (xray) {
                val prefixes = item.values("selector")
                val members = endpoints.map { it.getString(label) }.filter { member -> prefixes.any { member.startsWith(it) } }
                group(item, tag, item.optJSONObject("strategy")?.optString("type")?.lowercase() ?: "random", members)
            } else group(item, tag, item.getString("type"), item.values("proxies"))
        }
        val routing = NativeRules(ids, listeners, users, providers)
        val rules = routing.read(root, core, endpoints.firstOrNull()?.string(label))
        val dns = readNativeDns(root, core, ids)
        val extensions = when (core) {
            CoreType.Mihomo -> CoreExtensions(mihomo = buildMap {
                root.string("log-level")?.let { put("log-level", it) }
                if (root.optBoolean("geodata-mode")) put("geodata-mode", "true")
                root.optJSONObject("sniffer")?.let { put("sniffer", it.optBoolean("enable").toString()) }
            })
            CoreType.Xray -> CoreExtensions(xray = buildMap {
                root.optJSONObject("routing")?.string("domainStrategy")?.let { put("domainStrategy", it) }
                root.optJSONObject("log")?.string("loglevel")?.let { put("loglevel", it) }
            })
            CoreType.SingBox -> CoreExtensions(singBox = buildMap {
                root.optJSONObject("log")?.string("level")?.let { put("log_level", it) }
            })
        }
        return ConfigDocument(name = name, targetCore = core, users = users, inbounds = listeners,
            nodes = nodes, outbounds = outbounds, routeRules = rules, dns = dns, providers = providers, extensions = extensions)
    }

    private fun readListeners() {
        fun user(name: String, password: String): String {
            val previous = users.find { it.name == name }
            if (previous == null) return UserIdentity(name = name, credential = password).also(users::add).id
            require(previous.credential == password) { "不同入站使用同名账户和不同密码 · $name" }
            return previous.id
        }
        val defaults = if (mihomo) root.values("authentication").map {
            require(':' in it) { "入站账户缺少密码" }
            user(it.substringBefore(':'), it.substringAfter(':'))
        } else emptyList()
        if (mihomo) {
            for ((key, type) in listOf("mixed-port" to InboundType.Mixed, "port" to InboundType.Http, "socks-port" to InboundType.Socks)) {
                val port = root.optInt(key)
                if (port > 0) {
                    val bind = if (root.optBoolean("allow-lan")) root.optString("bind-address", "*") else "127.0.0.1"
                    listeners += InboundDefinition(name = key, type = type, port = port,
                        listenHost = if (bind == "*") "0.0.0.0" else bind, userIds = defaults)
                }
            }
        }
        val fieldName = if (mihomo) "listeners" else "inbounds"
        for ((index, item) in root.objects(fieldName).withIndex()) {
            val path = "$fieldName[$index]"
            val type = InboundType.entries.firstOrNull { it.name.equals(item.getString(kind), true) }
                ?: error("无法转换入站 · ${item.getString(kind)}")
            val settings = if (xray) item.optJSONObject("settings") ?: JSONObject() else item
            when (core) {
                CoreType.Mihomo -> item.requireFields(path, "type", "name", "listen", "port", "udp", "users")
                CoreType.Xray -> {
                    item.requireFields(path, "protocol", "tag", "listen", "port", "settings", "sniffing")
                    if (type == InboundType.Tun) settings.requireFields("$path.settings", "name", "mtu")
                    else settings.requireFields("$path.settings", "auth", "udp", "users", "accounts")
                    val sniffing = item.optJSONObject("sniffing")
                    if (sniffing != null) {
                        sniffing.requireFields("$path.sniffing", "enabled", "destOverride", "routeOnly")
                        require(sniffing.optBoolean("enabled") && sniffing.optBoolean("routeOnly") &&
                            sniffing.values("destOverride").toSet() == setOf("http", "tls", "quic")
                        ) { "$path.sniffing · 自定义嗅探策略需要保留原文" }
                    }
                }
                CoreType.SingBox -> if (type == InboundType.Tun) {
                    item.requireFields(path, "type", "tag", "address", "mtu", "stack", "auto_route", "dns_mode")
                } else item.requireFields(path, "type", "tag", "listen", "listen_port", "users")
            }
            val field = if (xray && settings.has("accounts")) "accounts" else "users"
            val auth = when {
                mihomo && !settings.has(field) -> defaults
                xray && type != InboundType.Http && settings.string("auth") != "password" -> {
                    require(settings.objects(field).isEmpty()) { "$path.settings.auth · 配置了账户但未启用密码认证" }
                    emptyList()
                }
                else -> settings.objects(field).map {
                    val name = if (xray) "user" else "username"
                    val password = if (xray) "pass" else "password"
                    it.requireFields("$path.$field", name, password)
                    user(it.getString(name), it.getString(password))
                }
            }
            if (xray && settings.string("auth") == "password") require(auth.isNotEmpty()) { "入站缺少密码账户" }
            listeners += InboundDefinition(name = item.string(label) ?: "入站 ${listeners.size + 1}",
                type = type, listenHost = item.optString("listen", "127.0.0.1"),
                port = item.optInt(if (core == CoreType.SingBox) "listen_port" else "port"), userIds = auth)
        }
    }

    private fun readProviders() {
        for (type in listOf("proxy", "rule")) {
            val table = root.optJSONObject("$type-providers") ?: continue
            for (key in table.keys()) {
                val p = table.getJSONObject(key)
                p.requireFields("$type-providers.$key", "type", "url", "path", "header", "interval", "format", "behavior")
                require(p.optLong("interval") % 60 == 0L) { "$type-providers.$key.interval · 更新间隔需要整分钟" }
                require(p.optString("type") == "http") { "需要保留本地或内联资源原文 · $key" }
                val headers = p.optJSONObject("header") ?: JSONObject()
                providers += ProviderResourceDefinition(name = key, type = type, url = p.getString("url"),
                    updateIntervalMinutes = p.optLong("interval") / 60, format = p.optString("format", "yaml"),
                    behavior = p.optString("behavior", "classical"),
                    headers = headers.keys().asSequence().associateWith { headers.values(it).single() })
            }
        }
        for (item in root.optJSONObject("route")?.objects("rule_set").orEmpty()) {
            item.requireFields("route.rule_set", "type", "tag", "format", "url", "update_interval", "path")
            require(item.optString("type") == "remote") { "本地规则集需要保留原文" }
            val url = item.getString("url")
            val format = item.string("format") ?: if (url.endsWith(".json")) "source" else "binary"
            val minutes = item.string("update_interval")?.let {
                val interval = kotlin.time.Duration.parse(it)
                require(interval.inWholeMilliseconds % 60_000 == 0L) { "route.rule_set.update_interval · 更新间隔需要整分钟" }
                interval.inWholeMinutes
            } ?: 0
            providers += ProviderResourceDefinition(name = item.getString("tag"), type = "rule", url = url,
                updateIntervalMinutes = minutes, format = format)
        }
    }

    private fun group(item: JSONObject, tag: String, type: String, members: List<String>) {
        val mode = when (type) {
            "select", "selector", "random" -> GroupType.Selector
            "url-test", "urltest", "leastping" -> GroupType.UrlTest
            "load-balance", "roundrobin" -> GroupType.LoadBalance
            "fallback" -> GroupType.Fallback
            "relay" -> GroupType.Relay
            else -> error("无法转换代理组 · $type")
        }
        val url = item.string("url") ?: root.optJSONObject("observatory")?.string("probeURL")?.takeIf { mode == GroupType.UrlTest }
        outbounds += OutboundDefinition.Group(id(tag), tag, mode, members.map(::id), url,
            item.values("use").map { key -> providers.first { it.name == key && it.type == "proxy" }.id })
    }

    private fun addNode(item: JSONObject, tag: String, type: String, path: String) {
        val protocol = when (type) {
            "ss" -> NodeProtocol.Shadowsocks
            "socks5" -> NodeProtocol.Socks
            "hysteria" -> {
                require(xray && item.getJSONObject("settings").optInt("version") == 2) { "$path · 仅支持 Hysteria 2" }
                NodeProtocol.Hysteria2
            }
            else -> NodeProtocol.entries.firstOrNull { it.name.equals(type, true) } ?: error("无法转换节点 · $type")
        }
        val settings = if (xray) item.getJSONObject("settings") else item
        val stream = item.optJSONObject("streamSettings") ?: JSONObject()
        val transport = transport(item, stream, path)
        val tls = tls(item, stream, protocol)
        val wireGuard = protocol == NodeProtocol.WireGuard
        val peer = if (wireGuard) {
            val peers = settings.objects("peers")
            require(peers.size <= 1) { "多个 WireGuard 对端请保留原文" }
            peers.singleOrNull() ?: settings
        } else null
        val endpoint = if (xray) peer?.getString("endpoint") else null
        val credential = when (protocol) {
            NodeProtocol.WireGuard -> settings.getString(when (core) {
                CoreType.Mihomo -> "private-key"
                CoreType.Xray -> "secretKey"
                CoreType.SingBox -> "private_key"
            })
            NodeProtocol.Vless, NodeProtocol.Vmess -> settings.getString(if (xray) "id" else "uuid")
            NodeProtocol.Socks, NodeProtocol.Http -> settings.string(if (xray) "pass" else "password")
            NodeProtocol.Hysteria2 -> if (xray) stream.getJSONObject("hysteriaSettings").getString("auth") else settings.getString("password")
            else -> settings.string("password")
        }
        val cipher = when (protocol) {
            NodeProtocol.Shadowsocks -> settings.string(if (mihomo) "cipher" else "method")
            NodeProtocol.Vmess -> settings.string(if (mihomo) "cipher" else "security")
            else -> null
        }
        val socket = stream.optJSONObject("sockopt")
        val extensions = CoreExtensions(
            mihomo = if (mihomo && item.has("udp")) mapOf("udp" to item.getBoolean("udp").toString()) else emptyMap(),
            xray = if (socket?.has("tcpFastOpen") == true) mapOf("tcpFastOpen" to socket.getBoolean("tcpFastOpen").toString()) else emptyMap(),
            singBox = if (item.has("tcp_fast_open")) mapOf("tcp_fast_open" to item.getBoolean("tcp_fast_open").toString()) else emptyMap(),
        )
        val node = NodeDefinition(name = tag, protocol = protocol,
            server = when {
                endpoint != null -> endpoint.substringBeforeLast(':').removeSurrounding("[", "]")
                peer != null -> peer.getString(if (mihomo) "server" else "address")
                else -> settings.getString(if (xray) "address" else "server")
            },
            port = endpoint?.substringAfterLast(':')?.toInt() ?: peer?.getInt("port")
                ?: settings.getInt(if (core == CoreType.SingBox) "server_port" else "port"),
            wireGuard = peer?.let { readPeer(settings, it) },
            credential = credential, username = settings.string(if (xray) "user" else "username"),
            flow = settings.string("flow"), cipher = cipher, tls = tls, transport = transport, extensions = extensions)
        nodes += node
        val via = when (core) {
            CoreType.Xray -> socket?.string("dialerProxy")
            CoreType.SingBox -> item.string("detour")
            CoreType.Mihomo -> item.string("dialer-proxy")
        }
        if (via == null) {
            outbounds += OutboundDefinition.Proxy(id(tag), tag, node.id)
        } else {
            val exit = OutboundDefinition.Proxy(name = "$tag · 出口", nodeId = node.id)
            outbounds += exit
            outbounds += OutboundDefinition.Chain(id(tag), tag, listOf(id(via), exit.id))
        }
    }

    private fun readPeer(settings: JSONObject, peer: JSONObject): WireGuardOptions {
        val addresses = if (mihomo) listOfNotNull(settings.string("ip"), settings.string("ipv6")) else settings.values("address")
        fun key(dash: String, camel: String) = when (core) {
            CoreType.Mihomo -> dash
            CoreType.Xray -> camel
            CoreType.SingBox -> dash.replace('-', '_')
        }
        val allowed = peer.values(key("allowed-ips", "allowedIPs"))
        return WireGuardOptions(
            addresses = addresses.map { if ('/' in it) it else it + if (':' in it) "/128" else "/32" },
            publicKey = peer.getString(key("public-key", "publicKey")),
            preSharedKey = peer.string(key("pre-shared-key", "preSharedKey")),
            allowedIps = allowed.ifEmpty { listOf("0.0.0.0/0", "::/0") },
            mtu = settings.optInt("mtu", 1420),
            keepAlive = when (core) {
                CoreType.Mihomo -> settings.optInt("persistent-keepalive")
                CoreType.Xray -> peer.optInt("keepAlive")
                CoreType.SingBox -> peer.optInt("persistent_keepalive_interval")
            },
            reserved = (if (xray) settings else peer).optJSONArray("reserved")?.let { bytes ->
                List(bytes.length()) { bytes.getInt(it) }
            }.orEmpty(),
        )
    }

    private fun transport(item: JSONObject, stream: JSONObject, path: String): TransportOptions {
        val box = item.optJSONObject("transport")
        val network = when (core) {
            CoreType.Mihomo -> item.string("network")
            CoreType.Xray -> stream.string("network")
            CoreType.SingBox -> box?.string("type")
        }?.lowercase()
        if (network == null || network in setOf("tcp", "raw", "hysteria")) return TransportOptions()
        val options = when (core) {
            CoreType.Mihomo -> item.optJSONObject("$network-opts")
            CoreType.Xray -> stream.optJSONObject("${network}Settings")
            CoreType.SingBox -> box
        } ?: JSONObject()
        when (network) {
            "ws", "websocket", "httpupgrade" -> options.requireFields("$path.$network", "type", "path", "host", "headers")
            "grpc" -> options.requireFields("$path.grpc", "type", "grpc-service-name", "serviceName", "service_name")
            else -> error("$path · 无法转换传输方式 $network")
        }
        val headers = options.optJSONObject("headers")
        headers?.requireFields("$path.$network.headers", "Host", "host")
        val hosts = options.values("host") + headers?.values("Host").orEmpty() + headers?.values("host").orEmpty()
        require(hosts.distinct().size <= 1) { "$path.$network · 多个 Host 需要保留原文" }
        return TransportOptions(network, options.string("path"),
            hosts.firstOrNull(),
            options.string("grpc-service-name") ?: options.string("serviceName") ?: options.string("service_name"))
    }

    private fun tls(item: JSONObject, stream: JSONObject, protocol: NodeProtocol): TlsOptions? {
        val options = when (core) {
            CoreType.Mihomo -> item.takeIf { it.optBoolean("tls") ||
                protocol in setOf(NodeProtocol.Trojan, NodeProtocol.AnyTls, NodeProtocol.Hysteria2) }
            CoreType.Xray -> when (stream.string("security")) {
                "tls" -> stream.optJSONObject("tlsSettings") ?: JSONObject()
                "reality" -> stream.getJSONObject("realitySettings")
                else -> null
            }
            CoreType.SingBox -> item.optJSONObject("tls")?.takeIf { it.optBoolean("enabled") }
        } ?: return null
        val reality = when (core) {
            CoreType.Mihomo -> options.optJSONObject("reality-opts")
            CoreType.Xray -> options.takeIf { stream.string("security") == "reality" }
            CoreType.SingBox -> options.optJSONObject("reality")?.takeIf { it.optBoolean("enabled") }
        }
        return TlsOptions(
            enabled = true,
            serverName = options.string("servername") ?: options.string("sni") ?: options.string("serverName") ?: options.string("server_name"),
            allowInsecure = options.optBoolean("skip-cert-verify") || options.optBoolean("insecure"),
            realityPublicKey = reality?.string("public-key") ?: reality?.string("password") ?: reality?.string("public_key"),
            realityShortId = reality?.string("short-id") ?: reality?.string("shortId") ?: reality?.string("short_id"),
            echConfig = when (core) {
                CoreType.Mihomo -> options.optJSONObject("ech-opts")?.takeIf { it.optBoolean("enable") }?.getString("config")
                CoreType.Xray -> options.string("echConfigList")
                CoreType.SingBox -> options.optJSONObject("ech")?.takeIf { it.optBoolean("enabled") }?.let { ech ->
                    ech.values("config").joinToString("\n").lineSequence().filterNot { it.startsWith("-----") }
                        .joinToString("").also { require(it.isNotBlank()) { "动态 ECH 配置请保留原文" } }
                }
            },
            fingerprint = when (core) {
                CoreType.Xray -> options.string("fingerprint")
                CoreType.Mihomo -> options.string("client-fingerprint")
                CoreType.SingBox -> options.optJSONObject("utls")?.takeIf { it.optBoolean("enabled") }?.string("fingerprint")
            },
        )
    }
}
