package com.tikara.moonveil.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tikara.moonveil.R
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.model.CoreState
import com.tikara.moonveil.core.runtime.LocalProxy
import com.tikara.moonveil.core.runtime.RuntimeStatus
import com.tikara.moonveil.ui.config.title
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreen(
    innerPadding: PaddingValues,
    status: RuntimeStatus,
    documents: List<ConfigDocument>,
    selected: ConfigDocument?,
    tunEnabled: Boolean,
    onTunChange: (Boolean) -> Unit,
    onSelect: (String) -> Unit,
    onConnect: () -> Unit,
    onStop: () -> Unit,
    onReload: () -> Unit,
    onConfigure: () -> Unit,
    onSubscribe: () -> Unit,
    onImport: () -> Unit,
    onProxies: () -> Unit,
    onConnections: () -> Unit,
    loading: Boolean = false,
) {
    val session = status.session
    val starting = status.state == CoreState.Starting
    val available = selected != null && (selected.source == null || selected.nativeSnapshotId != null)
    val mode = session?.tunEnabled ?: tunEnabled
    var choosing by rememberSaveable { mutableStateOf(false) }

    if (choosing) {
        ModalBottomSheet(
            onDismissRequest = { choosing = false },
            sheetState = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
        ) {
                Text(stringResource(R.string.home_choose_profile), Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.titleLarge)
                LazyColumn(Modifier.selectableGroup(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                    items(documents, key = ConfigDocument::id) { document ->
                        val ready = document.source == null || document.nativeSnapshotId != null
                        ListItem(
                            modifier = Modifier.selectable(selected?.id == document.id, enabled = ready,
                                role = Role.RadioButton, onClick = { onSelect(document.id); choosing = false }),
                            leadingContent = { RadioButton(selected?.id == document.id, onClick = null, enabled = ready) },
                            supportingContent = {
                                Text(if (ready) document.targetCore.title() else stringResource(R.string.update_first))
                            },
                        ) { Text(document.name, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (session != null || selected != null) Surface {
                Button(
                    onClick = when {
                        session != null -> onStop
                        available -> onConnect
                        else -> onConfigure
                    },
                    enabled = !starting && !loading,
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                ) {
                    if (starting) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Text(stringResource(when {
                        session != null -> R.string.home_disconnect
                        available -> R.string.home_connect
                        else -> R.string.home_manage_profiles
                    }))
                }
            }
        },
    ) { screenPadding ->
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding).padding(screenPadding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Image(painterResource(R.drawable.moonveil_icon), stringResource(R.string.moonveil_icon_description), Modifier.size(48.dp))
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(when {
                        starting -> R.string.home_connecting
                        session != null -> R.string.home_connected
                        status.state is CoreState.Failed -> R.string.vpn_service_notification_error
                        else -> R.string.home_stopped
                    }), style = MaterialTheme.typography.headlineSmall)
                    if (session != null) {
                        Text(session.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(stringResource(if (session.tunEnabled) R.string.home_mode_vpn else R.string.home_mode_proxy) +
                            " · " + session.coreType.title(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val traffic by RuntimeMonitor.traffic.collectAsStateWithLifecycle()
                        traffic?.let { sample ->
                            val context = LocalContext.current
                            fun format(bytes: Long) = android.text.format.Formatter.formatShortFileSize(context, bytes)
                            Text("↑ ${format(sample.totals.upload)}   ↓ ${format(sample.totals.download)}",
                                style = MaterialTheme.typography.titleMedium)
                            if (sample.uploadRate != null && sample.downloadRate != null) {
                                Text("↑ ${format(sample.uploadRate)}/s   ↓ ${format(sample.downloadRate)}/s",
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    status.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (starting) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (session != null) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = onProxies) { Text(stringResource(R.string.home_choose_proxy)) }
                            TextButton(onClick = onConnections) { Text(stringResource(R.string.nav_connections)) }
                            TextButton(onClick = onReload, enabled = !starting) { Text(stringResource(R.string.home_runtime_reload)) }
                        }
                    }
                }
            }
        }
        if (loading) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.profiles_loading))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
        } else if (documents.isEmpty()) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.home_welcome_title), style = MaterialTheme.typography.titleLarge)
                        Text(stringResource(R.string.home_welcome_description), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = onSubscribe, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.add_subscription)) }
                        OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.import_file)) }
                        TextButton(onClick = onConfigure) { Text(stringResource(R.string.home_manage_profiles)) }
                    }
                }
            }
        } else {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.home_selected_profile), style = MaterialTheme.typography.titleMedium)
                        Text(selected?.name.orEmpty(), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        selected?.let { Text(it.targetCore.title(), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (!available) Text(stringResource(R.string.update_first), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (session != null && selected?.id != session.profileId) {
                            Button(onClick = onConnect, enabled = available && !starting) { Text(stringResource(R.string.home_switch_profile)) }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { choosing = true }, enabled = !starting) {
                                Text(stringResource(R.string.home_choose_profile))
                            }
                            TextButton(onClick = onConfigure) { Text(stringResource(R.string.home_manage_profiles)) }
                        }
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.home_connection_mode), style = MaterialTheme.typography.titleMedium)
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            listOf(true to R.string.home_mode_vpn, false to R.string.home_mode_proxy).forEachIndexed { index, (value, label) ->
                                SegmentedButton(selected = mode == value, onClick = { onTunChange(value) },
                                    shape = SegmentedButtonDefaults.itemShape(index, 2), enabled = session == null && !starting) {
                                    Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        Text(stringResource(when {
                            session != null -> R.string.home_mode_disconnect_hint
                            mode -> R.string.home_mode_vpn_description
                            else -> R.string.home_mode_proxy_description
                        }), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (session != null) item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.home_proxy_settings), style = MaterialTheme.typography.titleMedium)
                    PacExport(session.localProxies)
                }
            }
        }
    }
    }
}

@Composable
private fun PacExport(proxies: List<LocalProxy>) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var selection by remember(proxies) { mutableIntStateOf(0) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-ns-proxy-autoconfig")) { uri ->
        val pac = pending
        pending = null
        if (uri != null && pac != null) scope.launch {
            error = withContext(Dispatchers.IO) {
                try {
                    val output = resolver.openOutputStream(uri, "wt") ?: return@withContext true
                    output.bufferedWriter().use { it.write(pac) }
                    false
                } catch (_: java.io.IOException) {
                    true
                } catch (_: SecurityException) {
                    true
                }
            }
        }
    }
    if (proxies.isEmpty()) {
        Text(stringResource(R.string.pac_no_listener), style = MaterialTheme.typography.bodySmall)
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        proxies.forEachIndexed { index, proxy ->
            val protocol = if (proxy.socks) "SOCKS5" else "HTTP"
            FilterChip(index == selection, { selection = index }, { Text("$protocol ${proxy.address}") })
        }
    }
    TextButton(onClick = {
        error = false
        pending = proxies[selection].pac()
        save.launch("moonveil.pac")
    }) { Text(stringResource(R.string.pac_export)) }
    if (error) Text(stringResource(R.string.pac_export_error), color = MaterialTheme.colorScheme.error)
}
