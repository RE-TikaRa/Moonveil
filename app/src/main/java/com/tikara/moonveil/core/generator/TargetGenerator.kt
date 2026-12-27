package com.tikara.moonveil.core.generator

import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigIssue
import com.tikara.moonveil.core.config.ConfigValidationResult
import com.tikara.moonveil.core.config.ConfigValidator
import com.tikara.moonveil.core.config.GroupType
import com.tikara.moonveil.core.config.InboundType
import com.tikara.moonveil.core.config.NodeProtocol
import com.tikara.moonveil.core.config.OutboundDefinition
import com.tikara.moonveil.core.config.RouteAction
import com.tikara.moonveil.core.config.RouteCondition
import com.tikara.moonveil.core.config.chainMembers
import com.tikara.moonveil.core.model.CoreType
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

abstract class TargetGenerator(final override val coreType: CoreType) : CoreConfigGenerator {
    private val mihomo = coreType == CoreType.Mihomo
    private val xray = coreType == CoreType.Xray
    private val singBox = coreType == CoreType.SingBox

    final override val capabilities = buildList {
        add(CoreCapability("outbounds.chain", SupportLevel.Full))
        add(CoreCapability("platformNetworkPolicy", SupportLevel.Full))
        for (group in GroupType.entries) {
            val path = group.capability()
            add(when {
                group == GroupType.Relay -> CoreCapability(path, SupportLevel.Full)
                xray && group == GroupType.Selector -> CoreCapability(path, SupportLevel.Partial, "使用 Balancer，切换只作用于新连接")
                xray && group == GroupType.UrlTest -> CoreCapability(path, SupportLevel.Partial, "由 Observatory 定时探测，选择最低延迟成员")
                xray && group == GroupType.LoadBalance -> CoreCapability(path, SupportLevel.Partial, "Xray 使用轮询分配连接")
                !mihomo && group == GroupType.Fallback -> CoreCapability(path, SupportLevel.Unsupported, "无法保持按顺序故障转移")
                singBox && group == GroupType.LoadBalance -> CoreCapability(path, SupportLevel.Unsupported, "没有等价的负载均衡组")
                else -> CoreCapability(path, SupportLevel.Full)
            })
        }
    }

    private fun GroupType.capability() = "outbounds.group.${name.replaceFirstChar(Char::lowercase)}"

    final override fun validate(document: ConfigDocument, context: GenerationContext): ConfigValidationResult {
        val issues = ConfigValidator.validate(document).issues.toMutableList()
        fun reject(path: String, reason: String) {
            issues += ConfigIssue(path, "${coreType.name} · $reason")
        }
        if (document.targetCore != coreType) reject("targetCore", "目标核心不一致")
        val outbounds = document.outbounds.associateBy { it.id }
        document.inbounds.forEachIndexed { i, inbound ->
            val path = "inbounds[$i]"
            if (inbound.type !in setOf(InboundType.Http, InboundType.Socks, InboundType.Mixed, InboundType.Tun)) {
                reject("$path.type", "当前 Android 运行环境不支持 ${inbound.type}")
            }
            if (inbound.type == InboundType.Tun && (inbound.userIds.isNotEmpty() || !inbound.routeRulesEnabled)) {
                reject(path, "Android TUN 需要使用系统身份和路由规则")
            }
            inbound.extensions.forCore(coreType).keys.forEach { reject("$path.extensions.$it", "未知入站选项") }
        }
        document.nodes.forEachIndexed { i, node ->
            val path = "nodes[$i]"
            if (xray && node.protocol == NodeProtocol.AnyTls) reject("$path.protocol", "没有 AnyTLS 出站")
            if (node.protocol == NodeProtocol.WireGuard) {
                val peer = node.wireGuard
                if (peer == null) reject("$path.protocol", "请填写 WireGuard 地址和对端公钥")
                else {
                    if (peer.addresses.isEmpty() || peer.addresses.any { !ConfigValidator.validCidr(it) }) {
                        reject("$path.wireGuard.addresses", "请填写接口地址及前缀长度")
                    }
                    if (mihomo && peer.addresses.groupBy { ':' in it }.any { it.value.size > 1 }) {
                        reject("$path.wireGuard.addresses", "每个 IP 版本支持一个接口地址")
                    }
                    if (peer.allowedIps.isEmpty() || peer.allowedIps.any { !ConfigValidator.validCidr(it) }) {
                        reject("$path.wireGuard.allowedIps", "请填写有效的路由前缀")
                    }
                    if (peer.publicKey.isBlank()) reject("$path.wireGuard.publicKey", "缺少对端公钥")
                    if (peer.mtu <= 0 || peer.keepAlive !in 0..65535) reject("$path.wireGuard", "MTU 或保活间隔无效")
                    if (peer.reserved.size !in listOf(0, 3) || peer.reserved.any { it !in 0..255 }) {
                        reject("$path.wireGuard.reserved", "保留字段需要三个字节")
                    }
                    if (node.tls?.enabled == true) reject("$path.tls", "WireGuard 不使用 TLS")
                }
            } else if (node.wireGuard != null) reject("$path.wireGuard", "节点协议与 WireGuard 选项不匹配")
            if (node.protocol == NodeProtocol.Shadowsocks && node.cipher.isNullOrBlank()) reject("$path.cipher", "请输入加密方法")
            if (node.protocol in setOf(NodeProtocol.Vmess, NodeProtocol.Vless) &&
                runCatching { java.util.UUID.fromString(node.credential) }.isFailure
            ) reject("$path.credential", "需要 UUID")
            if (node.flow != null && node.protocol != NodeProtocol.Vless) reject("$path.flow", "仅 VLESS 支持 flow")
            if (node.cipher != null && node.protocol !in setOf(NodeProtocol.Shadowsocks, NodeProtocol.Vmess)) {
                reject("$path.cipher", "此协议不使用 cipher")
            }
            val tls = node.tls
            if (node.protocol in setOf(NodeProtocol.Hysteria2, NodeProtocol.AnyTls) && tls?.enabled != true) {
                reject("$path.tls", "该协议需要 TLS")
            }
            if (tls?.enabled == true && (node.protocol == NodeProtocol.Shadowsocks ||
                    (singBox && node.protocol == NodeProtocol.Socks))
            ) reject("$path.tls", "此协议没有可用的 TLS 映射")
            if (tls?.echConfig != null && (!tls.enabled || tls.realityPublicKey != null ||
                (mihomo && node.protocol in setOf(NodeProtocol.Http, NodeProtocol.Socks)))) {
                reject("$path.tls.echConfig", "此 TLS 配置无法启用 ECH")
            }
            if (xray && tls?.allowInsecure == true) reject("$path.tls.allowInsecure", "该版本已移除 allowInsecure")
            if (tls?.realityPublicKey != null && node.protocol != NodeProtocol.Vless) {
                reject("$path.tls.realityPublicKey", "此节点没有 Reality 映射")
            }
            val transport = node.transport.type.lowercase()
            if (transport !in setOf("tcp", "ws", "websocket", "grpc", "httpupgrade") ||
                (mihomo && transport == "httpupgrade") ||
                (transport != "tcp" && node.protocol !in setOf(NodeProtocol.Vless, NodeProtocol.Vmess, NodeProtocol.Trojan))
            ) reject("$path.transport.type", "不支持 ${node.protocol} / $transport")
            node.extensions.forCore(coreType).keys.forEach { key ->
                val supported = when (coreType) {
                    CoreType.Mihomo -> key == "udp"
                    CoreType.Xray -> key == "tcpFastOpen"
                    CoreType.SingBox -> key == "tcp_fast_open"
                }
                if (!supported || node.extensions.forCore(coreType)[key]?.toBooleanStrictOrNull() == null) {
                    reject("$path.extensions.$key", "不支持的节点选项或值")
                }
            }
        }
        document.outbounds.forEachIndexed { i, item ->
            val path = "outbounds[$i]"
            if (mihomo && item !is OutboundDefinition.Direct && item !is OutboundDefinition.Block &&
                (item.name in setOf("DIRECT", "REJECT", "GLOBAL", "PASS", "COMPATIBLE") || ',' in item.name)
            ) reject("$path.name", "名称与内置策略或规则分隔符冲突")
            if (singBox && item.name == "GLOBAL" && item !is OutboundDefinition.Group) {
                reject("$path.name", "GLOBAL 用于全局代理组")
            }
            if (singBox && item.name == "direct" && outbounds.values.none { it is OutboundDefinition.Direct }) {
                reject("$path.name", "direct 与默认直连出站冲突")
            }
            if (item is OutboundDefinition.Group) {
                val capability = capabilities.first { it.path == item.type.capability() }
                val key = "${coreType.name}.${capability.path}"
                when (capability.level) {
                    SupportLevel.Full -> Unit
                    SupportLevel.Unsupported -> reject("$path.type", capability.reason.orEmpty())
                    SupportLevel.Partial -> if (key !in document.acknowledgedCapabilities) {
                        issues += ConfigIssue("$path.type", "${coreType.name} · ${capability.reason}", capability = key)
                    }
                }
                if (item.providerIds.isNotEmpty() && (!mihomo || item.type == GroupType.Relay)) {
                    reject("$path.providerIds", "此类型无法引用代理 Provider")
                }
                if (singBox && item.memberOutboundIds.any { outbounds[it] is OutboundDefinition.Block }) {
                    reject(path, "拦截是路由动作，不能作为代理组成员")
                }
                if (item.memberOutboundIds.any { outbounds[it] is OutboundDefinition.Dns }) reject(path, "DNS 出站不能用作组成员")
                if (xray && item.memberOutboundIds.any { outbounds[it] is OutboundDefinition.Group && outbounds[it]?.chainMembers() == null }) {
                    reject(path, "Balancer 无法嵌套")
                }
            }
            item.chainMembers()?.forEachIndexed { j, member ->
                val hop = outbounds[member]
                if (hop !is OutboundDefinition.Proxy && hop?.chainMembers() == null) {
                    reject("$path.memberOutboundIds[$j]", "代理链只能串联节点或子链")
                }
            }
            if (mihomo && item is OutboundDefinition.Dns) reject(path, "请通过 DNS 分流选择解析服务器")
        }
        val tested = document.outbounds.filterIsInstance<OutboundDefinition.Group>().filter { it.type == GroupType.UrlTest }
        if (xray && tested.map { it.testUrl ?: PROBE_URL }.distinct().size > 1) {
            reject("outbounds", "所有延迟测试组共享一个 Observatory 探测地址")
        }
        for ((index, rule) in compileRoutes(document.routeRules).withIndex()) {
            val path = "routeRules[$index]"
            for (condition in rule.condition.terms()) {
                when (condition) {
                    is RouteCondition.Package -> if (xray || !context.tunEnabled) reject(path, "应用路由需要 Mihomo 或 sing-box Android TUN")
                    is RouteCondition.ProcessPath -> reject(path, "Android 无法按其他应用的可执行文件路径路由")
                    is RouteCondition.Protocol -> if (mihomo) reject(path, "请使用网络类型匹配 TCP 或 UDP")
                    is RouteCondition.User -> if (xray) reject(path, "Xray 本地代理账户没有可路由的 email")
                    is RouteCondition.Inbound -> if (document.inbounds.any { it.id == condition.inboundId && it.type == InboundType.Tun } &&
                        (!context.tunEnabled || mihomo)) reject(path, "该运行模式无法匹配指定 TUN 名称")
                    is RouteCondition.GeoSite, is RouteCondition.GeoIp -> if (singBox) reject(path, "请使用 sing-box 规则集")
                    is RouteCondition.RuleSet -> if (xray) reject(path, "Xray 不支持外部 Rule Provider")
                    else -> Unit
                }
            }
            if (rule.action is RouteAction.Dns) reject("$path.action", "指定服务器请使用 DNS 规则")
            if (xray) {
                runCatching { xrayAlternatives(rule.condition) }.onFailure { reject(path, it.message.orEmpty()) }
            }
        }
        document.dns.servers.forEachIndexed { i, server ->
            if (xray && server.outboundId != null) reject("dns.servers[$i].outboundId", "Xray DNS 需经独立路由规则指定出站")
            if (server.outboundId != null && outbounds[server.outboundId] is OutboundDefinition.Block) {
                reject("dns.servers[$i].outboundId", "无法通过拦截策略连接 DNS 服务器")
            }
        }
        document.dns.rules.forEachIndexed { i, rule ->
            if (rule.condition !is RouteCondition.Domain && rule.condition !is RouteCondition.DomainSuffix) {
                reject("dns.rules[$i].condition", "DNS 分流需要域名或后缀")
            }
        }
        if (xray && document.dns.fakeIpEnabled) reject("dns.fakeIpEnabled", "Xray FakeDNS 需要独立地址池和流量还原")
        if (mihomo && document.dns.servers.isEmpty() && (document.dns.fakeIpEnabled || document.dns.fallback.isNotEmpty())) {
            reject("dns.servers", "请添加 DNS 服务器")
        }
        if (!mihomo && document.dns.fallback.isNotEmpty()) reject("dns.fallback", "不支持 Mihomo 的 DNS 回退语义")
        document.providers.forEachIndexed { i, provider ->
            if (xray || (singBox && provider.type == "proxy")) reject("providers[$i]", "没有对应的原生 Provider")
            if (mihomo && provider.type == "rule") {
                if (provider.format !in setOf("yaml", "yml", "text", "mrs")) reject("providers[$i].format", "需要 YAML、text 或 MRS 规则集")
                if (provider.behavior !in setOf("domain", "ipcidr", "classical") ||
                    (provider.format == "mrs" && provider.behavior == "classical")
                ) reject("providers[$i].behavior", "规则集行为与格式不匹配")
            }
            if (singBox && provider.format !in setOf("binary", "source", "srs", "json")) reject("providers[$i].format", "需要 SRS 或 JSON")
            if (singBox && provider.headers.isNotEmpty() && provider.id !in context.resourceFiles) {
                reject("providers[$i].headers", "带请求头的规则集需要先下载到本地")
            }
        }
        if (singBox && document.geoResources.isNotEmpty()) reject("geoResources", "该核心使用规则集")
        document.geoResources.forEachIndexed { i, geo ->
            if (geo.id !in context.resourceFiles) reject("geoResources[$i]", "请先下载 Geo 数据")
            if (xray && geo.fileName?.endsWith(".mmdb") == true) reject("geoResources[$i].type", "仅支持 GeoIP 和 GeoSite 的 DAT 文件")
            if (mihomo && geo.fileName in setOf("geoip.dat", "country.mmdb")) {
                val mode = document.extensions.mihomo["geodata-mode"]?.toBooleanStrictOrNull()
                if (mode != null && mode != (geo.fileName == "geoip.dat")) {
                    reject("geoResources[$i].type", "GeoIP 文件格式与 geodata-mode 不匹配")
                }
            }
        }
        document.extensions.forCore(coreType).forEach { (key, value) ->
            val allowed = when (coreType) {
                CoreType.Mihomo -> key == "log-level" || (key in setOf("sniffer", "geodata-mode") && value.toBooleanStrictOrNull() != null)
                CoreType.Xray -> key == "loglevel" || (key == "domainStrategy" && value in setOf("AsIs", "IPIfNonMatch", "IPOnDemand"))
                CoreType.SingBox -> key == "log_level"
            }
            if (!allowed) reject("extensions.$key", "不支持此扩展或值")
        }
        return ConfigValidationResult(issues)
    }

    final override suspend fun generate(document: ConfigDocument, context: GenerationContext): GeneratedCoreConfig =
        withContext(Dispatchers.IO) {
            val validation = validate(document, context)
            if (!validation.isValid) throw UnsupportedCapabilityException(validation.issues)
            val root = encode(CompiledGraph(document, context))
            context.artifactDirectory.mkdirs()
            val file = File(context.artifactDirectory, "config.${coreType.configExtension}")
            file.writeText(root.nativeText(coreType))
            GeneratedCoreConfig(coreType, file, listOf(file), document.revision, validation)
        }

    internal abstract fun encode(graph: CompiledGraph): JSONObject
}

// Android escapes slashes in JSON. Mihomo's YAML reader rejects \/ but accepts /.
internal fun JSONObject.nativeText(core: CoreType): String {
    val json = toString(2)
    if (core != CoreType.Mihomo) return json
    return Regex("""\\[\\/]""").replace(json) { if (it.value == "\\/") "/" else it.value }
}

internal const val PROBE_URL = "https://www.gstatic.com/generate_204"
