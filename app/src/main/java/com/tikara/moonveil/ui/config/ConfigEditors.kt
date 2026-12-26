package com.tikara.moonveil.ui.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tikara.moonveil.R
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigMerge
import com.tikara.moonveil.core.config.ConfigValidator
import com.tikara.moonveil.core.config.DnsRule
import com.tikara.moonveil.core.config.DnsServer
import com.tikara.moonveil.core.config.GeoResourceDefinition
import com.tikara.moonveil.core.config.GroupType
import com.tikara.moonveil.core.config.InboundDefinition
import com.tikara.moonveil.core.config.InboundType
import com.tikara.moonveil.core.config.MergeStage
import com.tikara.moonveil.core.config.NodeDefinition
import com.tikara.moonveil.core.config.NodeProtocol
import com.tikara.moonveil.core.config.OutboundDefinition
import com.tikara.moonveil.core.config.ProviderResourceDefinition
import com.tikara.moonveil.core.config.RouteAction
import com.tikara.moonveil.core.config.RouteCondition
import com.tikara.moonveil.core.config.RouteRule
import com.tikara.moonveil.core.config.ScriptDefinition
import com.tikara.moonveil.core.config.ScriptStage
import com.tikara.moonveil.core.config.TlsOptions
import com.tikara.moonveil.core.config.TransportOptions
import com.tikara.moonveil.core.config.UserIdentity
import com.tikara.moonveil.core.config.WireGuardOptions
import com.tikara.moonveil.core.config.chainMembers
import com.tikara.moonveil.core.config.insertBeforeDefault
import com.tikara.moonveil.core.config.members
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.resource.ManagedResource
import com.tikara.moonveil.core.resource.ResourceKind
import org.json.JSONObject

internal data class Editor(
    val section: Section,
    val id: String? = null,
    val parent: String? = null,
    val secondary: Boolean = false,
    val proxy: Boolean = false,
)

private fun <T> List<T>.replace(original: T?, value: T) =
    if (original == null) this + value else map { if (it == original) value else it }

private fun List<RouteRule>.update(parent: String?, transform: (List<RouteRule>) -> List<RouteRule>): List<RouteRule> {
    if (parent == null) return transform(this)
    return map { item ->
        when {
            item.id == parent -> item.copy(children = transform(item.children))
            item.children.isNotEmpty() -> item.copy(children = item.children.update(parent, transform))
            else -> item
        }
    }
}

private fun List<RouteRule>.findRule(id: String?): RouteRule? =
    firstNotNullOfOrNull { if (it.id == id) it else it.children.findRule(id) }

internal fun ConfigDocument.usage(text: (Int) -> String): Map<String, Set<String>> {
    val references = mutableMapOf<String, MutableSet<String>>()
    fun link(id: String, label: String) {
        references.getOrPut(id) { linkedSetOf() }.add(label)
    }
    fun condition(value: RouteCondition, label: String) {
        when (value) {
            is RouteCondition.All -> value.children.forEach { condition(it, label) }
            is RouteCondition.Any -> value.children.forEach { condition(it, label) }
            is RouteCondition.Inbound -> link(value.inboundId, label)
            is RouteCondition.User -> link(value.userId, label)
            is RouteCondition.RuleSet -> link(value.providerId, label)
            else -> Unit
        }
    }
    fun rule(item: RouteRule, label: String) {
        condition(item.condition, label)
        when (val target = item.action) {
            is RouteAction.Outbound -> link(target.outboundId, label)
            is RouteAction.Dns -> link(target.dnsId, label)
            else -> Unit
        }
        item.children.forEach { rule(it, "$label › ${it.name}") }
    }
    routeRules.forEach { rule(it, "${text(R.string.nav_rules)} · ${it.name}") }
    inbounds.forEach { inbound -> inbound.userIds.forEach { link(it, "${text(R.string.inbounds_title)} · ${inbound.name}") } }
    outbounds.forEach { out ->
        val label = "${text(R.string.outbounds_title)} · ${out.name}"
        if (out is OutboundDefinition.Proxy) link(out.nodeId, label)
        out.members().forEach { link(it, label) }
        if (out is OutboundDefinition.Group) out.providerIds.forEach { link(it, label) }
    }
    dns.servers.forEach { server -> server.outboundId?.let { link(it, "DNS · ${server.name}") } }
    dns.rules.forEach { rule ->
        val label = "DNS · ${rule.condition.summary(this, text)}"
        link(rule.serverId, label)
        condition(rule.condition, label)
    }
    return references
}

internal fun LazyListScope.editorItems(
    doc: ConfigDocument,
    section: Section,
    usage: Map<String, Set<String>>,
    collapsed: MutableList<String>,
    edit: (Editor) -> Unit,
    save: (ConfigDocument) -> Unit,
) {
    val names = doc.outbounds.associate { it.id to it.name }
    item {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { edit(Editor(section)) }) {
                Text(stringResource(when (section) {
                    Section.Nodes -> R.string.config_studio_add_node
                    Section.Outbounds -> R.string.add_group
                    Section.Rules -> R.string.config_studio_add_rule
                    Section.Inbounds -> R.string.add_inbound
                    Section.Users -> R.string.add_user
                    Section.Dns -> R.string.add_dns
                    Section.Transforms -> R.string.add_merge
                    else -> error(section)
                }))
            }
            if (section == Section.Outbounds) {
                TextButton(onClick = { edit(Editor(section, proxy = true)) }, enabled = doc.nodes.isNotEmpty()) {
                    Text(stringResource(R.string.add_proxy))
                }
            }
            if (section in setOf(Section.Outbounds, Section.Transforms, Section.Dns)) {
                TextButton(onClick = { edit(Editor(section, secondary = true)) },
                    enabled = section != Section.Dns || doc.dns.servers.isNotEmpty()) {
                    Text(stringResource(when (section) {
                        Section.Dns -> R.string.add_dns_rule
                        Section.Transforms -> R.string.add_script
                        else -> R.string.add_chain
                    }))
                }
            }
        }
    }
    when (section) {
        Section.Nodes -> items(doc.nodes, key = { it.id }) { node ->
            EditorItem(node.name, "${node.protocol} · ${node.server}:${node.port}", { edit(Editor(section, node.id)) }, usage[node.id]) {
                save(doc.copy(nodes = doc.nodes - node))
            }
        }
        Section.Outbounds -> items(doc.outbounds, key = { it.id }) { out ->
            val description = when (out) {
                is OutboundDefinition.Proxy -> doc.nodes.first { it.id == out.nodeId }.name
                is OutboundDefinition.Group -> out.type.name + " · " + out.members().mapNotNull(names::get).joinToString()
                is OutboundDefinition.Chain -> out.members().mapNotNull(names::get).joinToString(" → ")
                is OutboundDefinition.Direct -> stringResource(R.string.proxy_mode_direct)
                is OutboundDefinition.Block -> stringResource(R.string.block)
                is OutboundDefinition.Dns -> stringResource(R.string.settings_dns_title)
            }
            val editable = out is OutboundDefinition.Group || out is OutboundDefinition.Chain || out is OutboundDefinition.Proxy
            EditorItem(out.name, description, if (editable) ({
                edit(Editor(section, out.id, secondary = out is OutboundDefinition.Chain, proxy = out is OutboundDefinition.Proxy))
            }) else null, usage[out.id]) { save(doc.copy(outbounds = doc.outbounds - out)) }
        }
        Section.Rules -> {
            fun addRules(list: List<RouteRule>, parent: RouteRule?) {
                list.forEachIndexed { index, rule ->
                    item(key = rule.id) {
                        val label = when (val action = rule.action) {
                            is RouteAction.Outbound -> names[action.outboundId].orEmpty()
                            RouteAction.Direct -> stringResource(R.string.proxy_mode_direct)
                            RouteAction.Block -> stringResource(R.string.block)
                            is RouteAction.Dns -> doc.dns.servers.first { it.id == action.dnsId }.name
                        }
                        fun change(transform: (List<RouteRule>) -> List<RouteRule>) {
                            save(doc.copy(routeRules = doc.routeRules.update(parent?.id, transform)))
                        }
                        Card(Modifier.fillMaxWidth()) {
                            ListItem(
                                overlineContent = { Text(listOfNotNull(parent?.name, rule.name).joinToString(" › ")) },
                                supportingContent = {
                                    FlowRow {
                                        TextButton(onClick = { edit(Editor(section, rule.id, parent?.id)) }) { Text(stringResource(R.string.edit)) }
                                        TextButton(onClick = { edit(Editor(section, parent = rule.id)) }) { Text(stringResource(R.string.add_child)) }
                                        if (rule.children.isNotEmpty()) {
                                            TextButton(onClick = {
                                                if (!collapsed.remove(rule.id)) collapsed.add(rule.id)
                                            }) {
                                                Text(stringResource(if (rule.id in collapsed) R.string.expand_children else R.string.collapse_children))
                                            }
                                        }
                                        if (index > 0 && rule.condition != RouteCondition.Always) {
                                            TextButton(onClick = { change { it.toMutableList().apply { add(index - 1, removeAt(index)) } } }) {
                                                Text(stringResource(R.string.move_up))
                                            }
                                        }
                                        if (index < list.lastIndex && list[index + 1].condition != RouteCondition.Always) {
                                            TextButton(onClick = { change { it.toMutableList().apply { add(index + 1, removeAt(index)) } } }) {
                                                Text(stringResource(R.string.move_down))
                                            }
                                        }
                                        TextButton(onClick = { change { it - rule } }) { Text(stringResource(R.string.profile_delete)) }
                                    }
                                },
                            ) { Text("${rule.condition.summary(doc, LocalResources.current::getString)} → $label") }
                        }
                    }
                    if (rule.id !in collapsed) addRules(rule.children, rule)
                }
            }
            addRules(doc.routeRules, null)
        }
        Section.Users -> items(doc.users, key = { it.id }) { user ->
            val listeners = doc.inbounds.filter { user.id in it.userIds }.joinToString { it.name }
            EditorItem(user.name, listeners.ifEmpty { stringResource(R.string.user_unassigned) }, { edit(Editor(section, user.id)) }, usage[user.id]) {
                save(doc.copy(users = doc.users - user))
            }
        }
        Section.Inbounds -> items(doc.inbounds, key = { it.id }) { listener ->
            val users = doc.users.filter { it.id in listener.userIds }.joinToString { it.name }
            val summary = if (listener.type == InboundType.Tun) "TUN" else
                listOf("${listener.type} · ${listener.listenHost}:${listener.port}", users).filter(String::isNotEmpty).joinToString(" · ")
            EditorItem(listener.name, summary, { edit(Editor(section, listener.id)) }, usage[listener.id]) {
                save(doc.copy(inbounds = doc.inbounds - listener))
            }
        }
        Section.Dns -> {
            item {
                ListItem(trailingContent = {
                    Switch(doc.dns.fakeIpEnabled, { save(doc.copy(dns = doc.dns.copy(fakeIpEnabled = it))) })
                }) { Text("Fake-IP") }
            }
            items(doc.dns.servers, key = { it.id }) { server ->
                EditorItem(server.name, server.address, { edit(Editor(section, server.id)) }, usage[server.id]) {
                    save(doc.copy(dns = doc.dns.copy(servers = doc.dns.servers - server)))
                }
            }
            items(doc.dns.rules, key = { it.id }) { rule ->
                val target = doc.dns.servers.first { it.id == rule.serverId }
                EditorItem(rule.condition.summary(doc, LocalResources.current::getString), target.name, { edit(Editor(section, rule.id, secondary = true)) }) {
                    save(doc.copy(dns = doc.dns.copy(rules = doc.dns.rules - rule)))
                }
            }
        }
        Section.Transforms -> {
            items(doc.merges, key = { it.id }) { merge ->
                EditorItem(merge.name, "Merge · ${merge.stage}", { edit(Editor(section, merge.id)) }) {
                    save(doc.copy(merges = doc.merges - merge))
                }
            }
            items(doc.scripts, key = { it.id }) { script ->
                EditorItem(script.name, "JavaScript · ${script.stage}", { edit(Editor(section, script.id, secondary = true)) }) {
                    save(doc.copy(scripts = doc.scripts - script))
                }
            }
        }
        else -> error(section)
    }
}

@Composable
private fun EditorItem(
    title: String,
    summary: String,
    edit: (() -> Unit)?,
    usage: Set<String>? = null,
    delete: () -> Unit,
) {
    var showUsage by remember { mutableStateOf(false) }
    if (showUsage && usage != null) {
        AlertDialog(
            onDismissRequest = { showUsage = false },
            title = { Text(stringResource(R.string.referenced_by, title)) },
            text = { Text(usage.joinToString("\n"), Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { showUsage = false }) { Text(stringResource(R.string.profile_editor_close)) } },
        )
    }
    ListItem(supportingContent = { Text(summary) }, trailingContent = {
        FlowRow {
            if (edit != null) TextButton(onClick = edit) { Text(stringResource(R.string.edit)) }
            if (usage == null) TextButton(onClick = delete) { Text(stringResource(R.string.profile_delete)) }
            else TextButton(onClick = { showUsage = true }) { Text(stringResource(R.string.usage_count, usage.size)) }
        }
    }) { Text(title) }
}

internal fun LazyListScope.resourceItems(
    doc: ConfigDocument,
    resources: List<ManagedResource>,
    usage: Map<String, Set<String>>,
    save: (ConfigDocument) -> Unit,
) {
    if (resources.isEmpty()) item { Text(stringResource(R.string.provider_empty)) }
    items(resources, key = { it.id }) { resource ->
        val geo = doc.geoResources.find { it.id == resource.id }
        val provider = doc.providers.find { it.id == resource.id }
        val links = usage[resource.id]
        ListItem(supportingContent = { Text(links?.joinToString("\n") ?: resource.type) }, trailingContent = {
            Switch(geo != null || provider != null, { enabled ->
                if (resource.kind == ResourceKind.Geo) {
                    val value = GeoResourceDefinition(resource.id, resource.name, resource.type, resource.url)
                    save(doc.copy(geoResources = if (enabled) doc.geoResources + value else doc.geoResources.filterNot { it.id == resource.id }))
                } else {
                    val type = if (resource.kind == ResourceKind.ProxyProvider) "proxy" else "rule"
                    val value = ProviderResourceDefinition(resource.id, resource.name, type, resource.url,
                        resource.updateIntervalMinutes, resource.headers, resource.type,
                        behavior = if (resource.type == "mrs") "domain" else "classical")
                    save(doc.copy(providers = if (enabled) doc.providers + value else doc.providers.filterNot { it.id == resource.id }))
                }
            }, enabled = links == null)
        }) { Text(resource.name) }
        if (doc.targetCore == CoreType.Mihomo && provider?.type == "rule") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (behavior in listOf("domain", "ipcidr", "classical")) {
                    if (provider.format == "mrs" && behavior == "classical") continue
                    FilterChip(provider.behavior == behavior, {
                        save(doc.copy(providers = doc.providers.replace(provider, provider.copy(behavior = behavior))))
                    }, { Text(behavior) })
                }
            }
        }
    }
}

@Composable
internal fun ConfigEditor(doc: ConfigDocument, editor: Editor, onDismiss: () -> Unit, save: (ConfigDocument) -> Unit) {
    val node = doc.nodes.find { it.id == editor.id }
    val outbound = doc.outbounds.find { it.id == editor.id }
    val inbound = doc.inbounds.find { it.id == editor.id }
    val user = doc.users.find { it.id == editor.id }
    val server = doc.dns.servers.find { it.id == editor.id }
    val dnsRule = doc.dns.rules.find { it.id == editor.id }
    val merge = doc.merges.find { it.id == editor.id }
    val script = doc.scripts.find { it.id == editor.id }
    val rule = doc.routeRules.findRule(editor.id)
    val secondary = editor.secondary
    if (editor.section == Section.Rules) {
        val siblings = doc.routeRules.findRule(editor.parent)?.children ?: doc.routeRules
        val allowDefault = siblings.none { it.id != editor.id && it.condition == RouteCondition.Always }
        RuleEditor(doc, rule, allowDefault = allowDefault, onDismiss = onDismiss) { value ->
            val updated = doc.routeRules.update(editor.parent) { items ->
                when {
                    value.condition == RouteCondition.Always -> items.filterNot { it.id == value.id } + value
                    rule == null -> items.insertBeforeDefault(value)
                    else -> items.replace(rule, value)
                }
            }
            save(doc.copy(routeRules = updated))
        }
        return
    }
    var name by remember { mutableStateOf(node?.name ?: outbound?.name ?: inbound?.name ?: user?.name ?: server?.name
        ?: merge?.name ?: script?.name.orEmpty()) }
    var address by remember { mutableStateOf(node?.server ?: inbound?.listenHost ?: server?.address
        ?: if (editor.section == Section.Inbounds) "127.0.0.1" else "") }
    var port by remember { mutableStateOf((node?.port ?: inbound?.port ?: if (editor.section == Section.Inbounds) 7890 else 1080).toString()) }
    var protocol by remember { mutableStateOf(node?.protocol ?: NodeProtocol.Socks) }
    var username by remember { mutableStateOf(node?.username.orEmpty()) }
    val credential = remember { TextFieldState((user?.credential ?: node?.credential).orEmpty()) }
    var cipher by remember { mutableStateOf(node?.cipher.orEmpty()) }
    var flow by remember { mutableStateOf(node?.flow.orEmpty()) }
    var useTls by remember { mutableStateOf(node?.tls?.enabled == true) }
    var sni by remember { mutableStateOf(node?.tls?.serverName.orEmpty()) }
    var fingerprint by remember { mutableStateOf(node?.tls?.fingerprint.orEmpty()) }
    var publicKey by remember { mutableStateOf(node?.tls?.realityPublicKey.orEmpty()) }
    var shortId by remember { mutableStateOf(node?.tls?.realityShortId.orEmpty()) }
    var ech by remember { mutableStateOf(node?.tls?.echConfig.orEmpty()) }
    var addresses by remember { mutableStateOf(node?.wireGuard?.addresses?.joinToString().orEmpty()) }
    var peerKey by remember { mutableStateOf(node?.wireGuard?.publicKey.orEmpty()) }
    val sharedKey = remember { TextFieldState(node?.wireGuard?.preSharedKey.orEmpty()) }
    var allowed by remember { mutableStateOf(node?.wireGuard?.allowedIps?.joinToString() ?: "0.0.0.0/0, ::/0") }
    var mtu by remember { mutableStateOf((node?.wireGuard?.mtu ?: 1420).toString()) }
    var keepAlive by remember { mutableStateOf((node?.wireGuard?.keepAlive ?: 0).toString()) }
    var transport by remember { mutableStateOf(node?.transport?.type ?: "tcp") }
    var path by remember { mutableStateOf(node?.transport?.path.orEmpty()) }
    var host by remember { mutableStateOf(node?.transport?.host.orEmpty()) }
    var service by remember { mutableStateOf(node?.transport?.serviceName.orEmpty()) }
    var targetNode by remember { mutableStateOf((outbound as? OutboundDefinition.Proxy)?.nodeId ?: doc.nodes.firstOrNull()?.id) }
    val group = outbound as? OutboundDefinition.Group
    var groupType by remember { mutableStateOf(group?.type ?: GroupType.Selector) }
    var members by remember { mutableStateOf(outbound?.members().orEmpty()) }
    var providers by remember { mutableStateOf(group?.providerIds.orEmpty()) }
    var testUrl by remember { mutableStateOf(group?.testUrl.orEmpty()) }
    var listener by remember { mutableStateOf(inbound?.type ?: InboundType.Mixed) }
    var participate by remember { mutableStateOf(inbound?.routeRulesEnabled ?: true) }
    var accounts by remember { mutableStateOf(inbound?.userIds.orEmpty()) }
    var via by remember { mutableStateOf(server?.outboundId) }
    var resolve by remember { mutableStateOf(dnsRule?.serverId ?: doc.dns.servers.firstOrNull()?.id) }
    var domain by remember { mutableStateOf(dnsRule?.condition?.valueText().orEmpty()) }
    var suffix by remember { mutableStateOf(dnsRule?.condition !is RouteCondition.Domain) }
    var source by remember { mutableStateOf(merge?.patchJson ?: script?.source ?: if (secondary) "" else "{}") }
    var enabled by remember { mutableStateOf(merge?.enabled ?: script?.enabled ?: true) }
    var error by remember { mutableStateOf<String?>(null) }
    val isAuth = protocol == NodeProtocol.Socks || protocol == NodeProtocol.Http
    val transports = protocol in setOf(NodeProtocol.Vmess, NodeProtocol.Vless, NodeProtocol.Trojan)
    val requiresTls = protocol in setOf(NodeProtocol.Hysteria2, NodeProtocol.AnyTls, NodeProtocol.Trojan)
    val wireGuard = protocol == NodeProtocol.WireGuard
    val tls = requiresTls || useTls && protocol != NodeProtocol.Shadowsocks && !wireGuard
    val chain = secondary || groupType == GroupType.Relay
    val defaultRule = stringResource(R.string.default_rule)
    fun apply(): ConfigDocument {
        val title = name.trim()
        return when (editor.section) {
            Section.Nodes -> {
                val value = (node ?: NodeDefinition(name = title, protocol = protocol, server = address.trim(), port = port.toInt())).copy(
                    name = title, protocol = protocol, server = address.trim(), port = port.toInt(),
                    username = username.takeIf { isAuth && it.isNotEmpty() },
                    credential = credential.text.toString().ifEmpty { null },
                    cipher = cipher.takeIf { it.isNotBlank() && protocol in setOf(NodeProtocol.Shadowsocks, NodeProtocol.Vmess) },
                    flow = flow.takeIf { it.isNotBlank() && protocol == NodeProtocol.Vless },
                    tls = if (!tls) null else TlsOptions(true, sni.ifBlank { null }, node?.tls?.allowInsecure ?: false,
                        publicKey.takeIf { protocol == NodeProtocol.Vless && it.isNotBlank() },
                        shortId.takeIf { protocol == NodeProtocol.Vless && it.isNotBlank() }, fingerprint.ifBlank { null },
                        ech.trim().ifEmpty { null }),
                    wireGuard = if (wireGuard) WireGuardOptions(addresses.split(',').map(String::trim), peerKey.trim(),
                        sharedKey.text.toString().trim().ifEmpty { null }, allowed.split(',').map(String::trim),
                        mtu.toInt(), keepAlive.toInt(), node?.wireGuard?.reserved.orEmpty()) else null,
                    transport = if (!transports) TransportOptions() else TransportOptions(transport,
                        path.takeIf { transport in listOf("ws", "httpupgrade") && it.isNotBlank() },
                        host.takeIf { transport in listOf("ws", "httpupgrade") && it.isNotBlank() },
                        service.takeIf { transport == "grpc" && it.isNotBlank() }),
                )
                val proxy = OutboundDefinition.Proxy(name = value.name, nodeId = value.id)
                val outbounds = if (node == null) doc.outbounds + proxy else doc.outbounds.map {
                    if (it is OutboundDefinition.Proxy && it.nodeId == node.id && it.name == node.name) it.copy(name = title) else it
                }
                val rules = if (node == null && doc.routeRules.isEmpty()) listOf(
                    RouteRule(name = defaultRule, action = RouteAction.Outbound(proxy.id)),
                ) else doc.routeRules
                doc.copy(nodes = doc.nodes.replace(node, value), outbounds = outbounds, routeRules = rules)
            }
            Section.Outbounds -> {
                val value = if (editor.proxy) {
                    val selected = requireNotNull(targetNode)
                    if (outbound is OutboundDefinition.Proxy) outbound.copy(name = title, nodeId = selected)
                    else OutboundDefinition.Proxy(name = title, nodeId = selected)
                } else if (secondary) {
                    (outbound as? OutboundDefinition.Chain ?: OutboundDefinition.Chain(name = title, memberOutboundIds = members))
                        .copy(name = title, memberOutboundIds = members)
                } else {
                    (group ?: OutboundDefinition.Group(name = title, type = groupType, memberOutboundIds = members)).copy(
                        name = title, type = groupType, memberOutboundIds = members,
                        providerIds = if (chain) emptyList() else providers,
                        testUrl = testUrl.takeIf { !chain && groupType != GroupType.Selector && it.isNotBlank() })
                }
                doc.copy(outbounds = doc.outbounds.replace(outbound, value))
            }
            Section.Users -> {
                val value = (user ?: UserIdentity(name = title)).copy(name = title, credential = credential.text.toString())
                doc.copy(users = doc.users.replace(user, value))
            }
            Section.Inbounds -> {
                val value = (inbound ?: InboundDefinition(name = title, type = listener)).copy(name = title,
                    type = listener, listenHost = address.trim(), port = if (listener == InboundType.Tun) 0 else port.toInt(),
                    userIds = if (listener == InboundType.Tun) emptyList() else accounts,
                    routeRulesEnabled = listener == InboundType.Tun || participate)
                doc.copy(inbounds = doc.inbounds.replace(inbound, value))
            }
            Section.Dns -> if (secondary) {
                val condition = if (suffix) RouteCondition.DomainSuffix(domain.trim()) else RouteCondition.Domain(domain.trim())
                val target = requireNotNull(resolve)
                val value = dnsRule?.copy(condition = condition, serverId = target) ?: DnsRule(condition = condition, serverId = target)
                doc.copy(dns = doc.dns.copy(rules = doc.dns.rules.replace(dnsRule, value)))
            } else {
                val value = (server ?: DnsServer(name = title, address = address.trim()))
                    .copy(name = title, address = address.trim(), outboundId = via)
                doc.copy(dns = doc.dns.copy(servers = doc.dns.servers.replace(server, value)))
            }
            Section.Transforms -> if (secondary) {
                val value = script?.copy(name = title, source = source, enabled = enabled) ?:
                    ScriptDefinition(name = title, source = source, stage = ScriptStage.Profile, enabled = enabled)
                doc.copy(scripts = doc.scripts.replace(script, value))
            } else {
                JSONObject(source)
                val value = merge?.copy(name = title, patchJson = source, enabled = enabled) ?:
                    ConfigMerge(name = title, stage = MergeStage.Profile, patchJson = source, enabled = enabled)
                doc.copy(merges = doc.merges.replace(merge, value))
            }
            else -> error(editor.section)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (editor.section == Section.Nodes && node == null) R.string.config_studio_add_node_title else editor.section.label)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (editor.section != Section.Dns || !secondary) {
                    val label = when (editor.section) {
                        Section.Nodes -> R.string.config_studio_node_name
                        Section.Users -> R.string.username
                        else -> R.string.config_studio_name
                    }
                    Field(label, name) { name = it }
                }
                if (editor.section == Section.Nodes) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NodeProtocol.entries.forEach { item ->
                            FilterChip(protocol == item, { protocol = item }, { Text(item.name) })
                        }
                    }
                }
                if (editor.section == Section.Inbounds) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(InboundType.Http, InboundType.Socks, InboundType.Mixed, InboundType.Tun).forEach { item ->
                            FilterChip(listener == item, { listener = item }, { Text(item.name) })
                        }
                    }
                    if (listener != InboundType.Tun) {
                        ListItem(trailingContent = { Switch(participate, { participate = it }) }) { Text(stringResource(R.string.use_rules)) }
                        Text(stringResource(R.string.rule_user), style = MaterialTheme.typography.titleMedium)
                        if (accounts.isEmpty()) Text(stringResource(R.string.inbound_no_auth), style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            doc.users.forEach { item ->
                                FilterChip(item.id in accounts, {
                                    accounts = if (item.id in accounts) accounts - item.id else accounts + item.id
                                }, { Text(item.name) })
                            }
                        }
                    }
                }
                if (editor.section == Section.Nodes || editor.section == Section.Inbounds && listener != InboundType.Tun) {
                    Field(if (editor.section == Section.Nodes) R.string.config_studio_node_server else R.string.listen_address, address) { address = it }
                    Field(R.string.config_studio_node_port, port) { port = it.filter(Char::isDigit) }
                }
                when (editor.section) {
                    Section.Users -> OutlinedSecureTextField(credential, Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.password)) })
                    Section.Nodes -> {
                        if (isAuth) Field(R.string.username, username) { username = it }
                        OutlinedSecureTextField(credential, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(if (wireGuard) R.string.wg_private else R.string.node_secret)) })
                        if (wireGuard) {
                            Field(R.string.wg_addresses, addresses) { addresses = it }
                            Field(R.string.wg_public, peerKey) { peerKey = it }
                            OutlinedSecureTextField(sharedKey, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.wg_psk)) })
                            Field(R.string.wg_allowed, allowed) { allowed = it }
                            Field(R.string.wg_mtu, mtu) { mtu = it.filter(Char::isDigit) }
                            Field(R.string.wg_keepalive, keepAlive) { keepAlive = it.filter(Char::isDigit) }
                        }
                        if (protocol == NodeProtocol.Shadowsocks || protocol == NodeProtocol.Vmess) {
                            Field(R.string.cipher, cipher) { cipher = it }
                        }
                        if (protocol == NodeProtocol.Vless) Field(R.string.vless_flow, flow) { flow = it }
                        if (!requiresTls && protocol != NodeProtocol.Shadowsocks && !wireGuard) {
                            ListItem(trailingContent = { Switch(useTls, { useTls = it }) }) { Text("TLS") }
                        }
                        if (tls) {
                            Field(R.string.server_name, sni) { sni = it }
                            Field(R.string.fingerprint, fingerprint) { fingerprint = it }
                            Field(R.string.ech_config, ech) { ech = it }
                            if (protocol == NodeProtocol.Vless) {
                                Field(R.string.reality_public_key, publicKey) { publicKey = it }
                                Field(R.string.reality_short_id, shortId) { shortId = it }
                            }
                        }
                        if (transports) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("tcp", "ws", "grpc", "httpupgrade").forEach { mode ->
                                    FilterChip(transport == mode, { transport = mode }, { Text(mode) })
                                }
                            }
                            if (transport in listOf("ws", "httpupgrade")) {
                                Field(R.string.transport_path, path) { path = it }
                                Field(R.string.transport_host, host) { host = it }
                            }
                            if (transport == "grpc") Field(R.string.grpc_service, service) { service = it }
                        }
                    }
                    Section.Outbounds -> if (editor.proxy) {
                        Text(stringResource(R.string.nodes_title))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            doc.nodes.forEach { item ->
                                FilterChip(item.id == targetNode, { targetNode = item.id }, { Text(item.name) })
                            }
                        }
                    } else {
                        if (!secondary) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                GroupType.entries.forEach { type ->
                                    FilterChip(groupType == type, { groupType = type }, { Text(type.name) })
                                }
                            }
                            if (!chain && groupType != GroupType.Selector) Field(R.string.test_url, testUrl) { testUrl = it }
                        }
                        Text(stringResource(if (chain) R.string.chain_members else R.string.group_members))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            doc.outbounds.filter {
                                it.id != editor.id && it !is OutboundDefinition.Dns &&
                                    (!chain || it is OutboundDefinition.Proxy || it.chainMembers() != null)
                            }.forEach { member ->
                                val index = members.indexOf(member.id)
                                FilterChip(index >= 0, {
                                    members = if (index < 0) members + member.id else members - member.id
                                }, { Text(if (index < 0) member.name else "${index + 1} · ${member.name}") })
                            }
                            if (!chain) doc.providers.filter { it.type == "proxy" }.forEach { provider ->
                                FilterChip(provider.id in providers, {
                                    providers = if (provider.id in providers) providers - provider.id else providers + provider.id
                                }, { Text(provider.name) })
                            }
                        }
                    }
                    Section.Dns -> if (secondary) {
                        Field(if (suffix) R.string.config_studio_domain else R.string.domain_exact, domain) { domain = it }
                        ListItem(trailingContent = { Switch(suffix, { suffix = it }) }) { Text(stringResource(R.string.match_suffix)) }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            doc.dns.servers.forEach { item -> FilterChip(item.id == resolve, { resolve = item.id }, { Text(item.name) }) }
                        }
                    } else {
                        Field(R.string.dns_address, address) { address = it }
                        Text(stringResource(R.string.outbounds_title))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            doc.outbounds.forEach { item ->
                                FilterChip(item.id == via, { via = if (via == item.id) null else item.id }, { Text(item.name) })
                            }
                        }
                    }
                    Section.Transforms -> {
                        ListItem(trailingContent = { Switch(enabled, { enabled = it }) }) { Text(stringResource(R.string.enabled)) }
                        OutlinedTextField(source, { source = it }, Modifier.fillMaxWidth(),
                            label = { Text(if (secondary) "JavaScript" else "JSON Merge Patch") }, minLines = 6, maxLines = 16)
                    }
                    else -> Unit
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.profile_cancel)) } },
        confirmButton = {
            Button(onClick = {
                runCatching { apply().also { ConfigValidator.validate(it).requireValid() } }
                    .onSuccess(save).onFailure { error = it.message }
            }, enabled = when {
                editor.section == Section.Dns && secondary -> domain.isNotBlank()
                editor.section == Section.Users -> name.isNotBlank() && credential.text.isNotEmpty()
                else -> name.isNotBlank()
            }) {
                Text(stringResource(R.string.profile_save))
            }
        },
    )
}

@Composable
internal fun Field(label: Int, value: String, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(stringResource(label)) }, singleLine = true)
}
