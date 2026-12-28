package com.tikara.moonveil.ui.provider

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.R
import com.tikara.moonveil.ui.profile.UpdateIntervalField
import com.tikara.moonveil.ui.profile.minutesOrNull
import com.tikara.moonveil.ui.runtime.runtimeViewModel
import com.tikara.moonveil.core.clash.RuntimePage
import com.tikara.moonveil.core.model.ProviderInfo
import com.tikara.moonveil.core.resource.ManagedResource
import com.tikara.moonveil.core.resource.localGeo
import com.tikara.moonveil.core.resource.ResourceKind
import com.tikara.moonveil.core.resource.ResourceViewModel
import com.tikara.moonveil.core.resource.ResourceRepository

@Composable
internal fun resourceViewModel(): ResourceViewModel {
    val context = LocalContext.current.applicationContext
    return viewModel { ResourceViewModel(ResourceRepository(context)) }
}

@Composable
fun ProviderScreen(innerPadding: PaddingValues) {
    val viewModel = runtimeViewModel()
    val resourceViewModel = resourceViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val resources by resourceViewModel.resources.collectAsStateWithLifecycle()
    val error by resourceViewModel.status.collectAsStateWithLifecycle()
    var historyId by rememberSaveable { mutableStateOf<String?>(null) }
    var showResourceDialog by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.show(RuntimePage.Providers) }
    if (showResourceDialog) {
        AddResourceDialog(
            onDismiss = { showResourceDialog = false },
            onSave = { kind, name, type, url, interval, headers ->
                resourceViewModel.save(kind, name, type, url, interval, headers)
                showResourceDialog = false
            },
        )
    }
    resources.find { it.id == historyId }?.let { resource ->
        val versions by remember(resource.id) { resourceViewModel.revisions(resource.id) }
            .collectAsStateWithLifecycle(emptyList())
        AlertDialog(
            onDismissRequest = { historyId = null },
            title = { Text(resource.name) },
            text = {
                LazyColumn {
                    if (versions.isEmpty()) item { Text(stringResource(R.string.provider_no_history)) }
                    items(versions, key = { it.revision }) { version ->
                        ListItem(
                            supportingContent = { Text(version.error ?: java.text.DateFormat.getDateTimeInstance().format(java.util.Date(version.createdAt))) },
                            trailingContent = {
                                if (version.error == null && version.localPath != resource.localPath) {
                                    TextButton(onClick = {
                                        resourceViewModel.restore(resource, version)
                                        historyId = null
                                    }) { Text(stringResource(R.string.restore_version)) }
                                }
                            },
                        ) { Text(stringResource(R.string.config_studio_revision, version.revision)) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { historyId = null }) { Text(stringResource(R.string.profile_editor_close)) }
            },
        )
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text(stringResource(R.string.providers_title), style = MaterialTheme.typography.headlineSmall) }
        (error ?: state.error)?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
        if (state.providers.isNotEmpty()) {
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.provider_runtime_title), style = MaterialTheme.typography.titleMedium)
                    if (state.providers.size > 1) TextButton(onClick = { viewModel.updateProviders(state.providers) },
                        enabled = state.updatingProvider == null) { Text(stringResource(R.string.profiles_update_all)) }
                }
            }
            items(state.providers, key = { it.type + it.name }) { provider ->
                ProviderCard(provider, state.updatingProvider, state.providerErrors[provider.type to provider.name]) {
                    viewModel.updateProviders(listOf(provider))
                }
            }
        }
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.provider_managed_title), style = MaterialTheme.typography.titleMedium)
                Button(onClick = { showResourceDialog = true }) { Text(stringResource(R.string.provider_add)) }
            }
        }
        if (resources.isEmpty()) item { Text(stringResource(R.string.provider_empty)) }
        items(resources, key = ManagedResource::id) { resource ->
            ManagedResourceCard(
                resource = resource,
                onRefresh = { resourceViewModel.refresh(resource) },
                onHistory = { historyId = resource.id },
                onDelete = { resourceViewModel.delete(resource) },
            )
        }
    }
}

@Composable
private fun ProviderCard(provider: ProviderInfo, updating: ProviderInfo?, error: String?, onUpdate: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        ListItem(
            overlineContent = {
                Text(stringResource(if (provider.type == "proxies") R.string.provider_kind_proxy else R.string.provider_kind_rule))
            },
            supportingContent = {
                Column {
                    Text(provider.vehicleType)
                    provider.updatedAt?.let { instant ->
                        if (instant.epochSecond > 0) Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date.from(instant)))
                    }
                    if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                }
            },
            trailingContent = {
                TextButton(onClick = onUpdate, enabled = updating == null) {
                    if (updating == provider) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Text(stringResource(R.string.provider_update))
                }
            },
        ) { Text(provider.name, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
private fun ManagedResourceCard(
    resource: ManagedResource,
    onRefresh: () -> Unit,
    onHistory: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        ListItem(
            overlineContent = { Text(resource.kind.name) },
            supportingContent = {
                Column {
                    if (!resource.localGeo) Text(resource.url.toUri().host.orEmpty())
                    resource.lastSuccessAt?.let { Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it))) }
                    resource.lastFailure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            trailingContent = {
                Column {
                    if (!resource.localGeo) TextButton(onClick = onRefresh) { Text(stringResource(R.string.provider_refresh)) }
                    TextButton(onClick = onHistory) { Text(stringResource(R.string.revision_history)) }
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.provider_delete)) }
                }
            },
        ) { Text(resource.name) }
    }
}

@Composable
private fun AddResourceDialog(
    onDismiss: () -> Unit,
    onSave: (ResourceKind, String, String, String, Long, String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf("yaml") }
    var url by rememberSaveable { mutableStateOf("") }
    var interval by rememberSaveable { mutableStateOf("") }
    val minutes = interval.minutesOrNull()
    var headers by remember { mutableStateOf("") }
    var kindName by rememberSaveable { mutableStateOf(ResourceKind.ProxyProvider.name) }
    val kind = ResourceKind.entries.firstOrNull { it.name == kindName } ?: ResourceKind.ProxyProvider
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.provider_add_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.provider_name)) },
                    singleLine = true,
                )
                Text(stringResource(R.string.provider_kind))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ResourceKind.entries.forEach { item ->
                        FilterChip(
                            selected = item == kind,
                            onClick = {
                                if (kind != item) {
                                    kindName = item.name
                                    type = item.formats.first()
                                }
                            },
                            label = {
                                Text(
                                    when (item) {
                                        ResourceKind.ProxyProvider -> stringResource(R.string.provider_kind_proxy)
                                        ResourceKind.RuleProvider -> stringResource(R.string.provider_kind_rule)
                                        ResourceKind.Geo -> stringResource(R.string.provider_kind_geo)
                                    },
                                )
                            },
                        )
                    }
                }
                Text(stringResource(R.string.provider_type))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    kind.formats.forEach { format ->
                        FilterChip(type == format, { type = format }, { Text(format) })
                    }
                }
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.provider_url)) },
                    singleLine = true,
                )
                UpdateIntervalField(interval) { interval = it }
                OutlinedTextField(value = headers, onValueChange = { headers = it },
                    label = { Text(stringResource(R.string.provider_headers)) })
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.profile_cancel)) } },
        confirmButton = {
            Button(
                onClick = { onSave(kind, name.trim(), type.trim(), url.trim(), requireNotNull(minutes), headers) },
                enabled = name.isNotBlank() && type.isNotBlank() && url.isNotBlank() && minutes != null,
            ) { Text(stringResource(R.string.provider_add)) }
        },
    )
}
