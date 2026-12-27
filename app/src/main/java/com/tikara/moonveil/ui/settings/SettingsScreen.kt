package com.tikara.moonveil.ui.settings

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalResources
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.BuildConfig
import com.tikara.moonveil.R
import com.tikara.moonveil.core.backup.BackupFactory
import com.tikara.moonveil.core.backup.BackupState
import com.tikara.moonveil.core.backup.BackupViewModel
import com.tikara.moonveil.core.settings.AppSettingsFactory
import com.tikara.moonveil.core.settings.AppSettingsViewModel
import com.tikara.moonveil.core.vpn.MoonveilVpnService
import java.io.File

@Composable
internal fun NotificationSettings(enabled: Boolean, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val manager = context.getSystemService(NotificationManager::class.java)
    fun available() = manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(MoonveilVpnService.CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE

    var allowed by remember { mutableStateOf(available()) }
    var requested by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        requested = true
        allowed = available()
    }
    LifecycleResumeEffect(manager) {
        allowed = available()
        onPauseOrDispose { }
    }
    ListItem(
        supportingContent = { Text(stringResource(R.string.settings_notifications_description)) },
        trailingContent = { Switch(enabled, onChange) },
    ) { Text(stringResource(R.string.settings_notifications_title)) }
    if (!allowed) {
        val request = !requested && Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ListItem(trailingContent = {
            TextButton(onClick = {
                if (request) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                else context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }) { Text(stringResource(if (request) R.string.allow_notifications else R.string.notification_settings)) }
        }) { Text(stringResource(R.string.notifications_blocked)) }
    }
}

@RequiresApi(37)
@Composable
private fun LocalNetworkPermission() {
    val context = LocalContext.current
    val permission = Manifest.permission.ACCESS_LOCAL_NETWORK
    fun granted() = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    var allowed by remember { mutableStateOf(granted()) }
    var requested by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        requested = true
        allowed = it
    }
    LifecycleResumeEffect(context) {
        allowed = granted()
        onPauseOrDispose { }
    }
    ListItem(
        supportingContent = { Text(stringResource(R.string.local_network_description)) },
        trailingContent = {
            TextButton(onClick = {
                if (allowed || requested) {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                } else launcher.launch(permission)
            }) { Text(stringResource(when {
                allowed -> R.string.local_network_allowed
                requested -> R.string.settings_title
                else -> R.string.allow_local_network
            })) }
        },
    ) { Text(stringResource(R.string.local_network_access)) }
}

@Composable
fun SettingsScreen(innerPadding: PaddingValues) {
    val context = LocalContext.current
    val viewModel: AppSettingsViewModel = viewModel(factory = AppSettingsFactory(context))
    val backup: BackupViewModel = viewModel(factory = BackupFactory(context))
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    if (page == "application") {
        ApplicationSettingsScreen(innerPadding, viewModel) { page = null }
        return
    }
    val error by viewModel.error.collectAsStateWithLifecycle()
    val backupState by backup.state.collectAsStateWithLifecycle()
    val history by backup.history.collectAsStateWithLifecycle()
    val remote by backup.remote.collectAsStateWithLifecycle()
    val busy = backupState in listOf(BackupState.Creating, BackupState.Exporting, BackupState.Restoring,
        BackupState.Downloading, BackupState.Uploading)

    var controllerAddress by remember(settings.controllerAddress) { mutableStateOf(settings.controllerAddress) }
    val controllerSecret = remember(settings.controllerSecret) { TextFieldState(settings.controllerSecret) }
    var dnsEnabled by remember(settings.dnsEnabled) { mutableStateOf(settings.dnsEnabled) }
    var dnsMode by remember(settings.dnsMode) { mutableStateOf(settings.dnsMode) }
    var nameservers by remember(settings.dnsNameserver) { mutableStateOf(settings.dnsNameserver) }
    var merge by remember(settings.globalMerge) { mutableStateOf(settings.globalMerge) }
    var script by remember(settings.globalScript) { mutableStateOf(settings.globalScript) }
    var url by remember(settings.webDavUrl) { mutableStateOf(settings.webDavUrl) }
    var username by remember(settings.webDavUsername) { mutableStateOf(settings.webDavUsername) }
    val password = remember(settings.webDavPassword) { TextFieldState(settings.webDavPassword) }
    var export by rememberSaveable { mutableStateOf<File?>(null) }
    var restore by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        if (it != null) backup.export(it, export)
        export = null
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) restore = { includeSettings -> backup.restore(uri, includeSettings) }
    }

    restore?.let { apply ->
        var includeSettings by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { restore = null },
            title = { Text(stringResource(R.string.settings_backup_restore)) },
            text = {
                Column {
                    Text(stringResource(R.string.restore_notice))
                    ListItem(trailingContent = { Switch(includeSettings, { includeSettings = it }) }) {
                        Text(stringResource(R.string.restore_settings))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { restore = null }) { Text(stringResource(R.string.profile_cancel)) }
            },
            confirmButton = {
                Button(onClick = { apply(includeSettings); restore = null }) { Text(stringResource(R.string.restore_version)) }
            },
        )
    }

    val resources = LocalResources.current
    fun matches(vararg labels: Int) = labels.any { resources.getString(it).contains(query.trim(), ignoreCase = true) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineSmall) }
        item {
            androidx.compose.material3.Card(onClick = { page = "application" }, modifier = Modifier.fillMaxWidth()) {
                ListItem(supportingContent = { Text(stringResource(R.string.application_settings_description)) }) {
                    Text(stringResource(R.string.application_settings))
                }
            }
        }
        item {
            OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.settings_search)) }, singleLine = true)
        }
        error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
        if (matches(R.string.settings_appearance, R.string.settings_dynamic)) {
            item {
                Text(stringResource(R.string.settings_appearance), style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("system" to R.string.theme_system, "light" to R.string.theme_light, "dark" to R.string.theme_dark)
                        .forEach { (key, label) ->
                            FilterChip(settings.theme == key, { viewModel.setTheme(key, settings.dynamicColor) },
                                { Text(stringResource(label)) })
                        }
                }
                ListItem(trailingContent = {
                    Switch(settings.dynamicColor, { viewModel.setTheme(settings.theme, it) })
                }) { Text(stringResource(R.string.settings_dynamic)) }
            }
        }
        if (matches(R.string.settings_runtime_title, R.string.settings_tun_title, R.string.settings_auto_start_title,
                R.string.settings_notifications_title)) {
            item {
                Text(stringResource(R.string.settings_runtime_title), style = MaterialTheme.typography.titleMedium)
                ListItem(supportingContent = { Text(stringResource(R.string.settings_tun_description)) },
                    trailingContent = { Switch(settings.tunEnabled, viewModel::setTunEnabled) }
                ) { Text(stringResource(R.string.settings_tun_title)) }
                ListItem(supportingContent = { Text(stringResource(R.string.settings_auto_start_description)) },
                    trailingContent = { Switch(settings.autoStartEnabled, viewModel::setAutoStartEnabled) }
                ) { Text(stringResource(R.string.settings_auto_start_title)) }
                NotificationSettings(settings.notificationsEnabled, viewModel::setNotificationsEnabled)
            }
        }
        if (matches(R.string.settings_network_title, R.string.settings_ipv4_title, R.string.settings_ipv6_title,
                R.string.settings_bypass_lan, R.string.local_network_access)) {
            item {
                Text(stringResource(R.string.settings_network_title), style = MaterialTheme.typography.titleMedium)
                ListItem(trailingContent = {
                    Switch(settings.ipv4Enabled, { viewModel.setNetwork(it, settings.ipv6Enabled, settings.bypassLan) },
                        enabled = settings.ipv6Enabled)
                }) { Text(stringResource(R.string.settings_ipv4_title)) }
                ListItem(trailingContent = {
                    Switch(settings.ipv6Enabled, { viewModel.setNetwork(settings.ipv4Enabled, it, settings.bypassLan) },
                        enabled = settings.ipv4Enabled)
                }) { Text(stringResource(R.string.settings_ipv6_title)) }
                ListItem(trailingContent = {
                    Switch(settings.bypassLan, { viewModel.setNetwork(settings.ipv4Enabled, settings.ipv6Enabled, it) })
                }) { Text(stringResource(R.string.settings_bypass_lan)) }
                if (Build.VERSION.SDK_INT >= 37) LocalNetworkPermission()
            }
        }
        if (matches(R.string.settings_dns_title, R.string.settings_dns_mode, R.string.settings_dns_nameserver)) {
            item {
                ListItem(supportingContent = { Text(stringResource(R.string.settings_dns_description)) },
                    trailingContent = { Switch(dnsEnabled, { dnsEnabled = it }) }
                ) { Text(stringResource(R.string.settings_dns_enabled)) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("fake-ip", "redir-host").forEach { mode ->
                        FilterChip(dnsMode == mode, { dnsMode = mode }, { Text(mode) })
                    }
                }
                OutlinedTextField(nameservers, { nameservers = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.settings_dns_nameserver)) })
                Button(onClick = { viewModel.setDns(dnsEnabled, dnsMode, nameservers.trim()) },
                    enabled = nameservers.isNotBlank(), modifier = Modifier.padding(top = 8.dp)) {
                    Text(stringResource(R.string.settings_dns_save))
                }
            }
        }
        if (matches(R.string.settings_controller_title, R.string.settings_controller_description)) {
            item {
                Text(stringResource(R.string.settings_controller_title), style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(controllerAddress, { controllerAddress = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.settings_controller_address)) }, singleLine = true)
                OutlinedSecureTextField(controllerSecret, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.settings_controller_secret)) })
                Button(onClick = { viewModel.setController(controllerAddress.trim(), controllerSecret.text.toString()) },
                    modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.settings_controller_save)) }
            }
        }
        if (matches(R.string.global_merge, R.string.global_script)) {
            item {
                OutlinedTextField(merge, { merge = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.global_merge)) }, minLines = 2, maxLines = 8)
                OutlinedTextField(script, { script = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.global_script)) }, minLines = 3, maxLines = 12)
                Button(onClick = { viewModel.setTransforms(merge, script) }, modifier = Modifier.padding(top = 8.dp)) {
                    Text(stringResource(R.string.profile_save))
                }
            }
        }
        if (matches(R.string.settings_backup_title, R.string.settings_webdav_url, R.string.settings_backup_auto,
                R.string.settings_backup_restore, R.string.settings_backup_history, R.string.settings_backup_export)) {
            item {
                Text(stringResource(R.string.settings_backup_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.settings_backup_description), style = MaterialTheme.typography.bodyMedium)
                ListItem(trailingContent = { Switch(settings.autoBackupEnabled, backup::autoBackup, enabled = !busy) }) {
                    Text(stringResource(R.string.settings_backup_auto))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = backup::create, enabled = !busy) { Text(stringResource(R.string.settings_backup_create)) }
                    TextButton(onClick = { export = null; exportLauncher.launch("moonveil.zip") }, enabled = !busy) {
                        Text(stringResource(R.string.settings_backup_export))
                    }
                    TextButton(onClick = { restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream")) }, enabled = !busy) {
                        Text(stringResource(R.string.settings_backup_restore))
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                when (val state = backupState) {
                    is BackupState.Created -> Text(stringResource(R.string.settings_backup_created, state.path))
                    BackupState.Exported -> Text(stringResource(R.string.settings_backup_exported))
                    BackupState.Restored -> Text(stringResource(R.string.settings_backup_restored))
                    is BackupState.RuntimeFailed -> Text(stringResource(R.string.restore_runtime_failed, state.backup, state.message),
                        color = MaterialTheme.colorScheme.error)
                    BackupState.Synced -> Text(stringResource(R.string.settings_webdav_synced))
                    is BackupState.Failed -> Text(stringResource(R.string.settings_backup_failed, state.message),
                        color = MaterialTheme.colorScheme.error)
                    else -> Unit
                }
            }
            if (history.isNotEmpty()) {
                item { Text(stringResource(R.string.settings_backup_history), style = MaterialTheme.typography.titleSmall) }
                items(history, key = { it.name }) { file ->
                    ListItem(supportingContent = {
                        FlowRow {
                            TextButton(onClick = { export = file; exportLauncher.launch(file.name) }, enabled = !busy) {
                                Text(stringResource(R.string.config_studio_export))
                            }
                            TextButton(onClick = { restore = { backup.restore(file, it) } }, enabled = !busy) {
                                Text(stringResource(R.string.restore_version))
                            }
                        }
                    }) { Text(file.name) }
                }
            }
            item {
                OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.settings_webdav_url)) },
                    supportingText = { Text(stringResource(R.string.settings_webdav_hint)) }, singleLine = true)
                OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.settings_webdav_username)) }, singleLine = true)
                OutlinedSecureTextField(password, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.settings_webdav_password)) })
                val address = url.trim()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { viewModel.setWebDav(address, username.trim(), password.text.toString()) }) {
                        Text(stringResource(R.string.settings_webdav_save))
                    }
                    TextButton(onClick = { backup.uploadWebDav(address, username.trim(), password.text.toString()) }, enabled = !busy && address.isNotEmpty()) {
                        Text(stringResource(R.string.settings_webdav_upload))
                    }
                    if (address.endsWith('/')) {
                        TextButton(onClick = { backup.listWebDav(address, username.trim(), password.text.toString()) }, enabled = !busy) {
                            Text(stringResource(R.string.settings_webdav_history))
                        }
                    } else {
                        TextButton(onClick = { restore = { backup.downloadWebDav(address, username.trim(), password.text.toString(), it) } },
                            enabled = !busy && address.isNotEmpty()) { Text(stringResource(R.string.settings_webdav_download)) }
                    }
                }
            }
            val collection = remote?.takeIf { it.url == url.trim() && it.username == username.trim() && it.url.endsWith('/') }
            if (collection != null && collection.names.isEmpty()) item {
                Text(stringResource(R.string.settings_webdav_empty))
            }
            items(collection?.names.orEmpty()) { file ->
                ListItem(trailingContent = {
                    TextButton(onClick = { restore = { backup.downloadWebDav(url.trim() + file, username.trim(), password.text.toString(), it) } },
                        enabled = !busy) { Text(stringResource(R.string.restore_version)) }
                }) { Text(file) }
            }
        }
        if (matches(R.string.settings_about_title, R.string.settings_about_description)) {
            item {
                ListItem(supportingContent = {
                    Text("Mihomo ${BuildConfig.MIHOMO_VERSION}\nXray ${BuildConfig.XRAY_VERSION}\nsing-box ${BuildConfig.SINGBOX_VERSION}")
                }) { Text("${stringResource(R.string.app_name)} ${BuildConfig.VERSION_NAME}") }
            }
        }
    }
}
