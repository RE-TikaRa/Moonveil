package com.tikara.moonveil.ui.runtime

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.R
import com.tikara.moonveil.core.clash.MihomoRuntimeFactory
import com.tikara.moonveil.core.clash.MihomoRuntimeViewModel
import com.tikara.moonveil.core.model.ConnectionInfo
import com.tikara.moonveil.core.model.LogEntry
import com.tikara.moonveil.core.model.RuleInfo

@Composable
fun RulesScreen(innerPadding: PaddingValues) {
    val viewModel: MihomoRuntimeViewModel = viewModel(factory = MihomoRuntimeFactory(LocalContext.current))
    val state by viewModel.state.collectAsStateWithLifecycle()
    val emptyText = stringResource(R.string.rules_empty)
    RuntimeHeader(
        title = stringResource(R.string.rules_title),
        innerPadding = innerPadding,
        error = state.error,
        onRefresh = viewModel::refresh,
    ) {
        if (state.rules.isEmpty()) {
            emptyRuntimeCard(emptyText)
        } else {
            items(state.rules) { rule -> RuleCard(rule) }
        }
    }
    LaunchedEffect(Unit) { viewModel.refresh() }
}

@Composable
fun ConnectionsScreen(innerPadding: PaddingValues) {
    val viewModel: MihomoRuntimeViewModel = viewModel(factory = MihomoRuntimeFactory(LocalContext.current))
    val state by viewModel.state.collectAsStateWithLifecycle()
    val emptyText = stringResource(R.string.connections_empty)
    RuntimeHeader(
        title = stringResource(R.string.connections_title),
        innerPadding = innerPadding,
        error = state.error,
        onRefresh = viewModel::refresh,
    ) {
        if (state.connections.isEmpty()) {
            emptyRuntimeCard(emptyText)
        } else {
            items(state.connections, key = ConnectionInfo::id) { connection ->
                ConnectionCard(connection) { viewModel.closeConnection(connection.id) }
            }
        }
    }
    LaunchedEffect(Unit) { viewModel.refresh() }
}

@Composable
fun LogsScreen(innerPadding: PaddingValues) {
    val viewModel: MihomoRuntimeViewModel = viewModel(factory = MihomoRuntimeFactory(LocalContext.current))
    val state by viewModel.state.collectAsStateWithLifecycle()
    val emptyText = stringResource(R.string.logs_empty)
    RuntimeHeader(
        title = stringResource(R.string.logs_title),
        innerPadding = innerPadding,
        error = state.error,
        onRefresh = viewModel::refresh,
    ) {
        if (state.logs.isEmpty()) {
            emptyRuntimeCard(emptyText)
        } else {
            items(state.logs) { log -> LogCard(log) }
        }
    }
    LaunchedEffect(Unit) { viewModel.refresh() }
}

@Composable
private fun RuntimeHeader(
    title: String,
    innerPadding: PaddingValues,
    error: String?,
    onRefresh: () -> Unit,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            IconButton(onClick = onRefresh) {
                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.runtime_refresh))
            }
        }
        if (error != null) {
            Text(
                text = "${stringResource(R.string.runtime_error)}: $error",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.emptyRuntimeCard(text: String) {
    item {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun RuleCard(rule: RuleInfo) {
    ListItem(
        overlineContent = { Text(rule.type) },
        supportingContent = { Text(rule.payload) },
    ) {
        Text(rule.policy)
    }
}

@Composable
private fun ConnectionCard(connection: ConnectionInfo, onClose: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        ListItem(
            overlineContent = { Text(connection.source) },
            supportingContent = {
                Text(connection.destination + " · " + connection.rule)
            },
            trailingContent = {
                TextButton(onClick = onClose) {
                    Text(stringResource(R.string.connection_close))
                }
            },
        ) { Text(connection.chains.joinToString(" → ")) }
    }
}

@Composable
private fun LogCard(log: LogEntry) {
    ListItem(
        overlineContent = { Text(log.level) },
    ) { Text(log.message) }
}
