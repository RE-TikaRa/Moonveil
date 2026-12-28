package com.tikara.moonveil.ui.settings

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tikara.moonveil.R
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.settings.AppSettingsViewModel
import com.tikara.moonveil.ui.access.AppAccessScreen

@Composable
internal fun NetworkSettingsScreen(padding: PaddingValues, model: AppSettingsViewModel, back: () -> Unit) {
    val settings = model.settings.collectAsStateWithLifecycle().value ?: return
    val runtime by RuntimeMonitor.status.collectAsStateWithLifecycle()
    var applications by rememberSaveable { mutableStateOf(false) }
    val editable = runtime.session == null && runtime.state != com.tikara.moonveil.core.model.CoreState.Starting
    BackHandler { if (applications) applications = false else back() }
    if (applications) {
        Column(Modifier.fillMaxSize().padding(padding)) {
            TextButton(onClick = { applications = false }) { Text(stringResource(R.string.settings_network_title)) }
            AppAccessScreen(PaddingValues())
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { TextButton(onClick = back) { Text(stringResource(R.string.settings_title)) } }
        item { Text(stringResource(R.string.settings_network_title), style = MaterialTheme.typography.headlineSmall) }
        item {
            if (!editable) Text(stringResource(R.string.network_disconnect_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
            ListItem(supportingContent = { Text(stringResource(R.string.settings_tun_description)) }, trailingContent = {
                Switch(settings.tunEnabled, model::setTunEnabled, enabled = editable)
            }) { Text(stringResource(R.string.settings_tun_title)) }
        }
        item {
            Text(stringResource(R.string.vpn_options), style = MaterialTheme.typography.titleMedium)
            val enabled = editable && settings.tunEnabled
            ListItem(trailingContent = { Switch(settings.bypassLan, {
                model.setNetwork(settings.ipv4Enabled, settings.ipv6Enabled, it)
            }, enabled = enabled) }) { Text(stringResource(R.string.settings_bypass_lan)) }
            ListItem(supportingContent = { Text(stringResource(R.string.dns_hijacking_description)) }, trailingContent = {
                Switch(settings.dnsHijacking, { model.setVpn(it, settings.allowBypass, settings.systemProxy, settings.tunStack) }, enabled = enabled)
            }) { Text(stringResource(R.string.dns_hijacking)) }
            ListItem(supportingContent = { Text(stringResource(R.string.allow_bypass_description)) }, trailingContent = {
                Switch(settings.allowBypass, { model.setVpn(settings.dnsHijacking, it, settings.systemProxy, settings.tunStack) }, enabled = enabled)
            }) { Text(stringResource(R.string.allow_bypass)) }
            ListItem(trailingContent = { Switch(settings.ipv4Enabled, {
                model.setNetwork(it, settings.ipv6Enabled, settings.bypassLan)
            }, enabled = enabled && settings.ipv6Enabled) }) { Text(stringResource(R.string.settings_ipv4_title)) }
            ListItem(trailingContent = { Switch(settings.ipv6Enabled, {
                model.setNetwork(settings.ipv4Enabled, it, settings.bypassLan)
            }, enabled = enabled && settings.ipv4Enabled) }) { Text(stringResource(R.string.settings_ipv6_title)) }
            ListItem(supportingContent = { Text(stringResource(R.string.system_proxy_description)) }, trailingContent = {
                Switch(settings.systemProxy, { model.setVpn(settings.dnsHijacking, settings.allowBypass, it, settings.tunStack) }, enabled = enabled)
            }) { Text(stringResource(R.string.system_proxy)) }
        }
        item {
            Text(stringResource(R.string.tun_stack), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.tun_stack_description), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("system" to "System", "gvisor" to "gVisor", "mixed" to "Mixed", "mips" to "Mips").forEach { (key, title) ->
                    FilterChip(settings.tunStack == key, { model.setVpn(settings.dnsHijacking, settings.allowBypass, settings.systemProxy, key) },
                        { Text(title) }, enabled = editable && settings.tunEnabled)
                }
            }
        }
        item {
            TextButton(onClick = { applications = true }) { Text(stringResource(R.string.settings_access_title)) }
            if (Build.VERSION.SDK_INT >= 37) LocalNetworkPermission()
        }
    }
}
