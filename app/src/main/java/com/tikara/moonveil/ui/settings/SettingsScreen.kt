package com.tikara.moonveil.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.R
import com.tikara.moonveil.core.settings.AppSettingsFactory
import com.tikara.moonveil.core.settings.AppSettingsViewModel
import com.tikara.moonveil.core.backup.BackupFactory
import com.tikara.moonveil.core.backup.BackupState
import com.tikara.moonveil.core.backup.BackupViewModel

@Composable
fun SettingsScreen(innerPadding: PaddingValues) {
    val context = LocalContext.current
    val viewModel: AppSettingsViewModel = viewModel(factory = AppSettingsFactory(context))
    val backupViewModel: BackupViewModel = viewModel(factory = BackupFactory(context))
    val backupState by backupViewModel.state.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var controllerAddress by remember { mutableStateOf(settings.controllerAddress) }
    var controllerSecret by remember { mutableStateOf(settings.controllerSecret) }
    var dnsEnabled by remember { mutableStateOf(settings.dnsEnabled) }
    var dnsMode by remember { mutableStateOf(settings.dnsMode) }
    var dnsNameserver by remember { mutableStateOf(settings.dnsNameserver) }
    LaunchedEffect(settings.controllerAddress, settings.controllerSecret) {
        controllerAddress = settings.controllerAddress
        controllerSecret = settings.controllerSecret
        dnsEnabled = settings.dnsEnabled
        dnsMode = settings.dnsMode
        dnsNameserver = settings.dnsNameserver
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineSmall,
            )
        }
        item {
            Text(
                text = stringResource(R.string.settings_runtime_title),
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        item {
            ListItem(
                supportingContent = { Text(stringResource(R.string.settings_tun_description)) },
                trailingContent = {
                    Switch(
                        checked = settings.tunEnabled,
                        onCheckedChange = viewModel::setTunEnabled,
                    )
                },
            ) { Text(stringResource(R.string.settings_tun_title)) }
        }
        item {
            ListItem(
                supportingContent = {
                    Text(stringResource(R.string.settings_notifications_description))
                },
                trailingContent = {
                    Switch(
                        checked = settings.notificationsEnabled,
                        onCheckedChange = viewModel::setNotificationsEnabled,
                    )
                },
            ) { Text(stringResource(R.string.settings_notifications_title)) }
        }
        item {
            ListItem(
                supportingContent = {
                    Text(stringResource(R.string.settings_auto_start_description))
                },
                trailingContent = {
                    Switch(
                        checked = settings.autoStartEnabled,
                        onCheckedChange = viewModel::setAutoStartEnabled,
                    )
                },
            ) { Text(stringResource(R.string.settings_auto_start_title)) }
        }
        item { HorizontalDivider() }
        item {
            Text(
                text = stringResource(R.string.settings_network_title),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        item {
            ListItem(
                supportingContent = { Text(stringResource(R.string.settings_dns_description)) },
            ) { Text(stringResource(R.string.settings_dns_title)) }
        }
        item {
            ListItem(
                supportingContent = { Text(stringResource(R.string.settings_dns_description)) },
                trailingContent = {
                    Switch(
                        checked = dnsEnabled,
                        onCheckedChange = { dnsEnabled = it },
                    )
                },
            ) { Text(stringResource(R.string.settings_dns_enabled)) }
        }
        item {
            OutlinedTextField(
                value = dnsMode,
                onValueChange = { dnsMode = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.settings_dns_mode)) },
                singleLine = true,
            )
        }
        item {
            OutlinedTextField(
                value = dnsNameserver,
                onValueChange = { dnsNameserver = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.settings_dns_nameserver)) },
                singleLine = true,
            )
        }
        item {
            Button(
                onClick = { viewModel.setDns(dnsEnabled, dnsMode.trim(), dnsNameserver) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.settings_dns_save))
            }
        }
        item {
            ListItem(
                supportingContent = { Text(stringResource(R.string.settings_access_description)) },
            ) { Text(stringResource(R.string.settings_access_title)) }
        }
        item {
            ListItem(
                supportingContent = { Text(stringResource(R.string.settings_backup_description)) },
            ) { Text(stringResource(R.string.settings_backup_title)) }
        }
        item {
            Button(
                onClick = backupViewModel::create,
                modifier = Modifier.fillMaxWidth(),
                enabled = backupState !is BackupState.Creating,
            ) {
                Text(stringResource(R.string.settings_backup_create))
            }
        }
        item {
            when (val state = backupState) {
                is BackupState.Created -> Text(
                    stringResource(R.string.settings_backup_created, state.path),
                    color = MaterialTheme.colorScheme.primary,
                )
                is BackupState.Failed -> Text(
                    stringResource(R.string.settings_backup_failed, state.message),
                    color = MaterialTheme.colorScheme.error,
                )
                else -> Unit
            }
        }
        item {
            ListItem(
                supportingContent = { Text(stringResource(R.string.settings_about_description)) },
            ) { Text(stringResource(R.string.settings_about_title)) }
        }
        item { HorizontalDivider() }
        item {
            Text(
                text = stringResource(R.string.settings_controller_title),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        item {
            Text(
                text = stringResource(R.string.settings_controller_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            OutlinedTextField(
                value = controllerAddress,
                onValueChange = { controllerAddress = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.settings_controller_address)) },
                singleLine = true,
            )
        }
        item {
            OutlinedTextField(
                value = controllerSecret,
                onValueChange = { controllerSecret = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.settings_controller_secret)) },
                singleLine = true,
            )
        }
        item {
            Button(
                onClick = { viewModel.setController(controllerAddress.trim(), controllerSecret) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.settings_controller_save))
            }
        }
    }
}
