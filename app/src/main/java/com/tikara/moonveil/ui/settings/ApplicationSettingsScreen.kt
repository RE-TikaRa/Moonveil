package com.tikara.moonveil.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tikara.moonveil.R
import com.tikara.moonveil.core.access.ControlAccess
import com.tikara.moonveil.core.settings.AppSettingsViewModel

@Composable
internal fun ApplicationSettingsScreen(padding: PaddingValues, model: AppSettingsViewModel, back: () -> Unit) {
    val settings = model.settings.collectAsStateWithLifecycle().value ?: return
    val context = LocalContext.current
    val access = viewModel { ControlAccess(context.applicationContext) }
    val packages by access.packages.collectAsStateWithLifecycle()
    BackHandler(onBack = back)
    LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { TextButton(onClick = back) { Text(stringResource(R.string.settings_title)) } }
        item { Text(stringResource(R.string.application_settings), style = MaterialTheme.typography.headlineSmall) }
        item {
            ListItem(trailingContent = {
                Switch(settings.autoRestart, { model.setApplication(it, settings.hideAppIcon, settings.hideFromRecents, settings.dynamicNotification) })
            }, supportingContent = { Text(stringResource(R.string.auto_restart_description)) }) { Text(stringResource(R.string.auto_restart)) }
            ListItem(trailingContent = {
                Switch(settings.autoStartEnabled, model::setAutoStartEnabled)
            }) { Text(stringResource(R.string.settings_auto_start_title)) }
        }
        if (packages.isNotEmpty()) item {
            Text(stringResource(R.string.control_trusted), style = MaterialTheme.typography.titleMedium)
            for (name in packages) ListItem(trailingContent = {
                TextButton(onClick = { access.revoke(name) }) { Text(stringResource(R.string.control_revoke)) }
            }) { Text(name) }
        }
        item {
            Text(stringResource(R.string.settings_appearance), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("system" to R.string.theme_system, "light" to R.string.theme_light, "dark" to R.string.theme_dark).forEach { (key, label) ->
                    FilterChip(settings.theme == key, { model.setTheme(key, settings.dynamicColor) }, { Text(stringResource(label)) })
                }
            }
            ListItem(trailingContent = {
                Switch(settings.dynamicColor, { model.setTheme(settings.theme, it) })
            }) { Text(stringResource(R.string.settings_dynamic)) }
            ListItem(supportingContent = { Text(stringResource(R.string.hide_app_icon_description)) }, trailingContent = {
                Switch(settings.hideAppIcon, { model.setApplication(settings.autoRestart, it, settings.hideFromRecents, settings.dynamicNotification) })
            }) { Text(stringResource(R.string.hide_app_icon)) }
            ListItem(trailingContent = {
                Switch(settings.hideFromRecents, { model.setApplication(settings.autoRestart, settings.hideAppIcon, it, settings.dynamicNotification) })
            }) { Text(stringResource(R.string.hide_from_recents)) }
        }
        item {
            Text(stringResource(R.string.settings_runtime_title), style = MaterialTheme.typography.titleMedium)
            ListItem(trailingContent = {
                Switch(settings.dynamicNotification, {
                    model.setApplication(settings.autoRestart, settings.hideAppIcon, settings.hideFromRecents, it)
                })
            }, supportingContent = { Text(stringResource(R.string.traffic_notification_description)) }) { Text(stringResource(R.string.traffic_notification)) }
            NotificationSettings(settings.notificationsEnabled, model::setNotificationsEnabled)
        }
    }
}
