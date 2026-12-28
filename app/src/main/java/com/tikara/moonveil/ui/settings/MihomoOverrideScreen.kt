package com.tikara.moonveil.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tikara.moonveil.R
import com.tikara.moonveil.core.config.InputKind
import com.tikara.moonveil.core.config.MihomoField
import com.tikara.moonveil.core.config.metaSections
import com.tikara.moonveil.core.config.mihomoFields
import com.tikara.moonveil.core.config.overrideSections
import com.tikara.moonveil.core.settings.AppSettingsViewModel
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.model.CoreType
import kotlinx.coroutines.launch

@Composable
internal fun MihomoOverrideScreen(
    padding: PaddingValues, model: AppSettingsViewModel, meta: Boolean, search: String,
    dnsOnly: Boolean = false, back: () -> Unit,
) {
    val settings = model.settings.collectAsStateWithLifecycle().value ?: return
    val error by model.error.collectAsStateWithLifecycle()
    val runtime by RuntimeMonitor.status.collectAsStateWithLifecycle()
    val values = settings.mihomo
    val sections = when {
        meta -> metaSections
        dnsOnly -> overrideSections.filterKeys { it == R.string.override_dns }
        else -> overrideSections
    }
    val resources = LocalResources.current
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf(search) }
    val title = stringResource(when {
        meta -> R.string.mihomo_meta_settings
        dnsOnly -> R.string.settings_dns_title
        else -> R.string.mihomo_override_settings
    })
    val field = editing?.let { mihomoFields[it] }
    BackHandler { if (editing != null) editing = null else back() }

    Column(Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = 16.dp)) {
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (dnsOnly || runtime.session?.coreType == CoreType.Mihomo) {
            runtime.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        if (field != null) {
            FieldEditor(field, values[field.path], { editing = null }) {
                model.setMihomo(mapOf(field.path to it)) { editing = null }
            }
            return@Column
        }
        if (editing == "age") {
            AgeKeyHelper { editing = null }
            return@Column
        }
        val changed = values.filterKeys { path -> sections.values.any { group -> group.any { it.path == path } } }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = back) { Text(stringResource(R.string.settings_title)) }
            TextButton(enabled = changed.isNotEmpty(), onClick = {
                model.setMihomo(changed.mapValues { null }) {
                    scope.launch {
                        val result = snackbar.showSnackbar(resources.getString(R.string.overrides_reset, title),
                            resources.getString(R.string.undo), duration = SnackbarDuration.Short)
                        if (result == SnackbarResult.ActionPerformed) model.setMihomo(changed)
                    }
                }
            }) { Text(stringResource(R.string.clear_override)) }
        }
        LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 16.dp)) {
            item { Text(title, style = MaterialTheme.typography.headlineSmall) }
            if (!dnsOnly) item { Text(stringResource(R.string.override_scope), style = MaterialTheme.typography.bodyMedium) }
            item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.settings_search)) })
            }
            val term = query.trim().takeUnless { it.equals(title, true) }.orEmpty()
            var found = false
            if (dnsOnly) {
                runtime.session?.dns?.let { dns ->
                    item {
                        ListItem(supportingContent = {
                            Text(dns.servers.joinToString(" · "), maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }) { Text(stringResource(R.string.dns_active, dns.mode, dns.policies)) }
                    }
                }
                if (listOf(R.string.settings_dns_enabled, R.string.settings_dns_nameserver, R.string.settings_dns_mode,
                        R.string.dns_summary).any { resources.getString(it).contains(term, true) }) {
                    found = true
                    item { SharedDns(model) }
                }
            }
            for ((section, fields) in sections) {
                val filtered = fields.filter {
                    resources.getString(section).contains(term, true) || resources.getString(it.label).contains(term, true) ||
                        it.path.contains(term, true)
                }
                if (filtered.isEmpty()) continue
                found = true
                item { Text(stringResource(if (dnsOnly) R.string.dns_overrides else section), style = MaterialTheme.typography.titleMedium) }
                items(filtered, key = { it.path }) { option ->
                    val enabled = when (section) {
                        R.string.override_dns -> option.path == "dns.enable" || values["dns.enable"] != "false"
                        R.string.meta_sniffer -> option.path == "sniffer.enable" || values["sniffer.enable"] != "false"
                        else -> true
                    }
                    val value = values[option.path]
                    val label = stringResource(option.label)
                    if (option.kind == InputKind.Toggle || option.kind == InputKind.Choice) {
                        Text(label, style = MaterialTheme.typography.titleSmall)
                        val choices = option.choices.ifEmpty { listOf("true", "false") }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (choice in listOf(null) + choices) {
                                FilterChip(value == choice, { model.setMihomo(mapOf(option.path to choice)) },
                                    label = { Text(choiceLabel(option.path, choice)) }, enabled = enabled)
                            }
                        }
                    } else {
                        ListItem(modifier = Modifier.clickable(enabled) { editing = option.path }, supportingContent = {
                            val summary = when {
                                !enabled -> stringResource(R.string.disabled)
                                value == null -> stringResource(R.string.inherit)
                                value.isEmpty() -> stringResource(R.string.override_empty)
                                option.sensitive -> "••••••"
                                else -> value.replace("\n", " · ")
                            }
                            Text(summary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }) { Text(label) }
                    }
                }
            }
            if (meta && (resources.getString(R.string.meta_geo_files).contains(term, true) ||
                    com.tikara.moonveil.core.resource.ResourceKind.Geo.formats.any { it.contains(term, true) })) {
                found = true
                item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { GeoFiles() } }
            }
            if (meta && resources.getString(R.string.meta_age_helper).contains(term, true)) {
                found = true
                item { ListItem(modifier = Modifier.clickable { editing = "age" }, supportingContent = { Text("X25519 · Hybrid") }) {
                    Text(stringResource(R.string.meta_age_helper))
                } }
            }
            if (!found) item { TextButton(onClick = { query = "" }) { Text(stringResource(R.string.show_all_settings)) } }
        }
        SnackbarHost(snackbar)
    }
}

@Composable
private fun SharedDns(model: AppSettingsViewModel) {
    val settings = model.settings.collectAsStateWithLifecycle().value ?: return
    var enabled by rememberSaveable(settings.dnsEnabled) { mutableStateOf(settings.dnsEnabled) }
    var mode by rememberSaveable(settings.dnsMode) { mutableStateOf(settings.dnsMode) }
    var servers by rememberSaveable(settings.dnsNameserver) { mutableStateOf(settings.dnsNameserver) }
    val changed = enabled != settings.dnsEnabled || mode != settings.dnsMode || servers.trim() != settings.dnsNameserver
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ListItem(supportingContent = { Text(stringResource(R.string.settings_dns_description)) },
            trailingContent = { Switch(enabled, { enabled = it }) }
        ) { Text(stringResource(R.string.settings_dns_enabled)) }
        if (enabled) {
            Text(stringResource(R.string.settings_dns_mode), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("fake-ip", "redir-host").forEach { value ->
                    FilterChip(mode == value, { mode = value }, { Text(value) })
                }
            }
            OutlinedTextField(servers, { servers = it }, Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                label = { Text(stringResource(R.string.settings_dns_nameserver)) },
                isError = servers.isBlank(), maxLines = 5)
        }
        if (changed) Button(onClick = {
            if (enabled) model.setDns(true, mode, servers.trim())
            else model.setDns(false, settings.dnsMode, settings.dnsNameserver)
        },
            enabled = !enabled || servers.isNotBlank()) { Text(stringResource(R.string.settings_dns_save)) }
    }
}

@Composable
private fun choiceLabel(path: String, value: String?) = when (value) {
    null -> stringResource(R.string.inherit)
    "true" -> stringResource(if (path == "dns.enable") R.string.dns_force else R.string.enabled)
    "false" -> stringResource(if (path == "dns.enable") R.string.dns_builtin else R.string.disabled)
    "direct" -> stringResource(R.string.proxy_mode_direct)
    "global" -> stringResource(R.string.proxy_mode_global)
    "rule" -> stringResource(R.string.proxy_mode_rule)
    "strict" -> stringResource(R.string.process_on_demand)
    "always" -> stringResource(R.string.process_always)
    "off", "normal" -> stringResource(R.string.disabled)
    "blacklist" -> stringResource(R.string.fake_exclude)
    "whitelist" -> stringResource(R.string.fake_include)
    else -> value
}

@Composable
private fun FieldEditor(field: MihomoField, initial: String?, cancel: () -> Unit, save: (String?) -> Unit) {
    val secret = remember { TextFieldState(if (field.path == "secret") initial.orEmpty() else "") }
    var draft by rememberSaveable(field.path) { mutableStateOf(if (field.path == "secret") "" else initial.orEmpty()) }
    val value = if (field.path == "secret") secret.text.toString() else draft
    val valid = remember(value) { runCatching { field.parse(value) }.isSuccess }
    val hint = when {
        field.kind == InputKind.Port -> R.string.override_port_hint
        field.kind == InputKind.Endpoint -> R.string.override_endpoint_hint
        field.kind == InputKind.Entries -> R.string.override_entries_hint
        field.path == "authentication" -> R.string.override_auth_hint
        field.path == "secret" -> R.string.override_secret_hint
        field.path.endsWith(".ports") -> R.string.override_ranges_hint
        field.multiline -> R.string.override_lines_hint
        else -> R.string.override_empty_hint
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(field.label), style = MaterialTheme.typography.titleLarge)
            Text(field.path, style = MaterialTheme.typography.bodySmall)
            if (field.path == "external-controller-tls") Text(stringResource(R.string.override_tls_hint))
            if (field.path in setOf("redir-port", "tproxy-port")) Text(stringResource(R.string.transparent_port_hint))
            if (field.path == "secret") {
                OutlinedSecureTextField(secret, Modifier.fillMaxWidth(), isError = !valid,
                    supportingText = { Text(stringResource(hint)) })
            } else OutlinedTextField(value, { draft = it }, Modifier.fillMaxWidth(), isError = !valid,
                supportingText = { Text(stringResource(hint)) }, singleLine = !field.multiline,
                minLines = if (field.multiline) 3 else 1, maxLines = if (field.multiline) 8 else 1,
                keyboardOptions = KeyboardOptions(keyboardType = when {
                    field.sensitive -> KeyboardType.Password
                    field.kind == InputKind.Port -> KeyboardType.Number
                    else -> KeyboardType.Uri
                }))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = cancel) { Text(stringResource(R.string.profile_cancel)) }
            TextButton(onClick = { save(null) }, enabled = initial != null) { Text(stringResource(R.string.inherit)) }
            Button(onClick = { save(value) }, enabled = valid && value != initial) { Text(stringResource(R.string.profile_save)) }
        }
    }
}
