package com.tikara.moonveil.ui.proxy

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.R
import com.tikara.moonveil.core.clash.MihomoRuntimeFactory
import com.tikara.moonveil.core.clash.MihomoRuntimeViewModel
import com.tikara.moonveil.core.model.ProxyGroup

private enum class ProxyMode {
    Rule,
    Global,
    Direct,
}

@Composable
fun ProxyScreen(innerPadding: PaddingValues) {
    var mode by rememberSaveable { mutableStateOf(ProxyMode.Rule) }
    val viewModel: MihomoRuntimeViewModel = viewModel(factory = MihomoRuntimeFactory(LocalContext.current))
    val runtimeState by viewModel.state.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.proxy_title),
            modifier = Modifier.padding(top = 16.dp),
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = stringResource(R.string.proxy_mode_title),
            style = MaterialTheme.typography.titleMedium,
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ProxyMode.entries.forEach { item ->
                FilterChip(
                    selected = mode == item,
                    onClick = {
                        mode = item
                        viewModel.setMode(
                            when (item) {
                                ProxyMode.Rule -> "rule"
                                ProxyMode.Global -> "global"
                                ProxyMode.Direct -> "direct"
                            },
                        )
                    },
                    label = {
                        Text(
                            stringResource(
                                when (item) {
                                    ProxyMode.Rule -> R.string.proxy_mode_rule
                                    ProxyMode.Global -> R.string.proxy_mode_global
                                    ProxyMode.Direct -> R.string.proxy_mode_direct
                                },
                            ),
                        )
                    },
                )
            }
        }
        Card(modifier = Modifier.fillMaxWidth()) {
            ListItem(
                supportingContent = {
                    Text(stringResource(R.string.proxy_core_description))
                },
                overlineContent = {
                    Text(stringResource(R.string.proxy_core_unavailable))
                },
            ) {
                Text(stringResource(R.string.proxy_core_title))
            }
        }
        Text(
            text = stringResource(R.string.proxy_groups_title),
            style = MaterialTheme.typography.titleMedium,
        )
        if (runtimeState.groups.isEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                ListItem {
                    Text(stringResource(R.string.proxy_groups_empty))
                }
            }
        } else {
            runtimeState.groups.forEach { group ->
                ProxyGroupCard(group = group, onSelect = viewModel::selectProxy)
            }
        }
    }
}

@Composable
private fun ProxyGroupCard(
    group: ProxyGroup,
    onSelect: (String, String) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(group.name, style = MaterialTheme.typography.titleMedium)
            Text(
                text = stringResource(
                    R.string.proxy_group_current,
                    group.now ?: stringResource(R.string.proxy_groups_empty),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.proxy_group_nodes),
                modifier = Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.labelLarge,
            )
            group.proxies.forEach { proxy ->
                TextButton(
                    onClick = { onSelect(group.name, proxy) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(proxy)
                }
            }
        }
    }
}
