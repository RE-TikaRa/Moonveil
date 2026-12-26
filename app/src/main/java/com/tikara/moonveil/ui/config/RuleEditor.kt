package com.tikara.moonveil.ui.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tikara.moonveil.R
import com.tikara.moonveil.core.config.ConfigCodec
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigValidator
import com.tikara.moonveil.core.config.OutboundDefinition
import com.tikara.moonveil.core.config.RouteAction
import com.tikara.moonveil.core.config.RouteCondition
import com.tikara.moonveil.core.config.RouteRule
import org.json.JSONObject

internal fun RouteCondition.valueText(): String = when (this) {
    RouteCondition.Always -> ""
    is RouteCondition.Port -> if (start == end) start.toString() else "$start-$end"
    is RouteCondition.All, is RouteCondition.Any -> ConfigCodec.encodeCondition(this).toString(2)
    else -> ConfigCodec.encodeCondition(this).getString("value")
}

private val types = mapOf(
    "domainSuffix" to R.string.config_studio_domain, "domain" to R.string.domain_exact,
    "domainKeyword" to R.string.domain_keyword, "domainRegex" to R.string.domain_regex,
    "ipCidr" to R.string.ip_range, "port" to R.string.port_range, "network" to R.string.network,
    "protocol" to R.string.protocol, "package" to R.string.package_name, "processPath" to R.string.process_path,
    "inbound" to R.string.inbounds_title, "user" to R.string.rule_user, "ruleSet" to R.string.rule_set,
    "geoIp" to R.string.geoip, "geoSite" to R.string.geosite, "always" to R.string.default_rule,
    "all" to R.string.all_conditions, "any" to R.string.any_condition,
)

internal fun RouteCondition.summary(document: ConfigDocument, text: (Int) -> String): String = when (this) {
    is RouteCondition.All -> children.joinToString(" ∧ ", "(", ")") { it.summary(document, text) }
    is RouteCondition.Any -> children.joinToString(" ∨ ", "(", ")") { it.summary(document, text) }
    is RouteCondition.Inbound -> "${text(R.string.inbounds_title)} · ${document.inbounds.firstOrNull { it.id == inboundId }?.name.orEmpty()}"
    is RouteCondition.User -> "${text(R.string.rule_user)} · ${document.users.firstOrNull { it.id == userId }?.name.orEmpty()}"
    is RouteCondition.RuleSet -> "${text(R.string.rule_set)} · ${document.providers.firstOrNull { it.id == providerId }?.name.orEmpty()}"
    RouteCondition.Always -> text(R.string.default_rule)
    else -> "${text(types.getValue(ConfigCodec.encodeCondition(this).getString("type")))} · ${valueText()}"
}

private class InvalidCondition(val messageId: Int) : IllegalArgumentException()

internal class ConditionDraft(private val original: RouteCondition = RouteCondition.DomainSuffix("")) {
    var type by mutableStateOf(ConfigCodec.encodeCondition(original).getString("type"))
        private set
    var value by mutableStateOf(if (logical) "" else original.valueText())
    val children = mutableStateListOf<ConditionDraft>()
    val logical get() = type == "all" || type == "any"

    init {
        val terms = when (original) {
            is RouteCondition.All -> original.children
            is RouteCondition.Any -> original.children
            else -> emptyList()
        }
        terms.mapTo(children, ::ConditionDraft)
    }

    fun select(key: String, suggestions: List<RouteCondition>) {
        if (key == type) return
        if (key == "all" || key == "any") {
            if (children.isEmpty() && type != "always" && value.isNotBlank()) {
                children.add(ConditionDraft().also { it.type = type; it.value = value })
            }
        } else {
            value = (listOf(original) + suggestions).firstOrNull {
                ConfigCodec.encodeCondition(it).getString("type") == key
            }?.valueText().orEmpty()
        }
        type = key
    }

    fun build(): RouteCondition {
        val input = value.trim()
        if (!logical && type != "always" && input.isEmpty()) throw InvalidCondition(R.string.rule_empty_condition)
        return when (type) {
            "always" -> RouteCondition.Always
            "port" -> {
                val range = input.split('-').map { it.trim().toIntOrNull() ?: throw InvalidCondition(R.string.rule_port_format) }
                if (range.size > 2 || range.first() !in 1..65535 || range.last() !in range.first()..65535) {
                    throw InvalidCondition(R.string.rule_port_invalid)
                }
                RouteCondition.Port(range.first(), range.last())
            }
            "all", "any" -> {
                if (children.isEmpty()) throw InvalidCondition(R.string.rule_child_required)
                val terms = children.map { it.build() }
                if (type == "all") RouteCondition.All(terms) else RouteCondition.Any(terms)
            }
            else -> ConfigCodec.decodeCondition(JSONObject().put("type", type).put("value", input))
        }
    }
}

@Composable
internal fun RuleEditor(
    document: ConfigDocument,
    rule: RouteRule? = null,
    suggestions: List<RouteCondition> = emptyList(),
    allowDefault: Boolean = false,
    saving: Boolean = false,
    onDismiss: () -> Unit,
    save: (RouteRule) -> Unit,
) {
    val original = rule?.condition ?: suggestions.firstOrNull() ?: RouteCondition.DomainSuffix("")
    val root = remember { ConditionDraft(original) }
    val path = remember { mutableStateListOf(root) }
    val draft = path.last()
    val type = draft.type
    var action by remember { mutableStateOf(rule?.action ?: RouteAction.Direct) }
    val targetId = (action as? RouteAction.Outbound)?.outboundId
    val target = document.outbounds.find { it.id == targetId }
    var title by remember { mutableStateOf(rule?.name.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    val strings = LocalResources.current
    val choices = when (type) {
        "network" -> listOf("tcp" to "TCP", "udp" to "UDP")
        "inbound" -> document.inbounds.map { it.id to it.name }
        "user" -> document.users.map { it.id to it.name }
        "ruleSet" -> document.providers.filter { it.type == "rule" }.map { it.id to it.name }
        else -> null
    }
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(if (rule == null) R.string.config_studio_add_rule_title else R.string.edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (draft == root) Field(R.string.rule_name, title) { title = it }
                else TextButton(onClick = { path.removeAt(path.lastIndex); error = null }) {
                    Text(stringResource(R.string.parent_condition))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((key, label) in types) {
                        if (key == "always" && (!allowDefault || draft != root)) continue
                        FilterChip(key == type, {
                            draft.select(key, suggestions)
                            error = null
                        }, { Text(stringResource(label)) })
                    }
                }
                if (draft.logical) {
                    draft.children.forEachIndexed { index, child ->
                        val label = stringResource(types.getValue(child.type))
                        val text = runCatching { child.build().summary(document, strings::getString) }.getOrNull() ?: label
                        ListItem(trailingContent = {
                            FlowRow {
                                TextButton(onClick = { path.add(child); error = null }) { Text(stringResource(R.string.edit)) }
                                TextButton(onClick = { draft.children.removeAt(index) }) { Text(stringResource(R.string.profile_delete)) }
                            }
                        }) { Text(text) }
                    }
                    TextButton(onClick = {
                        val child = ConditionDraft()
                        draft.children.add(child)
                        path.add(child)
                        error = null
                    }) { Text(stringResource(R.string.add_condition)) }
                } else if (choices != null) {
                    if (choices.isEmpty()) Text(stringResource(R.string.no_matching_objects))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        choices.forEach { (id, label) ->
                            FilterChip(draft.value == id, { draft.value = id }, { Text(label) })
                        }
                    }
                } else if (type != "always") {
                    OutlinedTextField(draft.value, { draft.value = it }, Modifier.fillMaxWidth(),
                        label = { Text(stringResource(types.getValue(type))) }, singleLine = true)
                }
                if (draft == root) {
                    Text(stringResource(R.string.rule_target), style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(action == RouteAction.Direct || target is OutboundDefinition.Direct, { action = RouteAction.Direct }, { Text(stringResource(R.string.proxy_mode_direct)) })
                        FilterChip(action == RouteAction.Block || target is OutboundDefinition.Block, { action = RouteAction.Block }, { Text(stringResource(R.string.block)) })
                        document.outbounds.filterNot { it is OutboundDefinition.Direct || it is OutboundDefinition.Block }.forEach { out ->
                            FilterChip(targetId == out.id, { action = RouteAction.Outbound(out.id) }, { Text(out.name) })
                        }
                    }
                }
                if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text(stringResource(R.string.profile_cancel)) } },
        confirmButton = {
            Button(onClick = {
                runCatching {
                    val match = draft.build()
                    val name = title.trim().ifEmpty { match.summary(document, strings::getString) }
                    val updated = rule?.copy(name = name, condition = match, action = action)
                        ?: RouteRule(name = name, condition = match, action = action)
                    ConfigValidator.validate(document.copy(routeRules = listOf(updated))).requireValid()
                    updated
                }.onSuccess {
                    if (draft == root) save(it) else {
                        path.removeAt(path.lastIndex)
                        error = null
                    }
                }.onFailure { error = if (it is InvalidCondition) strings.getString(it.messageId) else it.message }
            }, enabled = !saving && (draft.logical || type == "always" || draft.value.isNotBlank())) {
                Text(stringResource(if (draft == root) R.string.profile_save else R.string.condition_done))
            }
        },
    )
}
