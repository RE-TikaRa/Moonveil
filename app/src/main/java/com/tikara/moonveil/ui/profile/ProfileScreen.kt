package com.tikara.moonveil.ui.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.R
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.model.Profile
import com.tikara.moonveil.core.profile.ProfileRepository
import com.tikara.moonveil.core.profile.ProfileOperation
import com.tikara.moonveil.core.profile.ProfileViewModel
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.runtime.StartRequest
import com.tikara.moonveil.ui.config.ConfigTextEditor
import com.tikara.moonveil.ui.config.title

private enum class ProfileSourceType {
    Url,
    File,
}

@Composable
fun ProfilesScreen(innerPadding: PaddingValues, tun: Boolean, onImported: (String) -> Unit, onStart: (StartRequest) -> Unit) {
    val context = LocalContext.current
    val profileViewModel: ProfileViewModel = viewModel {
        ProfileViewModel(ProfileRepository(context))
    }
    val profiles by profileViewModel.profiles.collectAsStateWithLifecycle()
    val operation by profileViewModel.operation.collectAsStateWithLifecycle()
    val status by RuntimeMonitor.status.collectAsStateWithLifecycle()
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
        AddProfileSheet(
            existing = sourceProfile,
            onDismissRequest = { showAddDialog = false; sourceProfile = null },
            onSave = { profile ->
                val added = sourceProfile == null
                profileViewModel.save(profile) { if (added) onImported(it) }
                showAddDialog = false
                sourceProfile = null
            },
        )
    }
    editingContent?.let { (_, content) ->
        ConfigTextEditor(
            title = stringResource(R.string.profile_editor_title),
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
                            active = status.session?.profileId == profile.id,
                            onUpdate = { profileViewModel.update(profile) },
                            onDelete = { deleting = profile },
                            onSource = { sourceProfile = profile },
                            onShare = { sharing = profile },
                            onEdit = { profileViewModel.readContent(profile) },
                            onStart = { onStart(StartRequest(profile.id, tun)) },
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
    active: Boolean,
    onUpdate: () -> Unit,
    onDelete: () -> Unit,
    onSource: () -> Unit,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onStart: () -> Unit,
) {
    var more by rememberSaveable { mutableStateOf(false) }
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
            Text(profile.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (active) Text(stringResource(R.string.profile_active), color = MaterialTheme.colorScheme.primary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Button(onClick = if (profile.snapshotId == null) onUpdate else onStart, enabled = !updating) {
                    Text(stringResource(when {
                        updating -> R.string.profile_updating
                        profile.snapshotId == null -> R.string.profile_download
                        else -> R.string.home_connect
                    }))
                }
                Box {
                    IconButton(onClick = { more = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more_options)) }
                    DropdownMenu(more, { more = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.edit_source)) },
                            onClick = { more = false; onSource() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.profile_update)) }, enabled = !updating,
                            onClick = { more = false; onUpdate() })
                        if (profile.snapshotId != null) DropdownMenuItem(text = { Text(stringResource(R.string.profile_edit)) },
                            onClick = { more = false; onEdit() })
                        if (profile.source is Profile.Source.Url) DropdownMenuItem(text = { Text(stringResource(R.string.share_qr)) },
                            onClick = { more = false; onShare() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.profile_delete)) }, enabled = !active && !updating,
                            onClick = { more = false; onDelete() })
                    }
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
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddProfileSheet(
    existing: Profile?,
    onDismissRequest: () -> Unit,
    onSave: (Profile) -> Unit,
) {
    val context = LocalContext.current
    val fileName = stringResource(R.string.profile_source_file_summary)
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
    var advanced by rememberSaveable { mutableStateOf(existing?.source is Profile.Source.File) }
    val interval = updateInterval.minutesOrNull()
    val canSave = sourceValue.isNotBlank() && (sourceType == ProfileSourceType.File ||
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

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        Column(Modifier.imePadding().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(if (existing == null) R.string.profile_dialog_title else R.string.edit_source),
                style = MaterialTheme.typography.titleLarge)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (sourceType == ProfileSourceType.File) {
                    OutlinedButton(onClick = {
                        filePicker.launch(arrayOf("application/yaml", "application/json", "text/yaml", "text/plain"))
                    }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.profile_pick_file)) }
                }
                OutlinedTextField(
                    value = sourceValue,
                    onValueChange = { sourceValue = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(if (sourceType == ProfileSourceType.Url)
                        R.string.profile_source_label_url else R.string.profile_source_label_file)) },
                    placeholder = { Text(stringResource(if (sourceType == ProfileSourceType.Url)
                        R.string.profile_source_hint_url else R.string.profile_source_hint_file)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    isError = sourceValue.isNotBlank() && !canSave,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.profile_name_optional)) },
                    placeholder = { Text(stringResource(R.string.profile_name_hint)) },
                    singleLine = true,
                )
                Text(stringResource(R.string.profile_core_title), style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    CoreType.entries.forEachIndexed { index, item ->
                        SegmentedButton(
                            selected = coreType == item,
                            onClick = { coreType = item },
                            enabled = existing?.snapshotId == null,
                            shape = SegmentedButtonDefaults.itemShape(index, CoreType.entries.size),
                        ) { Text(item.title(), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
                Text(stringResource(R.string.import_core_description), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { advanced = !advanced }) {
                    Text(stringResource(if (advanced) R.string.hide_advanced else R.string.show_advanced))
                }
                if (advanced) {
                    Text(stringResource(R.string.profile_source_type), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(sourceType == ProfileSourceType.Url, { sourceType = ProfileSourceType.Url },
                            { Text(stringResource(R.string.profile_source_url)) })
                        FilterChip(sourceType == ProfileSourceType.File, { sourceType = ProfileSourceType.File },
                            { Text(stringResource(R.string.profile_source_file)) })
                    }
                    UpdateIntervalField(updateInterval) { updateInterval = it }
                    if (sourceType == ProfileSourceType.Url) {
                        OutlinedTextField(userAgent, { userAgent = it }, modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.user_agent)) }, singleLine = true)
                        ListItem(trailingContent = { Switch(throughProxy, { throughProxy = it }) }) {
                            Text(stringResource(R.string.update_through_proxy))
                        }
                    }
                }
                if (!advanced && interval == null) Text(stringResource(R.string.interval_invalid), color = MaterialTheme.colorScheme.error)
                if (sourceValue.isNotBlank() && !canSave) {
                    Text(stringResource(R.string.profile_invalid), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
            }
            Button(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                onClick = {
                    val source = if (sourceType == ProfileSourceType.Url) {
                        Profile.Source.Url(sourceValue.trim())
                    } else {
                        Profile.Source.File(sourceValue.trim())
                    }
                    val title = name.trim().ifBlank {
                        if (source is Profile.Source.Url) source.value.toUri().host.orEmpty()
                        else fileName
                    }
                    onSave(
                        (existing ?: Profile(name = title, source = source)).copy(
                            name = title,
                            userAgent = userAgent.trim(),
                            throughProxy = throughProxy,
                            source = source,
                            coreType = coreType,
                            updateIntervalMinutes = requireNotNull(interval),
                        ),
                    )
                },
                enabled = canSave && interval != null,
            ) {
                Text(stringResource(if (existing == null) R.string.profile_add_download else R.string.profile_save))
            }
        }
    }
}

internal fun String.minutesOrNull(): Long? =
    if (isEmpty()) 0 else toLongOrNull()?.takeIf { it in 0..Long.MAX_VALUE / 60_000 }

@Composable
internal fun UpdateIntervalField(value: String, change: (String) -> Unit) {
    val minutes = value.minutesOrNull()
    val minimum = android.app.job.JobInfo.getMinPeriodMillis() / 60_000
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), singleLine = true, isError = minutes == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        label = { Text(stringResource(R.string.profile_update_interval)) },
        supportingText = {
            Text(when {
                minutes == null -> stringResource(R.string.interval_invalid)
                minutes in 1 until minimum -> stringResource(R.string.interval_minimum, minimum)
                else -> stringResource(R.string.profile_update_interval_hint)
            })
        })
}
