package com.tikara.moonveil.core.generator

import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.CoreExtensions
import com.tikara.moonveil.core.config.GroupType
import com.tikara.moonveil.core.config.InboundDefinition
import com.tikara.moonveil.core.config.InboundType
import com.tikara.moonveil.core.config.NodeDefinition
import com.tikara.moonveil.core.config.OutboundDefinition
import com.tikara.moonveil.core.config.RouteAction
import com.tikara.moonveil.core.config.RouteCondition
import com.tikara.moonveil.core.config.RouteRule
import com.tikara.moonveil.core.config.chainMembers
import com.tikara.moonveil.core.model.CoreType
import org.json.JSONArray
import org.json.JSONObject

internal fun CoreExtensions.forCore(core: CoreType): Map<String, String> = when (core) {
    CoreType.Mihomo -> mihomo
    CoreType.Xray -> xray
    CoreType.SingBox -> singBox
}

// Xray selects by prefix. UUIDs keep renamed and similarly named handlers distinct.
internal fun OutboundDefinition.tag(core: CoreType): String = when {
    core == CoreType.Xray -> id
    core == CoreType.Mihomo && this is OutboundDefinition.Direct -> "DIRECT"
    core == CoreType.Mihomo && this is OutboundDefinition.Block -> "REJECT"
    else -> name
}

internal data class ProxyHop(val tag: String, val node: NodeDefinition, val dialer: String? = null)

internal class CompiledGraph(val document: ConfigDocument, val context: GenerationContext) {
    val byId = document.outbounds.associateBy { it.id }
    private val nodes = document.nodes.associateBy { it.id }
    val users = document.users.associateBy { it.id }
    val inbounds = document.inbounds.associateBy { it.id }
    val providers = document.providers.associateBy { it.id }
    val servers = document.dns.servers.associateBy { it.id }
    val extensions = document.extensions.forCore(document.targetCore)
    val groups = document.outbounds.filterIsInstance<OutboundDefinition.Group>().filter { it.type != GroupType.Relay }
    val tunName = document.inbounds.firstOrNull { it.type == InboundType.Tun }?.name ?: "tun"
    val listeners = document.inbounds.filter { it.type != InboundType.Tun }.ifEmpty {
        if (context.tunEnabled || document.targetCore == CoreType.Mihomo) emptyList() else listOf(
            InboundDefinition(id = "local", name = "local", type = InboundType.Mixed, port = 7890),
        )
    }

    val direct = document.outbounds.filterIsInstance<OutboundDefinition.Direct>().firstOrNull()?.let { tag(it.id) }
        ?: if (document.targetCore == CoreType.Mihomo) "DIRECT" else "direct"
    val block = document.outbounds.filterIsInstance<OutboundDefinition.Block>().firstOrNull()?.let { tag(it.id) }
        ?: if (document.targetCore == CoreType.Mihomo) "REJECT" else "block"

    fun tag(id: String) = byId.getValue(id).tag(document.targetCore)

    fun target(action: RouteAction): String = when (action) {
        RouteAction.Direct -> direct
        RouteAction.Block -> block
        is RouteAction.Outbound -> tag(action.outboundId)
        is RouteAction.Dns -> "dns-${action.dnsId}"
    }

    val hops = buildList {
        for (outbound in document.outbounds) {
            if (outbound is OutboundDefinition.Proxy) {
                add(ProxyHop(tag(outbound.id), nodes.getValue(outbound.nodeId)))
            }
            val chain = outbound.chainMembers() ?: continue
            val path = chain.flatMap(::expand)
            var previous: String? = null
            path.forEachIndexed { index, hop ->
                if (index == 0 && path.size > 1) {
                    previous = tag(hop.id)
                } else {
                    val name = if (index == path.lastIndex) tag(outbound.id) else "hop-${outbound.id}-$index"
                    val endpoint = nodes.getValue((hop as OutboundDefinition.Proxy).nodeId)
                    add(ProxyHop(name, endpoint, previous))
                    previous = name
                }
            }
        }
    }

    private fun expand(id: String): List<OutboundDefinition> {
        val item = byId.getValue(id)
        return item.chainMembers()?.flatMap(::expand) ?: listOf(item)
    }

    val routes = buildList {
        for (inbound in listeners.filterNot { it.routeRulesEnabled }) {
            add(RouteRule(inbound.id, inbound.name, RouteCondition.Inbound(inbound.id), RouteAction.Direct))
        }
        addAll(compileRoutes(document.routeRules))
        if (lastOrNull()?.condition != RouteCondition.Always) {
            add(RouteRule("default", "Direct", action = RouteAction.Direct))
        }
    }
}

// Child rules refine the parent's condition. The parent's own action handles
// traffic in its scope for which no child matched.
internal fun compileRoutes(rules: List<RouteRule>, parent: RouteCondition = RouteCondition.Always): List<RouteRule> =
    buildList {
        for (rule in rules) {
            val scoped = when {
                parent == RouteCondition.Always -> rule.condition
                rule.condition == RouteCondition.Always -> parent
                else -> RouteCondition.All(listOf(parent, rule.condition))
            }
            addAll(compileRoutes(rule.children, scoped))
            if (rule.children.lastOrNull()?.condition != RouteCondition.Always) {
                add(rule.copy(condition = scoped, children = emptyList()))
            }
        }
    }

internal fun RouteCondition.terms(): List<RouteCondition> = when (this) {
    is RouteCondition.All -> children.flatMap { it.terms() }
    is RouteCondition.Any -> children.flatMap { it.terms() }
    else -> listOf(this)
}

internal fun RouteCondition.Port.range(separator: String = "-"): String =
    if (start == end) start.toString() else "$start$separator$end"

internal fun JSONObject.objectAt(name: String): JSONObject =
    optJSONObject(name) ?: JSONObject().also { put(name, it) }

internal fun JSONObject.arrayAt(name: String): JSONArray =
    optJSONArray(name) ?: JSONArray().also { put(name, it) }
