package com.tikara.moonveil.ui.access

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.R
import com.tikara.moonveil.core.access.AccessMode
import com.tikara.moonveil.core.access.AppAccessStore
import com.tikara.moonveil.core.access.AppAccessViewModel
import com.tikara.moonveil.core.access.AppSort
import com.tikara.moonveil.core.access.InstalledApp
import com.tikara.moonveil.core.access.importPackages
import com.tikara.moonveil.core.access.networkApps
import com.tikara.moonveil.core.access.visibleApps
import com.tikara.moonveil.core.profile.moonveilDataStore
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.vpn.MoonveilVpnService
import kotlinx.coroutines.launch

@Composable
fun AppAccessScreen(innerPadding: PaddingValues) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val model = viewModel { AppAccessViewModel(AppAccessStore(context.moonveilDataStore)) }
    val settings by model.settings.collectAsStateWithLifecycle()
    val status by RuntimeMonitor.status.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val apps by produceState<List<InstalledApp>?>(null, context) { value = context.networkApps() }
    val visible = remember(apps, settings, query) { settings.visibleApps(apps.orEmpty(), query.trim()) }
    val names = visible.mapTo(mutableSetOf(), InstalledApp::packageName)
    val selected = settings.packages
    val enabled = settings.mode != AccessMode.All
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clipboard = context.getSystemService(ClipboardManager::class.java)

    fun replace(next: Set<String>) {
        menu = false
        if (next == selected) return
        model.select { next }
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(resources.getString(R.string.access_count, next.size),
                resources.getString(R.string.undo), duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) model.select { selected }
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(innerPadding).padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AccessMode.entries.forEach { mode ->
                        FilterChip(settings.mode == mode, { model.set(AppAccessStore.modeKey, mode.name) },
                            { Text(stringResource(mode.labelRes())) })
                    }
                }
                if (status.session?.tunEnabled == true) {
                    TextButton(onClick = { context.startService(MoonveilVpnService.reloadIntent(context)) }) {
                        Text(stringResource(R.string.access_apply))
                    }
                }
            }
            item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.access_search)) }, singleLine = true)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    AppSort.entries.forEachIndexed { i, sort ->
                        SegmentedButton(selected = settings.sort == sort, onClick = { model.set(AppAccessStore.sortKey, sort.name) },
                            shape = SegmentedButtonDefaults.itemShape(i, AppSort.entries.size), icon = {}) {
                            Text(stringResource(sort.labelRes()), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(settings.reverse, { model.set(AppAccessStore.reverseKey, !settings.reverse) },
                        { Text(stringResource(R.string.access_reverse)) })
                    FilterChip(settings.system, { model.set(AppAccessStore.systemKey, !settings.system) },
                        { Text(stringResource(R.string.access_system)) })
                }
                if (enabled) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.access_count, selected.size), Modifier.weight(1f))
                    Box {
                        IconButton(onClick = { menu = true }, enabled = apps != null) {
                            Icon(Icons.Filled.MoreVert, stringResource(R.string.more_options))
                        }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.access_select_all)) },
                                enabled = names.isNotEmpty(), onClick = { replace(selected + names) })
                            DropdownMenuItem(text = { Text(stringResource(R.string.access_none)) },
                                enabled = names.any(selected::contains), onClick = { replace(selected - names) })
                            DropdownMenuItem(text = { Text(stringResource(R.string.access_invert)) },
                                enabled = names.isNotEmpty(), onClick = { replace((selected - names) + (names - selected)) })
                            DropdownMenuItem(text = { Text(stringResource(R.string.access_import)) }, onClick = {
                                menu = false
                                val text = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                val next = text.importPackages(apps.orEmpty().mapTo(mutableSetOf(), InstalledApp::packageName))
                                if (next != null) replace(next) else scope.launch {
                                    snackbar.showSnackbar(resources.getString(R.string.access_invalid))
                                }
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.access_export)) },
                                enabled = selected.isNotEmpty(), onClick = {
                                    menu = false
                                    clipboard.setPrimaryClip(ClipData.newPlainText("packages", selected.sorted().joinToString("\n")))
                                })
                        }
                    }
                }
                if (settings.mode == AccessMode.AllowList && selected.isEmpty()) {
                    Text(stringResource(R.string.access_empty), color = MaterialTheme.colorScheme.error)
                }
                if (apps == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (visible.isEmpty()) TextButton(onClick = {
                    query = ""
                    model.set(AppAccessStore.systemKey, true)
                }) { Text(stringResource(R.string.access_show_all)) }
            }
            items(visible, key = InstalledApp::packageName) { app ->
                val checked = app.packageName in selected
                ListItem(
                    modifier = Modifier.toggleable(checked, enabled = enabled, role = Role.Checkbox) { on ->
                        snackbar.currentSnackbarData?.dismiss()
                        model.select { if (on) it + app.packageName else it - app.packageName }
                    },
                    supportingContent = { Text(app.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    trailingContent = { Checkbox(checked, onCheckedChange = null, enabled = enabled) },
                ) { Text(app.label, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

private fun AppSort.labelRes() = when (this) {
    AppSort.Name -> R.string.proxy_order_name
    AppSort.Package -> R.string.access_package
    AppSort.Installed -> R.string.access_installed
    AppSort.Updated -> R.string.access_updated
}

private fun AccessMode.labelRes(): Int = when (this) {
    AccessMode.All -> R.string.access_mode_all
    AccessMode.AllowList -> R.string.access_mode_allow_list
    AccessMode.DenyList -> R.string.access_mode_deny_list
}
