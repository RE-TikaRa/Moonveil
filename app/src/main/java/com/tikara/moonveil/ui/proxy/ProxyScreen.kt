package com.tikara.moonveil.ui.proxy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.R
import com.tikara.moonveil.core.clash.MihomoRuntimeFactory
import com.tikara.moonveil.core.clash.MihomoRuntimeViewModel
import com.tikara.moonveil.core.clash.RuntimePage
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.ui.config.title

@Composable
fun ProxyScreen(innerPadding: PaddingValues, onConnect: () -> Unit) {
    val viewModel: MihomoRuntimeViewModel = viewModel(factory = MihomoRuntimeFactory(LocalContext.current))
    val state by viewModel.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var fastestFirst by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.show(RuntimePage.Groups) }
    fun label(tag: String) = state.labels[tag] ?: tag
    val targets = state.groups.flatMap { it.testable }.distinct()

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.proxy_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                if (state.core != null && state.core != CoreType.Xray) {
                    if (state.testing.isNotEmpty()) TextButton(onClick = viewModel::cancelTests) {
                        Text(stringResource(R.string.proxy_test_cancel))
                    } else Button(onClick = { viewModel.testDelays(targets) }, enabled = targets.isNotEmpty() && !state.loading) {
                        Text(stringResource(R.string.proxy_test_all))
                    }
                }
                IconButton(onClick = viewModel::refresh, enabled = state.core != null && !state.loading) {
                    Icon(Icons.Filled.Refresh, stringResource(R.string.runtime_refresh))
                }
            }
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state.testTotal > 0) {
                Text(stringResource(R.string.proxy_test_progress, state.testCompleted, state.testTotal),
                    style = MaterialTheme.typography.bodySmall)
                if (state.testing.isNotEmpty()) LinearProgressIndicator(
                    progress = { state.testCompleted.toFloat() / state.testTotal }, modifier = Modifier.fillMaxWidth())
            }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        if (state.core == null) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.proxy_core_unavailable), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.proxy_core_description), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = onConnect) { Text(stringResource(R.string.back_to_home)) }
                    }
                }
            }
            return@LazyColumn
        }
        item {
            Text(state.core?.title().orEmpty(), style = MaterialTheme.typography.titleMedium)
            if (state.modes.size > 1) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (mode in state.modes) {
                        val title = when (mode.lowercase()) {
                            "rule" -> stringResource(R.string.proxy_mode_rule)
                            "global" -> stringResource(R.string.proxy_mode_global)
                            "direct" -> stringResource(R.string.proxy_mode_direct)
                            else -> mode
                        }
                        FilterChip(mode.equals(state.mode, true), { viewModel.setMode(mode) }, { Text(title) })
                    }
                }
            }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.proxy_search)) }, singleLine = true)
            FilterChip(fastestFirst, { fastestFirst = !fastestFirst }, { Text(stringResource(R.string.sort_delay)) })
        }
        if (state.groups.isEmpty() && !state.loading) item { Text(stringResource(R.string.proxy_groups_empty)) }
        state.groups.forEach { group ->
            val selectable = when (state.core) {
                CoreType.SingBox -> group.type == "Selector"
                CoreType.Mihomo -> group.type in setOf("Selector", "URLTest", "Fallback")
                else -> true
            }
            val all = group.proxies.filter { label(it).contains(query, true) || label(group.name).contains(query, true) }
            if (all.isEmpty()) return@forEach
            val members = if (fastestFirst) all.sortedBy { name ->
                group.delays[name]?.takeIf { it >= 0 } ?: Long.MAX_VALUE
            } else all
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label(group.name), style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (group.testable.isNotEmpty()) TextButton(onClick = { viewModel.testDelays(group.testable) },
                        enabled = state.testing.isEmpty()) { Text(stringResource(R.string.proxy_test_group)) }
                }
                val current = group.now
                Text(if (current != null) stringResource(R.string.proxy_group_current, label(current)) else group.type,
                    style = MaterialTheme.typography.bodySmall)
            }
            items(members, key = { "${group.name.length}:${group.name}$it" }) { tag ->
                val delay = group.delays[tag]
                ListItem(
                    modifier = Modifier.selectable(tag == group.now, enabled = selectable,
                        role = Role.RadioButton, onClick = { viewModel.selectProxy(group.name, tag) }),
                    leadingContent = {
                        RadioButton(selected = tag == group.now, enabled = selectable,
                            onClick = null)
                    },
                    trailingContent = {
                        if (tag in state.testing) {
                            CircularProgressIndicator(Modifier.size(24.dp))
                        } else if (tag in targets) {
                            TextButton(onClick = { viewModel.testDelays(listOf(tag)) }, enabled = state.testing.isEmpty()) {
                                Text(when {
                                    delay == null -> stringResource(R.string.test_delay)
                                    delay < 0 -> stringResource(R.string.proxy_unreachable)
                                    else -> "$delay ms"
                                })
                            }
                        } else if (delay != null) {
                            Text(if (delay < 0) stringResource(R.string.proxy_unreachable) else "$delay ms")
                        }
                    },
                ) { Text(label(tag), maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}
