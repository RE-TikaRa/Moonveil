package com.tikara.moonveil.ui.proxy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Tab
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tikara.moonveil.R
import com.tikara.moonveil.ui.runtime.runtimeViewModel
import com.tikara.moonveil.core.clash.RuntimePage
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.runtime.ProxyLayout
import com.tikara.moonveil.core.runtime.ProxyOrder

private fun LazyGridScope.section(content: @Composable () -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }) { Column(Modifier.fillMaxWidth()) { content() } }
}

@Composable
fun ProxyScreen(innerPadding: PaddingValues, onConnect: () -> Unit) {
    val viewModel = runtimeViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val layout by viewModel.layout.collectAsStateWithLifecycle(ProxyLayout())
    val status by viewModel.status.collectAsStateWithLifecycle()
    val session = status.session
    LaunchedEffect(Unit) { viewModel.show(RuntimePage.Groups) }
    val titles = state.groups.firstOrNull()?.titles.orEmpty()
    fun label(tag: String) = state.labels[tag] ?: titles[tag] ?: tag
    val targets = state.groups.flatMapTo(linkedSetOf()) { it.testable }
    val direct = state.core == CoreType.Mihomo && state.mode.equals("direct", true)
    val groups = state.visibleGroups(layout.selectorsOnly)
    var selected by rememberSaveable(session?.profileId, state.mode) { mutableStateOf<String?>(null) }
    val initial = if (state.mode.equals("global", true)) "GLOBAL" else layout.group
    val active = groups.firstOrNull { it.name == (selected ?: initial) } ?: groups.firstOrNull()
    val searching = query.isNotBlank()

    LazyVerticalGrid(
        columns = GridCells.Fixed(layout.columns),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        section {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.proxy_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                if (state.core != null && state.core != CoreType.Xray && (!direct || state.testing.isNotEmpty())) {
                    if (state.testing.isNotEmpty()) TextButton(onClick = viewModel::cancelTests) {
                        Text(stringResource(R.string.proxy_test_cancel))
                    } else Button(onClick = { viewModel.testDelays(targets.toList()) }, enabled = targets.isNotEmpty() && !state.loading) {
                        Text(stringResource(R.string.proxy_test_all))
                    }
                }
                IconButton(onClick = viewModel::refresh, enabled = state.core != null && !state.loading) {
                    Icon(Icons.Filled.Refresh, stringResource(R.string.runtime_refresh))
                }
            }
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state.testing.isNotEmpty()) {
                Text(stringResource(R.string.proxy_test_progress, state.tested.size, state.testTotal),
                    style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { state.tested.size.toFloat() / state.testTotal }, modifier = Modifier.fillMaxWidth())
            } else if (state.tested.isNotEmpty() && !direct) {
                val failed = state.failedProxies(targets)
                val reachable = state.tested.values.count { it > 0 }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.proxy_test_result, reachable, state.tested.size),
                        color = if (reachable == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (failed.isNotEmpty()) TextButton(onClick = { viewModel.testDelays(failed) }, enabled = !state.loading) {
                        Text(stringResource(R.string.proxy_test_retry))
                    }
                }
            }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        if (state.core == null) {
            section {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.proxy_core_unavailable), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.proxy_core_description), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = onConnect) { Text(stringResource(R.string.back_to_home)) }
                    }
                }
            }
            return@LazyVerticalGrid
        }
        section {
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
                    if (state.core == CoreType.Mihomo && session != null && !session.defaultMode.equals(state.mode, true)) {
                        TextButton(onClick = { viewModel.setMode(session.defaultMode) }) { Text(stringResource(R.string.proxy_reset_mode)) }
                    }
                }
            }
        }
        if (direct) {
            section { Text(stringResource(R.string.proxy_direct_hint)) }
            return@LazyVerticalGrid
        }
        section {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.proxy_search)) }, singleLine = true)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                ProxyOrder.entries.forEachIndexed { index, option ->
                    val label = when (option) {
                        ProxyOrder.Default -> R.string.proxy_order_default
                        ProxyOrder.Name -> R.string.proxy_order_name
                        ProxyOrder.Latency -> R.string.proxy_order_latency
                    }
                    SegmentedButton(selected = layout.order == option, onClick = { viewModel.setLayout(layout.copy(order = option)) },
                        shape = SegmentedButtonDefaults.itemShape(index, ProxyOrder.entries.size)) {
                        Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(R.string.proxy_single, R.string.proxy_double, R.string.proxy_triple).forEachIndexed { index, label ->
                    SegmentedButton(selected = layout.columns == index + 1, onClick = { viewModel.setLayout(layout.copy(columns = index + 1)) },
                        shape = SegmentedButtonDefaults.itemShape(index, 3), icon = {}) {
                        Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (state.core == CoreType.Mihomo && state.groups.any { !it.hidden && it.type != "Selector" }) {
                FilterChip(layout.selectorsOnly, { viewModel.setLayout(layout.copy(selectorsOnly = !layout.selectorsOnly)) }, { Text(stringResource(R.string.proxy_selectors_only)) })
            }
            if (!searching && groups.size > 1) {
                PrimaryScrollableTabRow(selectedTabIndex = groups.indexOf(active)) {
                    for (group in groups) Tab(selected = group == active, onClick = {
                        selected = group.name
                        if (!state.mode.equals("global", true)) viewModel.setLayout(layout.copy(group = group.name))
                    },
                        text = { Text(label(group.name), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            }
        }
        var matched = false
        for (group in groups) {
            if (!searching && group != active) continue
            val selectable = when (state.core) {
                CoreType.SingBox -> group.type == "Selector"
                CoreType.Mihomo -> group.type in setOf("Selector", "URLTest", "Fallback")
                else -> true
            }
            val all = if (!searching || label(group.name).contains(query, true)) group.proxies
                else group.proxies.filter { it.contains(query, true) || label(it).contains(query, true) ||
                    group.subtitles[it]?.contains(query, true) == true }
            if (all.isEmpty()) continue
            matched = true
            val members = when (layout.order) {
                ProxyOrder.Default -> all
                ProxyOrder.Name -> all.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, ::label))
                ProxyOrder.Latency -> all.sortedBy { group.delays[it]?.takeIf { ms -> ms > 0 } ?: Long.MAX_VALUE }
            }
            section {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label(group.name), style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (group.groupTargets.isNotEmpty()) TextButton(onClick = { viewModel.testDelays(group.groupTargets, group) },
                        enabled = state.testing.isEmpty()) { Text(stringResource(R.string.proxy_test_group)) }
                }
                val current = group.now
                Text(if (current != null) stringResource(R.string.proxy_group_current, label(current)) else group.type,
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            items(members, key = { "${group.name.length}:${group.name}$it" }) { tag ->
                val delay = group.delays[tag]
                val checked = tag == group.now
                val colors = MaterialTheme.colorScheme
                val subtitle = group.subtitles[tag]?.takeIf { it.isNotBlank() }
                Surface(
                    modifier = Modifier.fillMaxWidth().selectable(checked, enabled = selectable,
                        role = Role.RadioButton, onClick = { if (!checked) viewModel.selectProxy(group.name, tag) }),
                    shape = MaterialTheme.shapes.medium,
                    color = if (checked) colors.primaryContainer else colors.surfaceContainer,
                ) {
                    val info: @Composable () -> Unit = {
                        if (tag in state.testing) CircularProgressIndicator(Modifier.size(24.dp))
                        else if (tag in targets) {
                            TextButton(onClick = { viewModel.testDelays(listOf(tag)) }, enabled = state.testing.isEmpty()) {
                                Text(when {
                                    delay == null -> stringResource(R.string.test_delay)
                                    delay < 0 -> stringResource(R.string.proxy_unreachable)
                                    else -> "$delay ms"
                                }, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        } else {
                            val child = state.groups.firstOrNull { it.name == tag }?.now
                            if (child != null) Text(label(child), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium)
                            if (delay != null && tag in group.groupTargets) {
                                Text(if (delay > 0) "$delay ms" else stringResource(R.string.proxy_unreachable),
                                    style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    if (layout.columns == 1) {
                        Row(Modifier.padding(horizontal = 12.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(label(tag), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            info()
                        }
                    } else {
                        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            val lines = if (subtitle == null) 2 else 1
                            Text(label(tag), Modifier.padding(top = 4.dp), minLines = lines, maxLines = lines,
                                style = MaterialTheme.typography.bodyMedium, overflow = TextOverflow.Ellipsis)
                            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.labelSmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) { info() }
                        }
                    }
                }
            }
        }
        if (!matched && !state.loading) section {
            if (searching) TextButton(onClick = { query = "" }) { Text(stringResource(R.string.proxy_clear_search)) }
            else Text(stringResource(R.string.proxy_groups_empty))
        }
    }
}
