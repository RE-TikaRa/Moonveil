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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tikara.moonveil.R
import com.tikara.moonveil.core.config.ConfigCodec
import com.tikara.moonveil.core.config.ConfigDocument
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

internal fun RouteCondition.summary(): String = when (this) {
    is RouteCondition.All -> children.joinToString(" ∧ ") { it.summary() }
    is RouteCondition.Any -> children.joinToString(" ∨ ") { it.summary() }
    RouteCondition.Always -> "MATCH"
    else -> "${ConfigCodec.encodeCondition(this).getString("type")} · ${valueText()}"
}

@Composable
internal fun RuleEditor(
    document: ConfigDocument,
    rule: RouteRule? = null,
    suggestions: List<RouteCondition> = emptyList(),
    onDismiss: () -> Unit,
    save: (RouteRule) -> Unit,
) {
    val original = rule?.condition ?: suggestions.firstOrNull() ?: RouteCondition.DomainSuffix("")
    val originalType = ConfigCodec.encodeCondition(original).getString("type")
    var type by remember { mutableStateOf(originalType) }
    var value by remember { mutableStateOf(original.valueText()) }
    var action by remember { mutableStateOf(rule?.action ?: RouteAction.Direct) }
    var title by remember { mutableStateOf(rule?.name.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    val types = listOf(
        "domainSuffix" to R.string.config_studio_domain, "domain" to R.string.domain_exact,
        "domainKeyword" to R.string.domain_keyword, "domainRegex" to R.string.domain_regex,
        "ipCidr" to R.string.ip_range, "port" to R.string.port_range, "network" to R.string.network,
        "protocol" to R.string.protocol, "package" to R.string.package_name, "processPath" to R.string.process_path,
        "inbound" to R.string.inbounds_title, "user" to R.string.rule_user, "ruleSet" to R.string.rule_set,
        "geoIp" to R.string.geoip, "geoSite" to R.string.geosite, "always" to R.string.default_rule,
        "all" to R.string.all_conditions, "any" to R.string.any_condition,
    )
    val choices = when (type) {
        "network" -> listOf("tcp" to "TCP", "udp" to "UDP")
        "inbound" -> document.inbounds.map { it.id to it.name }
        "user" -> document.users.map { it.id to it.name }
        "ruleSet" -> document.providers.filter { it.type == "rule" }.map { it.id to it.name }
        else -> null
    }
    fun condition(): RouteCondition = when (type) {
        "always" -> RouteCondition.Always
        "port" -> {
            val range = value.split('-')
            require(range.size <= 2)
            RouteCondition.Port(range.first().toInt(), range.last().toInt())
        }
        "all", "any" -> ConfigCodec.decodeCondition(JSONObject(value).put("type", type))
        else -> ConfigCodec.decodeCondition(JSONObject().put("type", type).put("value", value.trim()))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (rule == null) R.string.config_studio_add_rule_title else R.string.edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(R.string.rule_name, title) { title = it }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((key, label) in types) {
                        FilterChip(key == type, {
                            type = key
                            value = when {
                                key == originalType -> original.valueText()
                                key == "all" || key == "any" -> JSONObject().put("type", key)
                                    .put("children", org.json.JSONArray().put(ConfigCodec.encodeCondition(original))).toString(2)
                                else -> suggestions.find { ConfigCodec.encodeCondition(it).getString("type") == key }?.valueText().orEmpty()
                            }
                        }, { Text(stringResource(label)) })
                    }
                }
                if (choices != null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        choices.forEach { (id, label) ->
                            FilterChip(value == id, { value = id }, { Text(label) })
                        }
                    }
                } else if (type != "always") {
                    OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(),
                        label = { Text(stringResource(types.first { it.first == type }.second)) }, maxLines = 10)
                }
                Text(stringResource(R.string.rule_target), style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(action == RouteAction.Direct, { action = RouteAction.Direct }, { Text(stringResource(R.string.proxy_mode_direct)) })
                    FilterChip(action == RouteAction.Block, { action = RouteAction.Block }, { Text(stringResource(R.string.block)) })
                    document.outbounds.filterNot {
                        it is com.tikara.moonveil.core.config.OutboundDefinition.Direct ||
                            it is com.tikara.moonveil.core.config.OutboundDefinition.Block
                    }.forEach { out ->
                        val target = RouteAction.Outbound(out.id)
                        FilterChip(action == target, { action = target }, { Text(out.name) })
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.profile_cancel)) } },
        confirmButton = {
            Button(onClick = {
                runCatching {
                    val match = condition()
                    val name = title.trim().ifEmpty { match.summary() }
                    rule?.copy(name = name, condition = match, action = action) ?: RouteRule(name = name, condition = match, action = action)
                }.onSuccess(save).onFailure { error = it.message }
            }, enabled = type == "always" || value.isNotBlank()) {
                Text(stringResource(R.string.profile_save))
            }
        },
    )
}
