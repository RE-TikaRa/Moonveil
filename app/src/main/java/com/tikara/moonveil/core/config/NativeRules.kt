package com.tikara.moonveil.core.config

import com.tikara.moonveil.core.model.CoreType
import org.json.JSONObject

internal class NativeRules(
    private val outbounds: Map<String, String>,
    private val inbounds: List<InboundDefinition>,
    private val users: List<UserIdentity>,
    private val providers: List<ProviderResourceDefinition>,
) {
    fun read(root: JSONObject, core: CoreType, first: String?): List<RouteRule> {
        val rules = mutableListOf<RouteRule>()
        fun add(condition: RouteCondition, action: RouteAction, name: String? = null) {
            rules += RouteRule(name = name ?: "规则 ${rules.size + 1}", condition = condition, action = action)
        }
        when (core) {
            CoreType.Mihomo -> {
                require(root.optString("mode", "rule").equals("rule", true)) { "编排需要规则模式" }
                for (line in root.values("rules")) {
                    val fields = split(line)
                    require(fields.size >= 2 && fields.last() !in setOf("no-resolve", "src")) { "需要保留规则参数 · $line" }
                    add(mihomo(fields.dropLast(1)), target(fields.last()))
                }
            }
            CoreType.Xray -> {
                for (rule in root.optJSONObject("routing")?.objects("rules").orEmpty()) {
                    val tag = rule.string("outboundTag") ?: rule.getString("balancerTag")
                    add(fields(rule, true), target(tag), rule.string("ruleTag"))
                }
            }
            CoreType.SingBox -> {
                val direct = root.objects("outbounds").firstOrNull { it.string("type") == "direct" }?.string("tag")
                for (rule in root.optJSONObject("route")?.objects("rules").orEmpty()) {
                    if (rule.has("clash_mode")) {
                        val expected = when (rule.string("clash_mode")) {
                            "Direct" -> direct
                            "Global" -> "GLOBAL"
                            else -> null
                        }
                        require(rules.isEmpty() && rule.length() == 2 && expected != null &&
                            rule.string("outbound") == expected && expected in outbounds
                        ) { "自定义模式规则需要保留原文" }
                        continue
                    }
                    val action = when (val kind = rule.optString("action", "route")) {
                        "route" -> target(rule.getString("outbound"))
                        "reject" -> RouteAction.Block
                        "sniff" -> {
                            require(rule.length() == 1) { "带条件的嗅探规则需要保留原文" }
                            continue
                        }
                        else -> error("无法转换路由动作 · $kind")
                    }
                    add(fields(rule, false), action)
                }
            }
        }
        if (core != CoreType.Mihomo && rules.lastOrNull()?.condition != RouteCondition.Always) {
            val fallback = root.optJSONObject("route")?.string("final") ?: first
            if (fallback != null) add(RouteCondition.Always, target(fallback), "默认")
        }
        return rules
    }

    private fun target(tag: String) = RouteAction.Outbound(requireNotNull(outbounds[tag]) { "找不到规则目标 · $tag" })

    private fun inbound(tag: String) = RouteCondition.Inbound(
        requireNotNull(inbounds.singleOrNull { it.name == tag }) { "找不到入站 · $tag" }.id,
    )

    private fun user(tag: String) = RouteCondition.User(
        requireNotNull(users.singleOrNull { it.name == tag }) { "找不到用户 · $tag" }.id,
    )

    private fun ruleSet(tag: String) = RouteCondition.RuleSet(
        requireNotNull(providers.singleOrNull { it.name == tag && it.type == "rule" }) { "找不到规则集 · $tag" }.id,
    )

    private fun port(text: String): RouteCondition.Port {
        val bounds = text.split('-', ':')
        require(bounds.size <= 2)
        return RouteCondition.Port(bounds.first().toInt(), bounds.last().toInt())
    }

    private fun split(value: String): List<String> = buildList {
        var start = 0
        var depth = 0
        for ((index, char) in value.withIndex()) {
            when (char) {
                '(' -> depth++
                ')' -> depth--
                ',' -> if (depth == 0) {
                    add(value.substring(start, index).trim())
                    start = index + 1
                }
            }
            require(depth >= 0) { "规则括号不匹配" }
        }
        require(depth == 0) { "规则括号不匹配" }
        add(value.substring(start).trim())
    }

    private fun mihomo(values: List<String>): RouteCondition {
        val type = values.first().uppercase()
        if (type == "MATCH" && values.size == 1) return RouteCondition.Always
        require(values.size == 2) { "无法转换的规则 · ${values.joinToString()}" }
        val value = values[1]
        return when (type) {
            "AND", "OR" -> {
                val terms = split(value.removeSurrounding("(", ")")).map { mihomo(split(it.removeSurrounding("(", ")"))) }
                if (type == "AND") RouteCondition.All(terms) else RouteCondition.Any(terms)
            }
            "DOMAIN" -> RouteCondition.Domain(value)
            "DOMAIN-SUFFIX" -> RouteCondition.DomainSuffix(value)
            "DOMAIN-KEYWORD" -> RouteCondition.DomainKeyword(value)
            "DOMAIN-REGEX" -> RouteCondition.DomainRegex(value)
            "IP-CIDR", "IP-CIDR6" -> RouteCondition.IpCidr(value)
            "NETWORK" -> RouteCondition.Network(value.lowercase())
            "GEOIP" -> RouteCondition.GeoIp(value)
            "GEOSITE" -> RouteCondition.GeoSite(value)
            "IN-NAME" -> inbound(value)
            "IN-USER" -> user(value)
            "RULE-SET" -> ruleSet(value)
            "DST-PORT" -> port(value)
            "PROCESS-NAME" -> RouteCondition.Package(value)
            "PROCESS-PATH" -> RouteCondition.ProcessPath(value)
            else -> error("无法转换规则 · $type")
        }
    }

    private fun fields(rule: JSONObject, xray: Boolean): RouteCondition {
        if (rule.string("type") == "logical") {
            rule.requireFields("route.rules", "type", "mode", "rules", "outbound", "action")
            val children = rule.objects("rules").map { fields(it, xray) }
            return when (rule.getString("mode")) {
                "and" -> RouteCondition.All(children)
                "or" -> RouteCondition.Any(children)
                else -> error("未知逻辑条件")
            }
        }
        val terms = mutableListOf<RouteCondition>()
        for (key in rule.keys()) {
            if (key in setOf("type", "ruleTag", "outboundTag", "balancerTag", "outbound", "action")) continue
            val values = rule.values(key)
            val conditions = values.flatMap { value ->
                if (key in setOf("port", "network")) value.split(',') else listOf(value)
            }.map { value ->
                when (key) {
                    "domain", "domains" -> if (xray) xrayDomain(value) else RouteCondition.Domain(value)
                    "domain_suffix" -> RouteCondition.DomainSuffix(value)
                    "domain_keyword" -> RouteCondition.DomainKeyword(value)
                    "domain_regex" -> RouteCondition.DomainRegex(value)
                    "network" -> RouteCondition.Network(value)
                    "protocol" -> RouteCondition.Protocol(value)
                    "ip", "ip_cidr" -> if (value.startsWith("geoip:")) RouteCondition.GeoIp(value.substringAfter(':'))
                        else RouteCondition.IpCidr(if ('/' in value) value else value + if (':' in value) "/128" else "/32")
                    "inboundTag", "inbound" -> inbound(value)
                    "rule_set" -> ruleSet(value)
                    "auth_user" -> user(value)
                    "package_name" -> RouteCondition.Package(value)
                    "process_path" -> RouteCondition.ProcessPath(value)
                    "port", "port_range" -> port(value)
                    else -> error("无法转换规则字段 · $key")
                }
            }
            if (key == "network" && conditions.toSet() == setOf(RouteCondition.Network("tcp"), RouteCondition.Network("udp"))) continue
            terms += if (conditions.size == 1) conditions.single() else RouteCondition.Any(conditions)
        }
        return when (terms.size) {
            0 -> RouteCondition.Always
            1 -> terms.single()
            else -> RouteCondition.All(terms)
        }
    }
}

internal fun xrayDomain(value: String): RouteCondition = when (value.substringBefore(':', "")) {
    "full" -> RouteCondition.Domain(value.substringAfter(':'))
    "domain" -> RouteCondition.DomainSuffix(value.substringAfter(':'))
    "keyword" -> RouteCondition.DomainKeyword(value.substringAfter(':'))
    "geosite" -> RouteCondition.GeoSite(value.substringAfter(':'))
    "regexp" -> RouteCondition.DomainRegex(value.substringAfter(':'))
    "" -> RouteCondition.DomainKeyword(value)
    else -> error("无法转换域名表达式 · $value")
}
