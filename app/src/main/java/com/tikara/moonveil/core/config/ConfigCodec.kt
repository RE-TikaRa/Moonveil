package com.tikara.moonveil.core.config

import com.tikara.moonveil.core.model.CoreType
import org.json.JSONArray
import org.json.JSONObject

object ConfigCodec {
    fun encode(document: ConfigDocument): String = JSONObject()
        .put("id", document.id)
        .put("schemaVersion", document.schemaVersion)
        .put("name", document.name)
        .put("targetCore", document.targetCore.name)
        .put("revision", document.revision)
        .put("source", document.source?.let {
            JSONObject().put("location", it.location).put("core", document.targetCore.name)
                .put("intervalMinutes", it.intervalMinutes).put("userAgent", it.userAgent)
                .put("throughProxy", it.throughProxy).put("lastUpdatedAt", it.lastUpdatedAt)
                .put("identity", it.identity).put("upload", it.upload).put("download", it.download)
                .put("total", it.total).put("expiresAt", it.expiresAt).put("useServerInterval", it.useServerInterval)
        })
        .put("nativeSnapshotId", document.nativeSnapshotId)
        .put("files", JSONObject(document.files))
        .put("platformPolicy", encodePlatformPolicy(document.platformPolicy))
        .put("users", JSONArray(document.users.map(::encodeUser)))
        .put("inbounds", JSONArray(document.inbounds.map(::encodeInbound)))
        .put("nodes", JSONArray(document.nodes.map(::encodeNode)))
        .put("outbounds", JSONArray(document.outbounds.map(::encodeOutbound)))
        .put("routeRules", JSONArray(document.routeRules.map(::encodeRule)))
        .put("dns", encodeDns(document.dns))
        .put("providers", JSONArray(document.providers.map(::encodeProvider)))
        .put("geoResources", JSONArray(document.geoResources.map(::encodeGeo)))
        .put("merges", JSONArray(document.merges.map(::encodeMerge)))
        .put("scripts", JSONArray(document.scripts.map(::encodeScript)))
        .put("acknowledgedCapabilities", JSONArray(document.acknowledgedCapabilities.toList()))
        .put("extensions", encodeExtensions(document.extensions))
        .toString()

    fun decode(raw: String): ConfigDocument {
        checkJsonDepth(raw)
        val root = JSONObject(raw)
        require(root.getInt("schemaVersion") == CURRENT_CONFIG_SCHEMA) { "无法读取配置版本" }
        val known = setOf(
            "id", "schemaVersion", "name", "targetCore", "revision", "source", "nativeSnapshotId", "files",
            "platformPolicy", "users", "inbounds", "nodes", "outbounds", "routeRules", "dns",
            "providers", "geoResources", "merges", "scripts", "acknowledgedCapabilities", "extensions",
        )
        root.keys().forEach { require(it in known) { "未知配置字段 · $it" } }
        return ConfigDocument(
            id = root.getString("id"),
            schemaVersion = root.optInt("schemaVersion", CURRENT_CONFIG_SCHEMA),
            name = root.optString("name", "Moonveil"),
            targetCore = CoreType.valueOf(root.getString("targetCore")),
            source = root.optJSONObject("source")?.let {
                require(it.getString("core") == root.getString("targetCore")) { "订阅与配置的核心不一致" }
                ConfigSource(
                    it.getString("location"),
                    it.optLong("intervalMinutes"), it.optString("userAgent"), it.optBoolean("throughProxy"),
                    it.optLong("lastUpdatedAt").takeIf { time -> time > 0 },
                    identity = it.string("identity"),
                    upload = it.optLong("upload", -1).takeIf { bytes -> bytes >= 0 },
                    download = it.optLong("download", -1).takeIf { bytes -> bytes >= 0 },
                    total = it.optLong("total").takeIf { bytes -> bytes > 0 },
                    expiresAt = it.optLong("expiresAt").takeIf { time -> time > 0 },
                    useServerInterval = it.optBoolean("useServerInterval", true),
                )
            },
            nativeSnapshotId = root.optString("nativeSnapshotId").ifBlank { null },
            files = root.optJSONObject("files").toStringMap(),
            revision = root.optLong("revision", 0),
            platformPolicy = decodePlatformPolicy(root.optJSONObject("platformPolicy")),
            users = decodeArray(root.optJSONArray("users"), ::decodeUser),
            inbounds = decodeArray(root.optJSONArray("inbounds"), ::decodeInbound),
            nodes = decodeArray(root.optJSONArray("nodes"), ::decodeNode),
            outbounds = decodeArray(root.optJSONArray("outbounds"), ::decodeOutbound),
            routeRules = decodeArray(root.optJSONArray("routeRules"), ::decodeRule),
            dns = decodeDns(root.optJSONObject("dns")),
            providers = decodeArray(root.optJSONArray("providers"), ::decodeProvider),
            geoResources = decodeArray(root.optJSONArray("geoResources"), ::decodeGeo),
            merges = decodeArray(root.optJSONArray("merges"), ::decodeMerge),
            scripts = decodeArray(root.optJSONArray("scripts"), ::decodeScript),
            acknowledgedCapabilities = root.optJSONArray("acknowledgedCapabilities").toStringSet(),
            extensions = decodeExtensions(root.optJSONObject("extensions")),
        )
    }

    private fun encodePlatformPolicy(value: PlatformNetworkPolicy) = JSONObject()
        .put("allowedApplications", JSONArray(value.allowedApplications.toList()))
        .put("disallowedApplications", JSONArray(value.disallowedApplications.toList()))
        .put("localNetworkBypass", value.localNetworkBypass)
        .put("ipv4Enabled", value.ipv4Enabled)
        .put("ipv6Enabled", value.ipv6Enabled)
        .put("tunStack", value.tunStack).put("dnsHijacking", value.dnsHijacking)
        .put("allowBypass", value.allowBypass).put("systemProxy", value.systemProxy)

    private fun decodePlatformPolicy(value: JSONObject?) = PlatformNetworkPolicy(
        allowedApplications = value?.optJSONArray("allowedApplications").toStringSet(),
        disallowedApplications = value?.optJSONArray("disallowedApplications").toStringSet(),
        localNetworkBypass = value?.optBoolean("localNetworkBypass", false) ?: false,
        ipv4Enabled = value?.optBoolean("ipv4Enabled", true) ?: true,
        ipv6Enabled = value?.optBoolean("ipv6Enabled", true) ?: true,
        tunStack = value?.optString("tunStack", "gvisor") ?: "gvisor",
        dnsHijacking = value?.optBoolean("dnsHijacking", true) ?: true,
        allowBypass = value?.optBoolean("allowBypass", false) ?: false,
        systemProxy = value?.optBoolean("systemProxy", false) ?: false,
    )

    private fun encodeUser(value: UserIdentity) = JSONObject()
        .put("id", value.id).put("name", value.name)
        .put("credential", value.credential).put("packages", JSONArray(value.packages.toList()))

    private fun decodeUser(value: JSONObject) = UserIdentity(
        id = value.getString("id"), name = value.optString("name"),
        credential = value.optString("credential").ifBlank { null },
        packages = value.optJSONArray("packages").toStringSet(),
    )

    private fun encodeInbound(value: InboundDefinition) = JSONObject()
        .put("id", value.id).put("name", value.name).put("type", value.type.name)
        .put("listenHost", value.listenHost).put("port", value.port)
        .put("userIds", JSONArray(value.userIds)).put("routeRulesEnabled", value.routeRulesEnabled)
        .put("extensions", encodeExtensions(value.extensions))

    private fun decodeInbound(value: JSONObject) = InboundDefinition(
        id = value.getString("id"), name = value.optString("name"),
        type = InboundType.valueOf(value.optString("type", InboundType.Tun.name)),
        listenHost = value.optString("listenHost", "127.0.0.1"), port = value.optInt("port", 0),
        userIds = value.optJSONArray("userIds").toStringList(),
        routeRulesEnabled = value.optBoolean("routeRulesEnabled", true),
        extensions = decodeExtensions(value.optJSONObject("extensions")),
    )

    private fun encodeNode(value: NodeDefinition) = JSONObject()
        .put("id", value.id).put("name", value.name).put("protocol", value.protocol.name)
        .put("server", value.server).put("port", value.port).put("credential", value.credential)
        .put("username", value.username).put("cipher", value.cipher).put("flow", value.flow)
        .put("wireGuard", value.wireGuard?.let {
            JSONObject().put("addresses", JSONArray(it.addresses)).put("publicKey", it.publicKey)
                .put("preSharedKey", it.preSharedKey).put("allowedIps", JSONArray(it.allowedIps))
                .put("mtu", it.mtu).put("keepAlive", it.keepAlive).put("reserved", JSONArray(it.reserved))
        })
        .put("tls", value.tls?.let(::encodeTls)).put("transport", encodeTransport(value.transport))
        .put("extensions", encodeExtensions(value.extensions))

    private fun decodeNode(value: JSONObject) = NodeDefinition(
        id = value.getString("id"), name = value.optString("name"),
        protocol = NodeProtocol.valueOf(value.getString("protocol")),
        username = value.optString("username").ifBlank { null },
        cipher = value.optString("cipher").ifBlank { null },
        flow = value.optString("flow").ifBlank { null },
        server = value.optString("server"), port = value.optInt("port", 0),
        credential = value.optString("credential").ifBlank { null },
        wireGuard = value.optJSONObject("wireGuard")?.let {
            WireGuardOptions(it.getJSONArray("addresses").toStringList(), it.getString("publicKey"),
                it.optString("preSharedKey").ifBlank { null },
                it.optJSONArray("allowedIps")?.toStringList() ?: listOf("0.0.0.0/0", "::/0"),
                it.optInt("mtu", 1420), it.optInt("keepAlive"),
                it.optJSONArray("reserved")?.let { bytes -> List(bytes.length()) { i -> bytes.getInt(i) } }.orEmpty())
        },
        tls = value.optJSONObject("tls")?.let(::decodeTls),
        transport = decodeTransport(value.optJSONObject("transport")),
        extensions = decodeExtensions(value.optJSONObject("extensions")),
    )

    private fun encodeTls(value: TlsOptions) = JSONObject()
        .put("enabled", value.enabled).put("serverName", value.serverName)
        .put("allowInsecure", value.allowInsecure).put("realityPublicKey", value.realityPublicKey)
        .put("realityShortId", value.realityShortId).put("fingerprint", value.fingerprint)
        .put("echConfig", value.echConfig)

    private fun decodeTls(value: JSONObject) = TlsOptions(
        enabled = value.optBoolean("enabled"), serverName = value.optString("serverName").ifBlank { null },
        allowInsecure = value.optBoolean("allowInsecure"),
        realityPublicKey = value.optString("realityPublicKey").ifBlank { null },
        realityShortId = value.optString("realityShortId").ifBlank { null },
        fingerprint = value.optString("fingerprint").ifBlank { null },
        echConfig = value.optString("echConfig").ifBlank { null },
    )

    private fun encodeTransport(value: TransportOptions) = JSONObject()
        .put("type", value.type).put("path", value.path).put("host", value.host).put("serviceName", value.serviceName)

    private fun decodeTransport(value: JSONObject?) = TransportOptions(
        type = value?.optString("type", "tcp") ?: "tcp",
        path = value?.optString("path").ifBlankToNull(), host = value?.optString("host").ifBlankToNull(),
        serviceName = value?.optString("serviceName").ifBlankToNull(),
    )

    private fun encodeOutbound(value: OutboundDefinition): JSONObject = when (value) {
        is OutboundDefinition.Direct -> JSONObject().put("type", "direct").put("id", value.id).put("name", value.name)
        is OutboundDefinition.Block -> JSONObject().put("type", "block").put("id", value.id).put("name", value.name)
        is OutboundDefinition.Dns -> JSONObject().put("type", "dns").put("id", value.id).put("name", value.name)
        is OutboundDefinition.Proxy -> JSONObject().put("type", "proxy").put("id", value.id).put("name", value.name).put("nodeId", value.nodeId)
        is OutboundDefinition.Chain -> JSONObject().put("type", "chain").put("id", value.id).put("name", value.name).put("memberOutboundIds", JSONArray(value.memberOutboundIds))
        is OutboundDefinition.Group -> JSONObject().put("type", "group").put("id", value.id).put("name", value.name).put("groupType", value.type.name).put("memberOutboundIds", JSONArray(value.memberOutboundIds)).put("testUrl", value.testUrl)
            .put("providerIds", JSONArray(value.providerIds))
    }

    private fun decodeOutbound(value: JSONObject): OutboundDefinition {
        val id = value.getString("id")
        val name = value.optString("name")
        return when (value.optString("type")) {
            "direct" -> OutboundDefinition.Direct(id, name)
            "block" -> OutboundDefinition.Block(id, name)
            "dns" -> OutboundDefinition.Dns(id, name)
            "proxy" -> OutboundDefinition.Proxy(id, name, value.optString("nodeId"))
            "chain" -> OutboundDefinition.Chain(id, name, value.optJSONArray("memberOutboundIds").toStringList())
            "group" -> OutboundDefinition.Group(
                id, name, GroupType.valueOf(value.getString("groupType")),
                value.optJSONArray("memberOutboundIds").toStringList(),
                value.optString("testUrl").ifBlank { null },
                value.optJSONArray("providerIds").toStringList(),
            )
            else -> error("未知出站类型 · $name")
        }
    }

    private fun encodeRule(value: RouteRule): JSONObject = JSONObject()
        .put("id", value.id).put("name", value.name).put("condition", encodeCondition(value.condition))
        .put("action", encodeAction(value.action)).put("children", JSONArray(value.children.map { child -> encodeRule(child) }))

    private fun decodeRule(value: JSONObject): RouteRule = RouteRule(
        id = value.getString("id"), name = value.optString("name"),
        condition = decodeCondition(value.getJSONObject("condition")),
        action = decodeAction(value.getJSONObject("action")),
        children = decodeArray(value.optJSONArray("children")) { child -> decodeRule(child) },
    )

    internal fun encodeCondition(value: RouteCondition): JSONObject = when (value) {
        RouteCondition.Always -> JSONObject().put("type", "always")
        is RouteCondition.All -> JSONObject().put("type", "all").put("children", JSONArray(value.children.map(::encodeCondition)))
        is RouteCondition.Any -> JSONObject().put("type", "any").put("children", JSONArray(value.children.map(::encodeCondition)))
        is RouteCondition.Inbound -> JSONObject().put("type", "inbound").put("value", value.inboundId)
        is RouteCondition.User -> JSONObject().put("type", "user").put("value", value.userId)
        is RouteCondition.Package -> JSONObject().put("type", "package").put("value", value.packageName)
        is RouteCondition.ProcessPath -> JSONObject().put("type", "processPath").put("value", value.path)
        is RouteCondition.Domain -> JSONObject().put("type", "domain").put("value", value.value)
        is RouteCondition.DomainSuffix -> JSONObject().put("type", "domainSuffix").put("value", value.value)
        is RouteCondition.DomainKeyword -> JSONObject().put("type", "domainKeyword").put("value", value.value)
        is RouteCondition.DomainRegex -> JSONObject().put("type", "domainRegex").put("value", value.value)
        is RouteCondition.Network -> JSONObject().put("type", "network").put("value", value.value)
        is RouteCondition.RuleSet -> JSONObject().put("type", "ruleSet").put("value", value.providerId)
        is RouteCondition.GeoIp -> JSONObject().put("type", "geoIp").put("value", value.value)
        is RouteCondition.GeoSite -> JSONObject().put("type", "geoSite").put("value", value.value)
        is RouteCondition.IpCidr -> JSONObject().put("type", "ipCidr").put("value", value.value)
        is RouteCondition.Port -> JSONObject().put("type", "port").put("start", value.start).put("end", value.end)
        is RouteCondition.Protocol -> JSONObject().put("type", "protocol").put("value", value.value)
    }

    internal fun decodeCondition(value: JSONObject?): RouteCondition {
        if (value == null) return RouteCondition.Always
        return when (value.optString("type")) {
            "all" -> RouteCondition.All(decodeArray(value.optJSONArray("children"), ::decodeCondition))
            "any" -> RouteCondition.Any(decodeArray(value.optJSONArray("children"), ::decodeCondition))
            "inbound" -> RouteCondition.Inbound(value.optString("value"))
            "user" -> RouteCondition.User(value.optString("value"))
            "package" -> RouteCondition.Package(value.optString("value"))
            "processPath" -> RouteCondition.ProcessPath(value.optString("value"))
            "domain" -> RouteCondition.Domain(value.optString("value"))
            "domainSuffix" -> RouteCondition.DomainSuffix(value.optString("value"))
            "ipCidr" -> RouteCondition.IpCidr(value.optString("value"))
            "port" -> RouteCondition.Port(value.optInt("start"), value.optInt("end", value.optInt("start")))
            "protocol" -> RouteCondition.Protocol(value.optString("value"))
            "always" -> RouteCondition.Always
            "domainKeyword" -> RouteCondition.DomainKeyword(value.getString("value"))
            "domainRegex" -> RouteCondition.DomainRegex(value.getString("value"))
            "network" -> RouteCondition.Network(value.getString("value"))
            "ruleSet" -> RouteCondition.RuleSet(value.getString("value"))
            "geoIp" -> RouteCondition.GeoIp(value.getString("value"))
            "geoSite" -> RouteCondition.GeoSite(value.getString("value"))
            else -> error("未知规则条件 · ${value.optString("type")}")
        }
    }

    private fun encodeAction(value: RouteAction) = when (value) {
        is RouteAction.Outbound -> JSONObject().put("type", "outbound").put("value", value.outboundId)
        RouteAction.Direct -> JSONObject().put("type", "direct")
        RouteAction.Block -> JSONObject().put("type", "block")
        is RouteAction.Dns -> JSONObject().put("type", "dns").put("value", value.dnsId)
    }

    private fun decodeAction(value: JSONObject?): RouteAction = when (value?.optString("type")) {
        "outbound" -> RouteAction.Outbound(value.optString("value"))
        "block" -> RouteAction.Block
        "dns" -> RouteAction.Dns(value.optString("value"))
        "direct" -> RouteAction.Direct
        else -> error("未知规则动作 · ${value?.optString("type")}")
    }

    private fun encodeDns(value: DnsDefinition) = JSONObject()
        .put("servers", JSONArray(value.servers.map { JSONObject().put("id", it.id).put("name", it.name).put("address", it.address).put("outboundId", it.outboundId) }))
        .put("rules", JSONArray(value.rules.map { JSONObject().put("id", it.id).put("condition", encodeCondition(it.condition)).put("serverId", it.serverId) }))
        .put("fakeIpEnabled", value.fakeIpEnabled).put("fakeIpRange", value.fakeIpRange)
        .put("hosts", JSONObject(value.hosts)).put("fallback", JSONArray(value.fallback))

    private fun decodeDns(value: JSONObject?): DnsDefinition {
        val servers = decodeArray(value?.optJSONArray("servers")) { item -> DnsServer(item.getString("id"), item.optString("name"), item.optString("address"), item.optString("outboundId").ifBlank { null }) }
        val rules = decodeArray(value?.optJSONArray("rules")) { item -> DnsRule(item.getString("id"), decodeCondition(item.optJSONObject("condition")), item.optString("serverId")) }
        return DnsDefinition(
            servers, rules, value?.optBoolean("fakeIpEnabled") ?: false,
            value?.optString("fakeIpRange", "198.18.0.0/16") ?: "198.18.0.0/16",
            value?.optJSONObject("hosts").toStringMap(), value?.optJSONArray("fallback").toStringList(),
        )
    }

    private fun encodeProvider(value: ProviderResourceDefinition) = JSONObject().put("id", value.id).put("name", value.name).put("type", value.type).put("url", value.url).put("updateIntervalMinutes", value.updateIntervalMinutes).put("headers", JSONObject(value.headers))
        .put("format", value.format).put("behavior", value.behavior)
    private fun decodeProvider(value: JSONObject) = ProviderResourceDefinition(value.getString("id"), value.optString("name"), value.optString("type"), value.optString("url"), value.optLong("updateIntervalMinutes"), value.optJSONObject("headers").toStringMap(),
        value.optString("format", "yaml"), value.optString("behavior", "classical"),
    )
    private fun encodeGeo(value: GeoResourceDefinition) = JSONObject().put("id", value.id).put("name", value.name).put("type", value.type).put("url", value.url)
    private fun decodeGeo(value: JSONObject) = GeoResourceDefinition(value.getString("id"), value.optString("name"), value.optString("type"), value.optString("url"))
    private fun encodeMerge(value: ConfigMerge) = JSONObject().put("id", value.id).put("name", value.name).put("stage", value.stage.name).put("patchJson", value.patchJson).put("enabled", value.enabled)
    private fun decodeMerge(value: JSONObject) = ConfigMerge(value.getString("id"), value.optString("name"), MergeStage.valueOf(value.optString("stage", MergeStage.Profile.name)), value.optString("patchJson", "{}"), value.optBoolean("enabled", true))
    private fun encodeScript(value: ScriptDefinition) = JSONObject().put("id", value.id).put("name", value.name).put("stage", value.stage.name).put("source", value.source).put("enabled", value.enabled)
    private fun decodeScript(value: JSONObject) = ScriptDefinition(value.getString("id"), value.optString("name"), ScriptStage.valueOf(value.optString("stage", ScriptStage.Profile.name)), value.optString("source"), value.optBoolean("enabled", true))

    private fun encodeExtensions(value: CoreExtensions) = JSONObject().put("mihomo", JSONObject(value.mihomo)).put("xray", JSONObject(value.xray)).put("singBox", JSONObject(value.singBox))
    private fun decodeExtensions(value: JSONObject?) = CoreExtensions(value?.optJSONObject("mihomo").toStringMap(), value?.optJSONObject("xray").toStringMap(), value?.optJSONObject("singBox").toStringMap())

    private fun <T> decodeArray(value: JSONArray?, decode: (JSONObject) -> T): List<T> = buildList {
        if (value == null) return@buildList
        repeat(value.length()) { index -> add(decode(value.getJSONObject(index))) }
    }

    private fun JSONArray?.toStringList(): List<String> = buildList {
        if (this@toStringList == null) return@buildList
        repeat(length()) { index -> add(getString(index)) }
    }

    private fun JSONArray?.toStringSet(): Set<String> = toStringList().toSet()

    private fun JSONObject?.toStringMap(): Map<String, String> = buildMap {
        val jsonObject = this@toStringMap ?: return@buildMap
        jsonObject.keys().forEach { key -> put(key, jsonObject.opt(key)?.toString().orEmpty()) }
    }

    internal fun checkJsonDepth(raw: String) {
        var depth = 0
        var quoted = false
        var escaped = false
        for (char in raw) {
            when {
                escaped -> escaped = false
                quoted && char == '\\' -> escaped = true
                char == '"' -> quoted = !quoted
                !quoted && (char == '{' || char == '[') -> require(++depth <= 96) { "配置嵌套过深" }
                !quoted && (char == '}' || char == ']') -> depth--
            }
        }
    }

    private fun String?.ifBlankToNull(): String? = this?.ifBlank { null }
}
