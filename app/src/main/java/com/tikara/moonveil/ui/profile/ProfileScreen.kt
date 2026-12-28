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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import com.tikara.moonveil.core.runtime.RuntimeLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tikara.moonveil.R
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigSource
import com.tikara.moonveil.core.profile.ProfileOperation
import com.tikara.moonveil.core.profile.ProfileViewModel
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.runtime.StartRequest
import com.tikara.moonveil.ui.config.title

private enum class ProfileSourceType {
    Url,
    File,
}

@Composable
fun ProfilesScreen(
    innerPadding: PaddingValues,
    tun: Boolean,
    profileViewModel: ProfileViewModel,
    profiles: List<ConfigDocument>,
    onEdit: (ConfigDocument) -> Unit,
    onImported: (String) -> Unit,
    onStart: (StartRequest) -> Unit,
) {
    val remote = profiles.filter { it.source?.remote == true }
    val operation by profileViewModel.operation.collectAsStateWithLifecycle()
    val status by RuntimeMonitor.status.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var sourceProfile by remember { mutableStateOf<ConfigDocument?>(null) }
    var deleting by remember { mutableStateOf<ConfigDocument?>(null) }
    var sharing by remember { mutableStateOf<ConfigDocument?>(null) }

    val updatedMessage = stringResource(R.string.profile_updated)
    val updateFailedMessage = stringResource(R.string.profile_update_failed)
    val updating = operation as? ProfileOperation.Updating
    val failures by profileViewModel.failures.collectAsStateWithLifecycle()
    val failedMessage = stringResource(R.string.profiles_failed, (operation as? ProfileOperation.Finished)?.failed ?: 0)
    LaunchedEffect(operation) {
        val message = when (val event = operation) {
            is ProfileOperation.Finished -> if (event.failed == 0) updatedMessage else failedMessage
            is ProfileOperation.Failed -> event.detail.ifBlank { updateFailedMessage }
            else -> return@LaunchedEffect
        }
        snackbarHostState.showSnackbar(message)
        profileViewModel.clearOperation()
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
                profileViewModel.save(profile)
                showAddDialog = false
                sourceProfile = null
                if (added) onImported(profile.id)
            },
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
            FlowRow(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (remote.size > 1) OutlinedButton(
                    onClick = { profileViewModel.update(remote) },
                    enabled = updating == null,
                ) {
                    if (updating != null && updating.total > 1) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("${updating.index} / ${updating.total}", Modifier.padding(start = 8.dp))
                    } else Text(stringResource(R.string.profiles_update_all))
                }
                Button(onClick = { showAddDialog = true }, enabled = updating == null) {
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
                    items(profiles, key = ConfigDocument::id) { profile ->
                        ProfileCard(
                            profile = profile,
                            updatingId = updating?.id,
                            error = failures[profile.id]?.ifBlank { updateFailedMessage },
                            active = status.session?.profileId == profile.id,
                            onUpdate = { profileViewModel.update(listOf(profile)) },
                            onDelete = { deleting = profile },
                            onSource = { sourceProfile = profile },
                            onShare = { sharing = profile },
                            onEdit = { onEdit(profile) },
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
    profile: ConfigDocument,
    updatingId: String?,
    error: String?,
    active: Boolean,
    onUpdate: () -> Unit,
    onDelete: () -> Unit,
    onSource: () -> Unit,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onStart: () -> Unit,
) {
    var more by rememberSaveable { mutableStateOf(false) }
    val updating = updatingId == profile.id
    val source = requireNotNull(profile.source)
    val sourceLabel = stringResource(if (source.remote) R.string.profile_source_url_summary else R.string.profile_source_file_summary)
    val sourceValue = if (source.remote) source.location.toUri().host.orEmpty() else source.location
    val coreLabel = profile.targetCore.title()

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(profile.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (error != null) Text(error, color = MaterialTheme.colorScheme.error, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (active) Text(stringResource(R.string.profile_active), color = MaterialTheme.colorScheme.primary)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (profile.nativeSnapshotId != null) Button(onClick = onStart, enabled = !updating) {
                    Text(stringResource(R.string.home_connect))
                }
                OutlinedButton(onClick = onUpdate, enabled = updatingId == null) {
                    if (updating) {
                        val label = stringResource(R.string.profile_updating)
                        CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = label }, strokeWidth = 2.dp)
                    } else Text(stringResource(if (profile.nativeSnapshotId == null) R.string.profile_download else R.string.profile_update))
                }
                Box {
                    IconButton(onClick = { more = true }, enabled = updatingId == null) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more_options)) }
                    DropdownMenu(more, { more = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.edit_source)) },
                            onClick = { more = false; onSource() })
                        if (profile.nativeSnapshotId != null) DropdownMenuItem(text = { Text(stringResource(R.string.profile_edit)) },
                            onClick = { more = false; onEdit() })
                        if (source.remote) DropdownMenuItem(text = { Text(stringResource(R.string.share_qr)) },
                            onClick = { more = false; onShare() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.profile_delete)) }, enabled = !active,
                            onClick = { more = false; onDelete() })
                    }
                }
            }
            val context = LocalContext.current
            if (source.download != null || source.upload != null) {
                val used = (source.download ?: 0) + (source.upload ?: 0)
                val value = android.text.format.Formatter.formatShortFileSize(context, used)
                val total = source.total
                if (total != null) {
                    Text(stringResource(R.string.subscription_quota, value,
                        android.text.format.Formatter.formatShortFileSize(context, total)))
                    LinearProgressIndicator(progress = { (used.toFloat() / total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                } else Text(stringResource(R.string.subscription_used, value))
            }
            source.expiresAt?.let { time ->
                Text(stringResource(R.string.subscription_expires,
                    java.text.DateFormat.getDateInstance().format(java.util.Date(time))),
                    color = if (time <= System.currentTimeMillis()) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            source.lastUpdatedAt?.let { time ->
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
            if (source.intervalMinutes > 0) {
                Text(
                    text = stringResource(
                        R.string.profile_update_interval_summary,
                        source.intervalMinutes,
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
    existing: ConfigDocument?,
    incoming: ConfigDocument? = null,
    onDismissRequest: () -> Unit,
    onSave: suspend (ConfigDocument) -> Unit,
) {
    val context = LocalContext.current
    val fileName = stringResource(R.string.profile_source_file_summary)
    val initial = existing ?: incoming
    var name by rememberSaveable { mutableStateOf(initial?.name.orEmpty()) }
    val previous = initial?.source
    var sourceValue by rememberSaveable { mutableStateOf(previous?.location.orEmpty()) }
    var sourceType by rememberSaveable {
        mutableStateOf(if (previous?.remote == false) ProfileSourceType.File else ProfileSourceType.Url)
    }
    var coreType by rememberSaveable { mutableStateOf(initial?.targetCore ?: CoreType.Mihomo) }
    val initialInterval = previous?.takeUnless { incoming != null && it.useServerInterval && it.intervalMinutes == 0L }
        ?.intervalMinutes?.toString().orEmpty()
    var updateInterval by rememberSaveable { mutableStateOf(initialInterval) }
    var userAgent by rememberSaveable { mutableStateOf(previous?.userAgent.orEmpty()) }
    var throughProxy by rememberSaveable { mutableStateOf(previous?.throughProxy == true) }
    var advanced by rememberSaveable { mutableStateOf(previous?.remote == false || incoming != null && updateInterval.isNotEmpty()) }
    var identity by rememberSaveable { mutableStateOf(previous?.identity) }
    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var discard by rememberSaveable { mutableStateOf(false) }
    val changed by rememberUpdatedState(name != initial?.name.orEmpty() || sourceValue != previous?.location.orEmpty() ||
        coreType != (initial?.targetCore ?: CoreType.Mihomo) || updateInterval != initialInterval ||
        userAgent != previous?.userAgent.orEmpty() || throughProxy != (previous?.throughProxy == true) ||
        identity != previous?.identity || (sourceType == ProfileSourceType.File) != (previous?.remote == false))
    fun canDismiss(): Boolean {
        if (saving) return false
        if (changed) discard = true
        return !changed
    }
    if (discard) AlertDialog(
        onDismissRequest = { discard = false },
        title = { Text(stringResource(R.string.profile_unsaved)) },
        confirmButton = { TextButton(onClick = onDismissRequest) { Text(stringResource(R.string.profile_discard)) } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text(stringResource(R.string.profile_continue)) } },
    )
    fun persist(uri: android.net.Uri): Boolean = try {
        context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        permissionDenied = false
        true
    } catch (_: SecurityException) {
        permissionDenied = true
        false
    }
    val identityPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && persist(uri)) identity = uri.toString()
    }
    val interval = updateInterval.minutesOrNull()
    val canSave = sourceValue.isNotBlank() && (if (sourceType == ProfileSourceType.File) {
        sourceValue.startsWith("content://") || sourceValue.startsWith('/')
    } else sourceValue.trim().toUri().let { it.scheme in setOf("http", "https") && !it.host.isNullOrBlank() })
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null && persist(uri)) {
            sourceType = ProfileSourceType.File
            sourceValue = uri.toString()
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (canDismiss()) onDismissRequest() },
        sheetState = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            confirmValueChange = { it != SheetValue.Hidden || canDismiss() }),
    ) {
        Column(Modifier.imePadding().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(if (existing == null) R.string.profile_dialog_title else R.string.edit_source),
                style = MaterialTheme.typography.titleLarge)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (initial == null && sourceType == ProfileSourceType.Url) {
                    SubscriptionImport { profile ->
                        val source = requireNotNull(profile.source)
                        sourceValue = source.location
                        if (!source.remote) {
                            sourceType = ProfileSourceType.File
                            advanced = true
                        }
                        if (!source.useServerInterval) {
                            updateInterval = source.intervalMinutes.toString()
                            advanced = true
                        }
                        coreType = profile.targetCore
                        if (name.isBlank()) name = profile.name
                    }
                }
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
                            enabled = existing?.nativeSnapshotId == null,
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
                    if (existing == null && sourceType == ProfileSourceType.Url && updateInterval.isEmpty()) {
                        Text(stringResource(R.string.subscription_interval), style = MaterialTheme.typography.bodySmall)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { identityPicker.launch(arrayOf("*/*")) }) {
                            Text(stringResource(if (identity == null) R.string.age_select else R.string.age_change))
                        }
                        if (identity != null) TextButton(onClick = { identity = null }) { Text(stringResource(R.string.age_clear)) }
                    }
                    if (identity != null) Text(stringResource(R.string.age_subscription_info), style = MaterialTheme.typography.bodySmall)
                    if (permissionDenied) Text(stringResource(R.string.profile_permission), color = MaterialTheme.colorScheme.error)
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
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, maxLines = 4, overflow = TextOverflow.Ellipsis) }
            Button(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                onClick = {
                    val location = sourceValue.trim()
                    val source = (previous?.takeIf { it.location == location } ?: ConfigSource(location)).copy(
                        intervalMinutes = requireNotNull(interval), userAgent = userAgent.trim(), throughProxy = throughProxy,
                        identity = identity, useServerInterval = if (existing == null) updateInterval.isEmpty() else previous?.useServerInterval == true,
                    )
                    val title = name.trim().ifBlank { if (source.remote) source.location.toUri().host.orEmpty() else fileName }
                    val draft = existing?.copy(name = title, targetCore = coreType, source = source)
                        ?: ConfigDocument(name = title, targetCore = coreType, source = source)
                    saving = true
                    error = null
                    scope.launch {
                        try {
                            onSave(draft)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            error = RuntimeLog.redact(failure.message ?: failure.javaClass.simpleName)
                        } finally {
                            saving = false
                        }
                    }
                },
                enabled = !saving && canSave && interval != null,
            ) {
                if (saving) CircularProgressIndicator(Modifier.size(20.dp))
                else Text(stringResource(if (existing == null) R.string.profile_add_download else R.string.profile_save))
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
