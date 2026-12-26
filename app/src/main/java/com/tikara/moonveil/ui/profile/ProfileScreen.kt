package com.tikara.moonveil.ui.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.core.net.toUri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.R
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.model.Profile
import com.tikara.moonveil.core.profile.ProfileRepository
import com.tikara.moonveil.core.profile.ProfileOperation
import com.tikara.moonveil.core.profile.ProfileViewModel
import com.tikara.moonveil.core.runtime.StartRequest

private enum class ProfileSourceType {
    Url,
    File,
}

@Composable
fun ProfilesScreen(innerPadding: PaddingValues, onStart: (StartRequest) -> Unit) {
    val context = LocalContext.current
    val profileViewModel: ProfileViewModel = viewModel {
        ProfileViewModel(ProfileRepository(context))
    }
    val profiles by profileViewModel.profiles.collectAsStateWithLifecycle()
    val operation by profileViewModel.operation.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var sourceProfile by remember { mutableStateOf<Profile?>(null) }
    var deleting by remember { mutableStateOf<Profile?>(null) }
    var sharing by remember { mutableStateOf<Profile?>(null) }

    val updatedMessage = stringResource(R.string.profile_updated)
    val updateFailedMessage = stringResource(R.string.profile_update_failed)
    val updatingProfileId = (operation as? ProfileOperation.Updating)?.id
    val editingContent by profileViewModel.editingContent.collectAsStateWithLifecycle()
    LaunchedEffect(operation) {
        when (val event = operation) {
            ProfileOperation.Succeeded -> {
                snackbarHostState.showSnackbar(updatedMessage)
                profileViewModel.clearOperation()
            }
            is ProfileOperation.Failed -> {
                snackbarHostState.showSnackbar(event.detail.ifBlank { updateFailedMessage })
                profileViewModel.clearOperation()
            }
            else -> Unit
        }
    }

    sharing?.let { profile -> SubscriptionCode(profile) { sharing = null } }
    deleting?.let { profile ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            text = { Text(stringResource(R.string.delete_document, profile.name)) },
            confirmButton = {
                Button(onClick = { profileViewModel.delete(profile); deleting = null }) { Text(stringResource(R.string.profile_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.profile_cancel)) } },
        )
    }
    if (showAddDialog || sourceProfile != null) {
        AddProfileDialog(
            existing = sourceProfile,
            onDismissRequest = { showAddDialog = false; sourceProfile = null },
            onSave = { profile ->
                profileViewModel.save(profile)
                showAddDialog = false
                sourceProfile = null
            },
        )
    }
    editingContent?.let { (_, content) ->
        ProfileEditorDialog(
            content = content,
            onDismiss = profileViewModel::closeEditor,
            onSave = profileViewModel::writeContent,
        )
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { screenPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(screenPadding)
                .padding(horizontal = 16.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.profiles_title),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Button(onClick = { showAddDialog = true }) {
                    Text(stringResource(R.string.profiles_add))
                }
            }

            if (profiles.isEmpty()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Text(
                            text = stringResource(R.string.profiles_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(R.string.profiles_empty_description),
                            modifier = Modifier.padding(top = 8.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(profiles, key = Profile::id) { profile ->
                        ProfileCard(
                            profile = profile,
                            updating = updatingProfileId == profile.id,
                            onUpdate = { profileViewModel.update(profile) },
                            onDelete = { deleting = profile },
                            onSource = { sourceProfile = profile },
                            onShare = { sharing = profile },
                            onEdit = { profileViewModel.readContent(profile) },
                            onStartTun = { onStart(StartRequest(profile.id, true)) },
                            onStart = { onStart(StartRequest(profile.id, false)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileCard(
    profile: Profile,
    updating: Boolean,
    onUpdate: () -> Unit,
    onDelete: () -> Unit,
    onSource: () -> Unit,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onStartTun: () -> Unit,
    onStart: () -> Unit,
) {
    val sourceLabel = when (profile.source) {
        is Profile.Source.File -> stringResource(R.string.profile_source_file_summary)
        is Profile.Source.Url -> stringResource(R.string.profile_source_url_summary)
    }
    val sourceValue = when (val source = profile.source) {
        is Profile.Source.File -> source.path
        is Profile.Source.Url -> source.value.toUri().host.orEmpty()
    }
    val coreLabel = when (profile.coreType) {
        CoreType.Mihomo -> stringResource(R.string.profile_core_mihomo)
        CoreType.Xray -> stringResource(R.string.profile_core_xray)
        CoreType.SingBox -> stringResource(R.string.profile_core_sing_box)
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(profile.name, style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = onSource) { Text(stringResource(R.string.edit_source)) }
                if (profile.source is Profile.Source.Url) {
                    TextButton(onClick = onShare) { Text(stringResource(R.string.share_qr)) }
                }
                if (profile.snapshotId != null) {
                    TextButton(onClick = onStart) {
                        Text(stringResource(R.string.profile_start))
                    }
                    if (profile.coreType.supportsTun) {
                        TextButton(onClick = onStartTun) {
                            Text(stringResource(R.string.profile_start_tun))
                        }
                    }
                    TextButton(onClick = onEdit) {
                        Text(stringResource(R.string.profile_edit))
                    }
                }
                TextButton(onClick = onUpdate, enabled = !updating) {
                    Text(stringResource(R.string.profile_update))
                }
                TextButton(onClick = onDelete) {
                    Text(stringResource(R.string.profile_delete))
                }
            }
            profile.lastUpdatedAt?.let { time ->
                Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(time)),
                    style = MaterialTheme.typography.bodySmall)
            }
            Text(
                text = stringResource(R.string.profile_core_summary, coreLabel),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = sourceLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = sourceValue,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (profile.updateIntervalMinutes > 0) {
                Text(
                    text = stringResource(
                        R.string.profile_update_interval_summary,
                        profile.updateIntervalMinutes,
                    ),
                    modifier = Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AddProfileDialog(
    existing: Profile?,
    onDismissRequest: () -> Unit,
    onSave: (Profile) -> Unit,
) {
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var sourceValue by rememberSaveable { mutableStateOf(when (val previous = existing?.source) {
        is Profile.Source.Url -> previous.value
        is Profile.Source.File -> previous.path
        null -> ""
    }) }
    var sourceType by rememberSaveable {
        mutableStateOf(if (existing?.source is Profile.Source.File) ProfileSourceType.File else ProfileSourceType.Url)
    }
    var coreType by rememberSaveable { mutableStateOf(existing?.coreType ?: CoreType.Mihomo) }
    var updateInterval by rememberSaveable { mutableStateOf(existing?.updateIntervalMinutes?.toString().orEmpty()) }
    var userAgent by rememberSaveable { mutableStateOf(existing?.userAgent.orEmpty()) }
    var throughProxy by rememberSaveable { mutableStateOf(existing?.throughProxy == true) }
    val canSave = name.isNotBlank() && sourceValue.isNotBlank() && (sourceType == ProfileSourceType.File ||
        sourceValue.trim().toUri().let { it.scheme in setOf("http", "https") && !it.host.isNullOrBlank() })
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (_: SecurityException) {
            }
            sourceType = ProfileSourceType.File
            sourceValue = uri.toString()
        }
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(if (existing == null) R.string.profile_dialog_title else R.string.edit_source)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.profile_name_label)) },
                    placeholder = { Text(stringResource(R.string.profile_name_hint)) },
                    singleLine = true,
                )
                if (sourceType == ProfileSourceType.File) {
                    OutlinedButton(
                        onClick = {
                            filePicker.launch(
                                arrayOf(
                                    "application/yaml",
                                    "application/json",
                                    "text/yaml",
                                    "text/plain",
                                ),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.profile_pick_file))
                    }
                }
                Text(
                    text = stringResource(R.string.profile_source_type),
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = sourceType == ProfileSourceType.Url,
                        onClick = { sourceType = ProfileSourceType.Url },
                        label = { Text(stringResource(R.string.profile_source_url)) },
                    )
                    FilterChip(
                        selected = sourceType == ProfileSourceType.File,
                        onClick = { sourceType = ProfileSourceType.File },
                        label = { Text(stringResource(R.string.profile_source_file)) },
                    )
                }
                Text(
                    text = stringResource(R.string.profile_core_title),
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CoreType.entries.forEach { item ->
                        FilterChip(
                            selected = coreType == item,
                            onClick = { coreType = item },
                            enabled = existing?.snapshotId == null,
                            label = {
                                Text(
                                    when (item) {
                                        CoreType.Mihomo -> stringResource(R.string.profile_core_mihomo)
                                        CoreType.Xray -> stringResource(R.string.profile_core_xray)
                                        CoreType.SingBox -> stringResource(R.string.profile_core_sing_box)
                                    },
                                )
                            },
                        )
                    }
                }
                OutlinedTextField(
                    value = sourceValue,
                    onValueChange = { sourceValue = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = {
                        Text(
                            stringResource(
                                if (sourceType == ProfileSourceType.Url) {
                                    R.string.profile_source_label_url
                                } else {
                                    R.string.profile_source_label_file
                                },
                            ),
                        )
                    },
                    placeholder = {
                        Text(
                            stringResource(
                                if (sourceType == ProfileSourceType.Url) {
                                    R.string.profile_source_hint_url
                                } else {
                                    R.string.profile_source_hint_file
                                },
                            ),
                        )
                    },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = updateInterval,
                    onValueChange = { updateInterval = it.filter(Char::isDigit) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.profile_update_interval)) },
                    placeholder = { Text(stringResource(R.string.profile_update_interval_hint)) },
                    singleLine = true,
                )
                if (sourceType == ProfileSourceType.Url) {
                    OutlinedTextField(userAgent, { userAgent = it }, modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.user_agent)) }, singleLine = true)
                    ListItem(trailingContent = { Switch(throughProxy, { throughProxy = it }) }) {
                        Text(stringResource(R.string.update_through_proxy))
                    }
                }
                if (!canSave) {
                    Text(
                        text = stringResource(R.string.profile_invalid),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.profile_cancel))
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val source = if (sourceType == ProfileSourceType.Url) {
                        Profile.Source.Url(sourceValue.trim())
                    } else {
                        Profile.Source.File(sourceValue.trim())
                    }
                    onSave(
                        (existing ?: Profile(name = name.trim(), source = source)).copy(
                            name = name.trim(),
                            userAgent = userAgent.trim(),
                            throughProxy = throughProxy,
                            source = source,
                            coreType = coreType,
                            updateIntervalMinutes = updateInterval.toLongOrNull() ?: 0,
                        ),
                    )
                },
                enabled = canSave,
            ) {
                Text(stringResource(R.string.profile_save))
            }
        },
    )
}

@Composable
private fun ProfileEditorDialog(
    content: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var editedContent by remember(content) { mutableStateOf(content) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profile_editor_title)) },
        text = {
            OutlinedTextField(
                value = editedContent,
                onValueChange = { editedContent = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 12,
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.profile_editor_close))
            }
        },
        confirmButton = {
            Button(onClick = { onSave(editedContent) }) {
                Text(stringResource(R.string.profile_editor_save))
            }
        },
    )
}
